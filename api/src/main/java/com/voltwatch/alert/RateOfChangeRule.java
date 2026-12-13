package com.voltwatch.alert;

import com.voltwatch.device.Device;
import com.voltwatch.reading.Reading;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Component
public class RateOfChangeRule implements AlertRule {

    static final double MAX_RISE_C = 10.0;
    // Only compare readings this close together; a 10 °C rise over an hour is normal warm-up
    static final Duration MAX_GAP = Duration.ofSeconds(5);

    @Override
    public Optional<Alert> evaluate(Device device, Reading current, Reading previous) {
        if (previous == null) {
            return Optional.empty();
        }
        // Out-of-order reading (older than the last one we have): not a real "jump"
        if (!current.getRecordedAt().isAfter(previous.getRecordedAt())) {
            return Optional.empty();
        }
        Duration gap = Duration.between(previous.getRecordedAt(), current.getRecordedAt());
        if (gap.compareTo(MAX_GAP) > 0) {
            return Optional.empty();
        }

        double rise = current.getTempC() - previous.getTempC();
        if (rise <= MAX_RISE_C) {
            return Optional.empty();
        }
        String message = String.format("%s temp jumped %.1f °C in %d s",
                device.getName(), rise, Math.max(1, gap.toSeconds()));
        return Optional.of(Alert.open(device.getId(), RuleType.RATE_OF_CHANGE, message));
    }
}
