package com.voltwatch.device;

import com.voltwatch.health.BoardHealth;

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
        DeviceStatus status,
        BoardHealth health        // latest board health report, null before the first one
) {
    public static DeviceView of(Device d, DeviceStatus status, BoardHealth health) {
        return new DeviceView(d.getId(), d.getName(), d.getType(), d.getMinVoltage(),
                d.getMaxVoltage(), d.getMaxTempC(), d.getLastSeenAt(), status, health);
    }
}
