package com.voltwatch.health;

import com.voltwatch.alert.Alert;
import com.voltwatch.alert.AlertEngine;
import com.voltwatch.alert.RuleType;
import com.voltwatch.common.ApiException;
import com.voltwatch.device.Device;
import com.voltwatch.device.DeviceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Service
public class HealthService {

    private final BoardHealthRepository healths;
    private final DeviceRepository devices;
    private final AlertEngine alertEngine;

    public HealthService(BoardHealthRepository healths, DeviceRepository devices, AlertEngine alertEngine) {
        this.healths = healths;
        this.devices = devices;
        this.alertEngine = alertEngine;
    }

    /**
     * Keeps only the latest report. Alerts are raised only when something changes
     * (a sensor stops answering, a new boot after a brownout); the same report every
     * 10 s would otherwise re-open an alert right after it was acknowledged.
     */
    @Transactional
    public void report(HealthRequest req) {
        // same row lock as readings, so a reading and a report for one board never race
        Device device = devices.findByIdForUpdate(req.deviceId())
                .orElseThrow(() -> ApiException.notFound("Device " + req.deviceId() + " not found"));
        BoardHealth previous = healths.findById(device.getId()).orElse(null);

        List<String> failed = new ArrayList<>();
        if (stoppedAnswering(previous == null ? null : previous.getIna219Ok(), req.ina219Ok())) {
            failed.add("INA219 (I2C SDA/SCL)");
        }
        if (stoppedAnswering(previous == null ? null : previous.getDs18b20Ok(), req.ds18b20Ok())) {
            failed.add("DS18B20 (OneWire data pin, 4.7k pull-up)");
        }
        if (!failed.isEmpty()) {
            alertEngine.raise(Alert.open(device.getId(), RuleType.SENSOR_FAULT,
                    device.getName() + ": no answer from " + String.join(" and ", failed)));
        }

        boolean newBoot = previous == null || req.uptimeS() < previous.getUptimeS();
        if (newBoot && req.resetReason() == ResetReason.BROWNOUT) {
            alertEngine.raise(Alert.open(device.getId(), RuleType.BROWNOUT,
                    device.getName() + " reset by brownout: the supply dropped too low"));
        }

        Instant now = Instant.now();
        BoardHealth health = previous != null ? previous : new BoardHealth(device.getId());
        health.update(req, now);
        healths.save(health);
        device.setLastSeenAt(now);   // a board that reports health is alive, even if a sensor is broken
    }

    // null = not fitted, which is never a fault
    static boolean stoppedAnswering(Boolean before, Boolean now) {
        return Boolean.FALSE.equals(now) && !Boolean.FALSE.equals(before);
    }
}
