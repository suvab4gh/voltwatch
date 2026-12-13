package com.voltwatch.alert;

import com.voltwatch.device.Device;
import com.voltwatch.reading.Reading;

import java.util.Optional;

/**
 * One alert rule = one class (Strategy pattern). Spring finds every
 * implementation, so adding a rule needs no change in AlertEngine.
 */
public interface AlertRule {

    /** @param previous the device's latest reading before this one, or null if this is the first */
    Optional<Alert> evaluate(Device device, Reading current, Reading previous);
}
