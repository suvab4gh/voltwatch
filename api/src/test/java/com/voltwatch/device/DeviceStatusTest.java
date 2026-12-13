package com.voltwatch.device;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeviceStatusTest {

    private final Instant now = Instant.parse("2027-01-10T10:00:00Z");

    private Device device(Instant createdAt, Instant lastSeenAt) {
        Device d = new Device("Node-07", DeviceType.SENSOR_NODE, 3.0, 4.2, 70);
        d.setCreatedAt(createdAt);
        d.setLastSeenAt(lastSeenAt);
        return d;
    }

    @Test
    void recentDeviceWithoutAlertsIsOk() {
        assertEquals(DeviceStatus.OK, DeviceStatus.of(device(now, now.minusSeconds(5)), false, now));
    }

    @Test
    void openAlertMakesItWarning() {
        assertEquals(DeviceStatus.WARNING, DeviceStatus.of(device(now, now.minusSeconds(5)), true, now));
    }

    @Test
    void silentForOverAMinuteIsOffline() {
        assertEquals(DeviceStatus.OFFLINE, DeviceStatus.of(device(now, now.minusSeconds(61)), true, now));
    }

    @Test
    void neverReportedDeviceGoesOfflineAfterAMinute() {
        assertEquals(DeviceStatus.OK, DeviceStatus.of(device(now.minusSeconds(30), null), false, now));
        assertEquals(DeviceStatus.OFFLINE, DeviceStatus.of(device(now.minusSeconds(61), null), false, now));
    }
}
