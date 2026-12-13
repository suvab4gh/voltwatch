package com.voltwatch.device;

import java.time.Instant;

/** What the API returns for a device: the stored fields plus the computed status. */
public record DeviceView(
        Long id,
        String name,
        DeviceType type,
        double minVoltage,
        double maxVoltage,
        double maxTempC,
        Instant lastSeenAt,
        DeviceStatus status
) {
    public static DeviceView of(Device d, DeviceStatus status) {
        return new DeviceView(d.getId(), d.getName(), d.getType(), d.getMinVoltage(),
                d.getMaxVoltage(), d.getMaxTempC(), d.getLastSeenAt(), status);
    }
}
