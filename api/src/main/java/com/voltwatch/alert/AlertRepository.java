package com.voltwatch.alert;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Set;

public interface AlertRepository extends JpaRepository<Alert, Long> {

    boolean existsByDeviceIdAndRuleAndStatus(Long deviceId, RuleType rule, AlertStatus status);

    List<Alert> findByStatusOrderByCreatedAtDesc(AlertStatus status);

    List<Alert> findAllByOrderByCreatedAtDesc();

    @Query("select distinct a.deviceId from Alert a where a.status = com.voltwatch.alert.AlertStatus.OPEN")
    Set<Long> findDeviceIdsWithOpenAlerts();
}
