package com.voltwatch.health;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** One health report sent by a board every 10 s. ina219Ok / ds18b20Ok are null when not fitted. */
public record HealthRequest(
        @NotNull Long deviceId,
        @NotBlank @Size(max = 40) String chipModel,
        @NotNull @Min(0) @Max(1000) Integer chipRevision,
        @NotNull @Pattern(regexp = "([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}") String mac,
        @NotNull @Min(-120) @Max(0) Integer rssi,
        @NotNull @Min(0) Long uptimeS,
        @NotNull @Min(0) Long freeHeap,
        @NotNull ResetReason resetReason,
        Boolean ina219Ok,
        Boolean ds18b20Ok,
        @NotNull @Min(0) Long sendFailures
) {
}
