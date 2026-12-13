package com.voltwatch.alert;

import com.voltwatch.device.Device;
import com.voltwatch.reading.Reading;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class ThresholdRule implements AlertRule {

    @Override
    public Optional<Alert> evaluate(Device device, Reading current, Reading previous) {
        String message = null;

        // Strictly greater / less: a value exactly at the limit is still safe
        if (current.getTempC() > device.getMaxTempC()) {
            message = String.format("%s temp %.1f °C exceeds %.1f °C",
                    device.getName(), current.getTempC(), device.getMaxTempC());
        } else if (current.getVoltage() > device.getMaxVoltage()) {
            message = String.format("%s voltage %.2f V above max %.2f V",
                    device.getName(), current.getVoltage(), device.getMaxVoltage());
        } else if (current.getVoltage() < device.getMinVoltage()) {
            message = String.format("%s voltage %.2f V below min %.2f V",
                    device.getName(), current.getVoltage(), device.getMinVoltage());
        }

        if (message == null) {
            return Optional.empty();
        }
        return Optional.of(Alert.open(device.getId(), RuleType.THRESHOLD, message));
    }
}
