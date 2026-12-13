package com.voltwatch.reading;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "reading")
public class Reading {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long deviceId;
    private double voltage;
    // explicit names: default naming turns "currentA" into "currenta"
    @Column(name = "current_a")
    private double currentA;
    @Column(name = "temp_c")
    private double tempC;
    private Instant recordedAt;

    protected Reading() {
        // needed by JPA
    }

    public Reading(Long deviceId, double voltage, double currentA, double tempC, Instant recordedAt) {
        this.deviceId = deviceId;
        this.voltage = voltage;
        this.currentA = currentA;
        this.tempC = tempC;
        this.recordedAt = recordedAt;
    }

    public Long getId() { return id; }
    public Long getDeviceId() { return deviceId; }
    public double getVoltage() { return voltage; }
    public double getCurrentA() { return currentA; }
    public double getTempC() { return tempC; }
    public Instant getRecordedAt() { return recordedAt; }
}
