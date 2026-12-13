package com.voltwatch.alert;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "alert")
public class Alert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long deviceId;

    @Enumerated(EnumType.STRING)
    private RuleType rule;

    private String message;

    @Enumerated(EnumType.STRING)
    private AlertStatus status;

    // TRUE while open, NULL after acknowledge (see uq_one_open_alert in V1__init.sql)
    @JsonIgnore
    private Boolean openMarker;

    private Instant createdAt;

    protected Alert() {
        // needed by JPA
    }

    public static Alert open(Long deviceId, RuleType rule, String message) {
        Alert a = new Alert();
        a.deviceId = deviceId;
        a.rule = rule;
        a.message = message;
        a.status = AlertStatus.OPEN;
        a.openMarker = Boolean.TRUE;
        a.createdAt = Instant.now();
        return a;
    }

    public void acknowledge() {
        status = AlertStatus.ACKNOWLEDGED;
        openMarker = null;
    }

    public Long getId() { return id; }
    public Long getDeviceId() { return deviceId; }
    public RuleType getRule() { return rule; }
    public String getMessage() { return message; }
    public AlertStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
