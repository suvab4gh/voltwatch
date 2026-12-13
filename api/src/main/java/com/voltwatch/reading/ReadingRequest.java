package com.voltwatch.reading;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

public record ReadingRequest(
        @NotNull Long deviceId,
        @NotNull @DecimalMin("0") @DecimalMax("1000") Double voltage,
        @NotNull @DecimalMin("-500") @DecimalMax("500") Double currentA,
        @NotNull @DecimalMin("-40") @DecimalMax("150") Double tempC,
        @NotNull Instant recordedAt
) {
}
