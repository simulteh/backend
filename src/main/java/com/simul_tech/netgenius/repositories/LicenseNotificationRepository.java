package com.simul_tech.netgenius.repositories;

import com.simul_tech.netgenius.models.LicenseNotification;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface LicenseNotificationRepository extends JpaRepository<LicenseNotification, Long> {
    @Query("""
            select n.id from LicenseNotification n
            where n.status = 'PENDING' and n.nextAttemptAt <= :now
            order by n.nextAttemptAt, n.id
            """)
    List<Long> findDueIds(@Param("now") Instant now, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from LicenseNotification n where n.id = :id")
    Optional<LicenseNotification> findByIdForUpdate(@Param("id") Long id);
}
