package com.voltwatch.device;

import com.voltwatch.alert.AlertRepository;
import com.voltwatch.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Service
public class DeviceService {

    private final DeviceRepository devices;
    private final AlertRepository alerts;

    public DeviceService(DeviceRepository devices, AlertRepository alerts) {
        this.devices = devices;
        this.alerts = alerts;
    }

    @Transactional
    public DeviceView register(DeviceRequest req) {
        if (req.minVoltage() >= req.maxVoltage()) {
            throw ApiException.badRequest("minVoltage must be less than maxVoltage");
        }
        if (devices.existsByName(req.name())) {
            throw ApiException.conflict("Device name already exists: " + req.name());
        }
        Device saved = devices.save(new Device(req.name(), req.type(),
                req.minVoltage(), req.maxVoltage(), req.maxTempC()));
        return DeviceView.of(saved, DeviceStatus.OK);
    }

    @Transactional(readOnly = true)
    public List<DeviceView> listWithStatus() {
        Instant now = Instant.now();
        Set<Long> withOpenAlert = alerts.findDeviceIdsWithOpenAlerts();
        return devices.findAll().stream()
                .map(d -> DeviceView.of(d, DeviceStatus.of(d, withOpenAlert.contains(d.getId()), now)))
                .toList();
    }
}
