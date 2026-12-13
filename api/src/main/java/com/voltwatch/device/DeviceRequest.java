package com.voltwatch.device;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record DeviceRequest(
        @NotBlank @Size(max = 80) String name,
        @NotNull DeviceType type,
        @NotNull @DecimalMin("0") @DecimalMax("1000") Double minVoltage,
        @NotNull @DecimalMin("0") @DecimalMax("1000") Double maxVoltage,
        @NotNull @DecimalMin("-40") @DecimalMax("150") Double maxTempC
) {
}
