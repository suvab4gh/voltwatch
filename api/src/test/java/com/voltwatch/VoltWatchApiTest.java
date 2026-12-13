package com.voltwatch;

import com.jayway.jsonpath.JsonPath;
import com.voltwatch.alert.AlertRepository;
import com.voltwatch.alert.AlertStatus;
import com.voltwatch.alert.OfflineMonitor;
import com.voltwatch.alert.RuleType;
import com.voltwatch.device.Device;
import com.voltwatch.device.DeviceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full stack: HTTP -> controller -> service -> H2 (with the real Flyway schema).
 * Every test registers its own device, so tests don't depend on each other.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:voltwatch-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "voltwatch.api-key=test-key"
})
@AutoConfigureMockMvc
class VoltWatchApiTest {

    private static final String KEY = "test-key";
    private static final AtomicInteger counter = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired AlertRepository alerts;
    @Autowired DeviceRepository devices;
    @Autowired OfflineMonitor offlineMonitor;

    private long registerBattery() throws Exception {
        String body = """
                {"name":"Battery-%d","type":"BATTERY","minVoltage":11.0,"maxVoltage":14.0,"maxTempC":60}
                """.formatted(counter.incrementAndGet());
        String json = mvc.perform(post("/api/v1/devices").header("X-API-KEY", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(json, "$.id")).longValue();
    }

    private int postReading(long deviceId, double tempC, Instant at) throws Exception {
        String body = """
                {"deviceId":%d,"voltage":12.6,"currentA":1.8,"tempC":%s,"recordedAt":"%s"}
                """.formatted(deviceId, tempC, at);
        return mvc.perform(post("/api/v1/readings").header("X-API-KEY", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void validReadingIsStored() throws Exception {
        long id = registerBattery();
        assertEquals(201, postReading(id, 35.0, Instant.now()));
        mvc.perform(get("/api/v1/devices/{id}/readings", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void missingApiKeyIs401() throws Exception {
        mvc.perform(post("/api/v1/readings").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    @Test
    void pathTricksCannotSkipTheApiKey() throws Exception {
        // Spring's routing ignores ";params", so the key check must ignore them too
        for (String path : new String[]{"/api/v1/devices;x=1", "/api/v1/readings;jsessionid=1", "/api/v1/health;x=1"}) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void unknownDeviceIs404() throws Exception {
        assertEquals(404, postReading(999_999, 30.0, Instant.now()));
    }

    @Test
    void temperatureOutOfRangeIs400WithDetails() throws Exception {
        long id = registerBattery();
        String body = """
                {"deviceId":%d,"voltage":12.6,"currentA":1.8,"tempC":151,"recordedAt":"%s"}
                """.formatted(id, Instant.now());
        mvc.perform(post("/api/v1/readings").header("X-API-KEY", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value("tempC must be less than or equal to 150"));
    }

    @Test
    void futureTimestampIs400() throws Exception {
        long id = registerBattery();
        assertEquals(400, postReading(id, 30.0, Instant.now().plusSeconds(3600)));
    }

    @Test
    void duplicateDeviceNameIs409() throws Exception {
        String body = """
                {"name":"Dup-Node","type":"SENSOR_NODE","minVoltage":3.0,"maxVoltage":4.2,"maxTempC":70}
                """;
        mvc.perform(post("/api/v1/devices").header("X-API-KEY", KEY)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/devices").header("X-API-KEY", KEY)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isConflict());
    }

    @Test
    void minVoltageAboveMaxIs400() throws Exception {
        String body = """
                {"name":"Bad-Limits","type":"BATTERY","minVoltage":14.0,"maxVoltage":11.0,"maxTempC":60}
                """;
        mvc.perform(post("/api/v1/devices").header("X-API-KEY", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void twoOverheatReadingsCreateOneAlert() throws Exception {
        long id = registerBattery();
        Instant now = Instant.now();
        postReading(id, 75.0, now.minusSeconds(30));
        postReading(id, 78.0, now.minusSeconds(28));

        long open = alerts.findByStatusOrderByCreatedAtDesc(AlertStatus.OPEN).stream()
                .filter(a -> a.getDeviceId() == id && a.getRule() == RuleType.THRESHOLD)
                .count();
        assertEquals(1, open);
    }

    @Test
    void openAlertShowsDeviceAsWarning() throws Exception {
        long id = registerBattery();
        postReading(id, 75.0, Instant.now());
        mvc.perform(get("/api/v1/devices"))
                .andExpect(jsonPath("$[?(@.id == %d)].status".formatted(id)).value("WARNING"));
    }

    @Test
    void acknowledgeTwiceIs409() throws Exception {
        long id = registerBattery();
        postReading(id, 75.0, Instant.now());
        long alertId = alerts.findAll().stream()
                .filter(a -> a.getDeviceId() == id).findFirst().orElseThrow().getId();

        // no API key needed: acknowledge is called from the browser dashboard
        mvc.perform(patch("/api/v1/alerts/{id}/acknowledge", alertId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"));
        mvc.perform(patch("/api/v1/alerts/{id}/acknowledge", alertId))
                .andExpect(status().isConflict());
    }

    @Test
    void afterAcknowledgeANewFaultOpensANewAlert() throws Exception {
        long id = registerBattery();
        Instant now = Instant.now();
        postReading(id, 75.0, now.minusSeconds(10));
        long firstAlert = alerts.findAll().stream()
                .filter(a -> a.getDeviceId() == id).findFirst().orElseThrow().getId();
        mvc.perform(patch("/api/v1/alerts/{id}/acknowledge", firstAlert)).andExpect(status().isOk());

        postReading(id, 76.0, now);
        long total = alerts.findAll().stream().filter(a -> a.getDeviceId() == id).count();
        assertEquals(2, total);
    }

    @Test
    void lateReadingDoesNotMoveLastSeenBackwards() throws Exception {
        long id = registerBattery();
        Instant now = Instant.now();
        postReading(id, 30.0, now);
        postReading(id, 31.0, now.minusSeconds(20));   // arrives late

        Instant lastSeen = devices.findById(id).orElseThrow().getLastSeenAt();
        assertEquals(now.getEpochSecond(), lastSeen.getEpochSecond());
    }

    @Test
    void silentDeviceGetsOfflineAlert() throws Exception {
        long id = registerBattery();
        Device device = devices.findById(id).orElseThrow();
        device.setCreatedAt(Instant.now().minusSeconds(120));   // registered 2 min ago, never reported
        devices.save(device);

        offlineMonitor.checkSilentDevices();

        assertTrue(alerts.existsByDeviceIdAndRuleAndStatus(id, RuleType.OFFLINE, AlertStatus.OPEN));
        mvc.perform(get("/api/v1/devices"))
                .andExpect(jsonPath("$[?(@.id == %d)].status".formatted(id)).value("OFFLINE"));
    }

    @Test
    void badAlertStatusFilterIs400() throws Exception {
        mvc.perform(get("/api/v1/alerts").param("status", "BROKEN"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void readingsLimitAbove500Is400() throws Exception {
        long id = registerBattery();
        mvc.perform(get("/api/v1/devices/{id}/readings", id).param("limit", "501"))
                .andExpect(status().isBadRequest());
    }

    // ---- board health ----

    private int postHealth(long deviceId, Boolean ina219Ok, Boolean ds18b20Ok, String resetReason, long uptimeS)
            throws Exception {
        String body = """
                {"deviceId":%d,"chipModel":"ESP32-D0WD-V3","chipRevision":3,"mac":"24:6F:28:AA:BB:CC",
                 "rssi":-58,"uptimeS":%d,"freeHeap":182000,"resetReason":"%s",
                 "ina219Ok":%s,"ds18b20Ok":%s,"sendFailures":0}
                """.formatted(deviceId, uptimeS, resetReason, ina219Ok, ds18b20Ok);
        return mvc.perform(post("/api/v1/health").header("X-API-KEY", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getStatus();
    }

    private long countAlerts(long deviceId, RuleType rule) {
        return alerts.findAll().stream()
                .filter(a -> a.getDeviceId() == deviceId && a.getRule() == rule)
                .count();
    }

    @Test
    void healthNeedsTheApiKey() throws Exception {
        mvc.perform(post("/api/v1/health").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void healthIsStoredAndShownOnTheDevice() throws Exception {
        long id = registerBattery();
        assertEquals(204, postHealth(id, true, true, "POWERON", 12));
        assertEquals(204, postHealth(id, true, true, "POWERON", 22));   // second report updates the same row
        mvc.perform(get("/api/v1/devices"))
                .andExpect(jsonPath("$[?(@.id == %d)].health.chipModel".formatted(id)).value("ESP32-D0WD-V3"))
                .andExpect(jsonPath("$[?(@.id == %d)].health.uptimeS".formatted(id)).value(22))
                .andExpect(jsonPath("$[?(@.id == %d)].status".formatted(id)).value("OK"));
    }

    @Test
    void deviceWithoutHealthReportShowsNull() throws Exception {
        long id = registerBattery();
        mvc.perform(get("/api/v1/devices"))
                .andExpect(jsonPath("$[?(@.id == %d)].health".formatted(id)).value(org.hamcrest.Matchers.contains((Object) null)));
    }

    @Test
    void healthForUnknownDeviceIs404() throws Exception {
        assertEquals(404, postHealth(999_999, true, true, "POWERON", 5));
    }

    @Test
    void healthWithBadResetReasonIs400() throws Exception {
        long id = registerBattery();
        assertEquals(400, postHealth(id, true, true, "EXPLODED", 5));
    }

    @Test
    void failingSensorRaisesOneAlertAndNotFittedRaisesNone() throws Exception {
        long id = registerBattery();
        postHealth(id, true, null, "POWERON", 10);          // DS18B20 not fitted: no alert
        assertEquals(0, countAlerts(id, RuleType.SENSOR_FAULT));

        postHealth(id, false, null, "POWERON", 20);         // INA219 stops answering
        postHealth(id, false, null, "POWERON", 30);         // same fault again
        assertEquals(1, countAlerts(id, RuleType.SENSOR_FAULT));

        long alertId = alerts.findAll().stream()
                .filter(a -> a.getDeviceId() == id && a.getRule() == RuleType.SENSOR_FAULT)
                .findFirst().orElseThrow().getId();
        mvc.perform(patch("/api/v1/alerts/{id}/acknowledge", alertId)).andExpect(status().isOk());
        postHealth(id, false, null, "POWERON", 40);         // still broken, already acknowledged: no new alert
        assertEquals(1, countAlerts(id, RuleType.SENSOR_FAULT));
    }

    @Test
    void brownoutIsRaisedOnlyForANewBoot() throws Exception {
        long id = registerBattery();
        postHealth(id, true, true, "BROWNOUT", 3);          // first report after a brownout reset
        postHealth(id, true, true, "BROWNOUT", 13);         // same boot, uptime grew
        assertEquals(1, countAlerts(id, RuleType.BROWNOUT));

        postHealth(id, true, true, "POWERON", 2);           // rebooted normally: no alert
        assertEquals(1, countAlerts(id, RuleType.BROWNOUT));
    }
}
