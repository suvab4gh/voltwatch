package com.voltwatch.alert;

import com.voltwatch.device.Device;
import com.voltwatch.device.DeviceType;
import com.voltwatch.reading.Reading;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateOfChangeRuleTest {

    private final RateOfChangeRule rule = new RateOfChangeRule();
    private final Device inverter = new Device("Inverter-01", DeviceType.SOLAR_INVERTER, 200, 250, 90);
    private final Instant t0 = Instant.parse("2027-01-10T10:15:30Z");

    private Reading at(int secondsAfterT0, double tempC) {
        return new Reading(1L, 230, 4.0, tempC, t0.plusSeconds(secondsAfterT0));
    }

    @Test
    void firstReadingHasNothingToCompare() {
        assertTrue(rule.evaluate(inverter, at(0, 40), null).isEmpty());
    }

    @Test
    void fastJumpAlerts() {
        var alert = rule.evaluate(inverter, at(2, 54), at(0, 40));
        assertTrue(alert.isPresent());
        assertEquals(RuleType.RATE_OF_CHANGE, alert.get().getRule());
    }

    @Test
    void riseOfExactlyTenDegreesIsAllowed() {
        assertTrue(rule.evaluate(inverter, at(2, 50), at(0, 40)).isEmpty());
    }

    @Test
    void sameRiseAfterLongGapIsNormalWarmUp() {
        // 14 °C over 10 minutes is not a fault
        assertTrue(rule.evaluate(inverter, at(600, 54), at(0, 40)).isEmpty());
    }

    @Test
    void outOfOrderReadingDoesNotAlert() {
        // "current" is older than "previous"
        assertTrue(rule.evaluate(inverter, at(0, 60), at(2, 40)).isEmpty());
    }

    @Test
    void temperatureDropDoesNotAlert() {
        assertTrue(rule.evaluate(inverter, at(2, 20), at(0, 40)).isEmpty());
    }
}
