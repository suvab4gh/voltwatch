package com.voltwatch.alert;

import com.voltwatch.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class AlertService {

    private final AlertRepository alerts;

    public AlertService(AlertRepository alerts) {
        this.alerts = alerts;
    }

    @Transactional(readOnly = true)
    public List<Alert> list(AlertStatus status) {
        if (status == null) {
            return alerts.findAllByOrderByCreatedAtDesc();
        }
        return alerts.findByStatusOrderByCreatedAtDesc(status);
    }

    @Transactional
    public Alert acknowledge(Long id) {
        Alert alert = alerts.findById(id)
                .orElseThrow(() -> ApiException.notFound("Alert " + id + " not found"));
        if (alert.getStatus() == AlertStatus.ACKNOWLEDGED) {
            throw ApiException.conflict("Alert " + id + " is already acknowledged");
        }
        alert.acknowledge();
        return alert;
    }
}
