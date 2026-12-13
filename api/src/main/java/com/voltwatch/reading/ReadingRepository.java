package com.voltwatch.reading;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ReadingRepository extends JpaRepository<Reading, Long> {

    // Both queries use idx_reading_device_time (device_id, recorded_at DESC)
    Optional<Reading> findTopByDeviceIdOrderByRecordedAtDesc(Long deviceId);

    List<Reading> findByDeviceIdOrderByRecordedAtDesc(Long deviceId, Pageable page);
}
