package com.voltwatch.alert;

import com.voltwatch.device.Device;
import com.voltwatch.reading.Reading;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class AlertEngine {

    private final List<AlertRule> rules;   // Spring injects every AlertRule bean
    private final AlertRepository alerts;

    public AlertEngine(List<AlertRule> rules, AlertRepository alerts) {
        this.rules = rules;
        this.alerts = alerts;
    }

    public void check(Device device, Reading current, Reading previous) {
        for (AlertRule rule : rules) {
            rule.evaluate(device, current, previous).ifPresent(this::raise);
        }
    }

    /**
     * Saves the alert unless the same device already has an OPEN alert for the
     * same rule. Without this a hot battery would create a new alert every 2 s.
     * The unique constraint uq_one_open_alert backs this check up in the database.
     */
    public void raise(Alert alert) {
        boolean alreadyOpen = alerts.existsByDeviceIdAndRuleAndStatus(
                alert.getDeviceId(), alert.getRule(), AlertStatus.OPEN);
        if (!alreadyOpen) {
            alerts.save(alert);
        }
    }
}
