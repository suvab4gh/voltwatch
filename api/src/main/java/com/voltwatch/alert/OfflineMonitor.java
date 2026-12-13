package com.voltwatch.alert;

import com.voltwatch.device.Device;
import com.voltwatch.device.DeviceRepository;
import com.voltwatch.device.DeviceStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
public class OfflineMonitor {

    private final DeviceRepository devices;
    private final AlertEngine alertEngine;

    public OfflineMonitor(DeviceRepository devices, AlertEngine alertEngine) {
        this.devices = devices;
        this.alertEngine = alertEngine;
    }

    @Scheduled(fixedRate = 30_000)
    @Transactional
    public void checkSilentDevices() {
        Instant now = Instant.now();
        for (Device device : devices.findAll()) {
            if (DeviceStatus.isSilent(device, now)) {
                alertEngine.raise(Alert.open(device.getId(), RuleType.OFFLINE, silentMessage(device)));
            }
        }
    }

    private String silentMessage(Device device) {
        if (device.getLastSeenAt() == null) {
            return device.getName() + " has not reported since it was registered";
        }
        return device.getName() + " silent since " + device.getLastSeenAt().truncatedTo(ChronoUnit.SECONDS);
    }
}
