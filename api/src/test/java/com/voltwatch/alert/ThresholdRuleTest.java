package com.voltwatch.alert;

import com.voltwatch.device.Device;
import com.voltwatch.device.DeviceType;
import com.voltwatch.reading.Reading;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThresholdRuleTest {

    private final ThresholdRule rule = new ThresholdRule();
    // limits: 11.0 V - 14.0 V, max 60 °C
    private final Device battery = new Device("Battery-03", DeviceType.BATTERY, 11.0, 14.0, 60.0);

    private Reading reading(double voltage, double tempC) {
        return new Reading(1L, voltage, 1.5, tempC, Instant.now());
    }

    @Test
    void normalReadingRaisesNothing() {
        assertTrue(rule.evaluate(battery, reading(12.6, 35.0), null).isEmpty());
    }

    @Test
    void tempExactlyAtLimitIsStillSafe() {
        assertTrue(rule.evaluate(battery, reading(12.6, 60.0), null).isEmpty());
    }

    @Test
    void tempJustAboveLimitAlerts() {
        Optional<Alert> alert = rule.evaluate(battery, reading(12.6, 60.01), null);
        assertTrue(alert.isPresent());
        assertEquals(RuleType.THRESHOLD, alert.get().getRule());
    }

    @Test
    void lowVoltageAlerts() {
        Optional<Alert> alert = rule.evaluate(battery, reading(10.2, 30.0), null);
        assertTrue(alert.isPresent());
        assertTrue(alert.get().getMessage().contains("below min"));
    }

    @Test
    void highVoltageAlerts() {
        Optional<Alert> alert = rule.evaluate(battery, reading(15.1, 30.0), null);
        assertTrue(alert.isPresent());
        assertTrue(alert.get().getMessage().contains("above max"));
    }
}
