package com.voltwatch.device;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "device")
public class Device {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    @Enumerated(EnumType.STRING)
    private DeviceType type;

    private double minVoltage;
    private double maxVoltage;
    @Column(name = "max_temp_c")   // default naming would give "max_tempc"
    private double maxTempC;
    private Instant lastSeenAt;
    private Instant createdAt;

    protected Device() {
        // needed by JPA
    }

    public Device(String name, DeviceType type, double minVoltage, double maxVoltage, double maxTempC) {
        this.name = name;
        this.type = type;
        this.minVoltage = minVoltage;
        this.maxVoltage = maxVoltage;
        this.maxTempC = maxTempC;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public DeviceType getType() { return type; }
    public double getMinVoltage() { return minVoltage; }
    public double getMaxVoltage() { return maxVoltage; }
    public double getMaxTempC() { return maxTempC; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public Instant getCreatedAt() { return createdAt; }

    public void setLastSeenAt(Instant lastSeenAt) { this.lastSeenAt = lastSeenAt; }
    // used by tests to simulate an old device
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
