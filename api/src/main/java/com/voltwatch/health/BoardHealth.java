package com.voltwatch.health;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "board_health")
public class BoardHealth {

    @Id
    private Long deviceId;          // one row per device, so the device id is the key

    private String chipModel;
    private int chipRevision;
    private String mac;
    private int rssi;
    @Column(name = "uptime_s")
    private long uptimeS;
    private long freeHeap;
    @Enumerated(EnumType.STRING)
    private ResetReason resetReason;
    @Column(name = "ina219_ok")     // default naming would give "ina219ok"
    private Boolean ina219Ok;
    @Column(name = "ds18b20_ok")
    private Boolean ds18b20Ok;
    private long sendFailures;
    private Instant reportedAt;

    protected BoardHealth() {
        // needed by JPA
    }

    public BoardHealth(Long deviceId) {
        this.deviceId = deviceId;
    }

    public void update(HealthRequest r, Instant now) {
        chipModel = r.chipModel();
        chipRevision = r.chipRevision();
        mac = r.mac().toUpperCase();
        rssi = r.rssi();
        uptimeS = r.uptimeS();
        freeHeap = r.freeHeap();
        resetReason = r.resetReason();
        ina219Ok = r.ina219Ok();
        ds18b20Ok = r.ds18b20Ok();
        sendFailures = r.sendFailures();
        reportedAt = now;
    }

    public Long getDeviceId() { return deviceId; }
    public String getChipModel() { return chipModel; }
    public int getChipRevision() { return chipRevision; }
    public String getMac() { return mac; }
    public int getRssi() { return rssi; }
    public long getUptimeS() { return uptimeS; }
    public long getFreeHeap() { return freeHeap; }
    public ResetReason getResetReason() { return resetReason; }
    public Boolean getIna219Ok() { return ina219Ok; }
    public Boolean getDs18b20Ok() { return ds18b20Ok; }
    public long getSendFailures() { return sendFailures; }
    public Instant getReportedAt() { return reportedAt; }
}
