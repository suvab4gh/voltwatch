package com.voltwatch;

import com.voltwatch.alert.Alert;
import com.voltwatch.alert.AlertRepository;
import com.voltwatch.alert.AlertStatus;
import com.voltwatch.alert.RuleType;
import com.voltwatch.device.Device;
import com.voltwatch.device.DeviceRepository;
import com.voltwatch.device.DeviceType;
import com.voltwatch.reading.Reading;
import com.voltwatch.reading.ReadingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Same app, but against a real PostgreSQL 16 started in Docker.
 * H2 in PostgreSQL mode is close, not identical, so these tests catch the gaps
 * (row locks, NULLs in unique constraints, timestamp types).
 * If Docker is not running, these tests are skipped instead of failing.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "voltwatch.api-key=test-key")
@AutoConfigureMockMvc
class PostgresIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired DeviceRepository devices;
    @Autowired ReadingRepository readings;
    @Autowired AlertRepository alerts;

    private long newBattery(String name) {
        return devices.save(new Device(name, DeviceType.BATTERY, 11.0, 14.0, 60.0)).getId();
    }

    private void postReading(long deviceId, double tempC, Instant at) throws Exception {
        String body = """
                {"deviceId":%d,"voltage":12.6,"currentA":1.8,"tempC":%s,"recordedAt":"%s"}
                """.formatted(deviceId, tempC, at);
        mvc.perform(post("/api/v1/readings").header("X-API-KEY", "test-key")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }

    @Test
    void flywayCreatesTheSchemaOnPostgres() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where success", Integer.class);
        assertEquals(2, applied);

        List<String> tables = jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'", String.class);
        assertTrue(tables.containsAll(List.of("device", "reading", "alert", "board_health")));
    }

    @Test
    void latestReadingsComeBackNewestFirst() throws Exception {
        long id = newBattery("PG-Battery-1");
        Instant now = Instant.now();
        postReading(id, 30.0, now.minusSeconds(20));
        postReading(id, 31.0, now.minusSeconds(10));
        postReading(id, 32.0, now);

        List<Reading> latest = readings.findByDeviceIdOrderByRecordedAtDesc(id, PageRequest.of(0, 2));
        assertEquals(2, latest.size());
        assertEquals(32.0, latest.get(0).getTempC());
        assertEquals(31.0, latest.get(1).getTempC());
        assertEquals(32.0, readings.findTopByDeviceIdOrderByRecordedAtDesc(id).orElseThrow().getTempC());
    }

    @Test
    void overheatingRaisesExactlyOneOpenAlert() throws Exception {
        long id = newBattery("PG-Battery-2");
        Instant now = Instant.now();
        // three hot readings in a row: the alert must be raised once, not three times
        postReading(id, 70.0, now.minusSeconds(20));
        postReading(id, 72.0, now.minusSeconds(10));
        postReading(id, 74.0, now);

        List<Alert> open = alerts.findByStatusOrderByCreatedAtDesc(AlertStatus.OPEN).stream()
                .filter(a -> a.getDeviceId().equals(id))
                .toList();
        assertEquals(1, open.size());
        assertEquals(RuleType.THRESHOLD, open.get(0).getRule());
    }
}
