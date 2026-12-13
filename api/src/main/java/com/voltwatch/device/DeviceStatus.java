package com.voltwatch.device;

import java.time.Duration;
import java.time.Instant;

public enum DeviceStatus {
    OK,
    WARNING,
    OFFLINE;

    public static final Duration OFFLINE_AFTER = Duration.ofSeconds(60);

    /**
     * A device that has never reported is measured from when it was registered,
     * otherwise a dead device would never be flagged.
     */
    public static boolean isSilent(Device device, Instant now) {
        Instant lastHeard = device.getLastSeenAt() != null ? device.getLastSeenAt() : device.getCreatedAt();
        return lastHeard.isBefore(now.minus(OFFLINE_AFTER));
    }

    public static DeviceStatus of(Device device, boolean hasOpenAlert, Instant now) {
        if (isSilent(device, now)) {
            return OFFLINE;
        }
        return hasOpenAlert ? WARNING : OK;
    }
}
