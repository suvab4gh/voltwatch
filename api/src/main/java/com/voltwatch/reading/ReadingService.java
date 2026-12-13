package com.voltwatch.reading;

import com.voltwatch.alert.AlertEngine;
import com.voltwatch.common.ApiException;
import com.voltwatch.device.Device;
import com.voltwatch.device.DeviceRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
public class ReadingService {

    // Device clocks drift a little; anything further ahead than this is rejected
    private static final Duration MAX_CLOCK_SKEW = Duration.ofSeconds(60);

    private final ReadingRepository readings;
    private final DeviceRepository devices;
    private final AlertEngine alertEngine;

    public ReadingService(ReadingRepository readings, DeviceRepository devices, AlertEngine alertEngine) {
        this.readings = readings;
        this.devices = devices;
        this.alertEngine = alertEngine;
    }

    /** Save reading, update last_seen_at and run alert rules: all or nothing. */
    @Transactional
    public Reading ingest(ReadingRequest req) {
        if (req.recordedAt().isAfter(Instant.now().plus(MAX_CLOCK_SKEW))) {
            throw ApiException.badRequest("recordedAt is in the future");
        }
        Device device = devices.findByIdForUpdate(req.deviceId())
                .orElseThrow(() -> ApiException.notFound("Device " + req.deviceId() + " not found"));

        Reading previous = readings.findTopByDeviceIdOrderByRecordedAtDesc(device.getId()).orElse(null);
        Reading saved = readings.save(new Reading(device.getId(), req.voltage(), req.currentA(),
                req.tempC(), req.recordedAt()));

        // A late (out-of-order) reading must not move last_seen_at backwards
        if (device.getLastSeenAt() == null || saved.getRecordedAt().isAfter(device.getLastSeenAt())) {
            device.setLastSeenAt(saved.getRecordedAt());
        }

        alertEngine.check(device, saved, previous);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<Reading> recent(Long deviceId, int limit) {
        if (!devices.existsById(deviceId)) {
            throw ApiException.notFound("Device " + deviceId + " not found");
        }
        return readings.findByDeviceIdOrderByRecordedAtDesc(deviceId, PageRequest.of(0, limit));
    }
}
