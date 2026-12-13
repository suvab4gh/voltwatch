package com.voltwatch.device;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface DeviceRepository extends JpaRepository<Device, Long> {

    boolean existsByName(String name);

    /**
     * Locks the device row until the transaction ends, so two readings for the
     * same device are processed one after another (no duplicate alerts, no
     * last_seen_at race). Readings for different devices still run in parallel.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Device d where d.id = :id")
    Optional<Device> findByIdForUpdate(Long id);
}
