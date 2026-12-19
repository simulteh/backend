package com.simul_tech.netgenius.repositories;

import com.simul_tech.netgenius.models.License;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface LicenseRepository extends JpaRepository<License, Long> {
    /** Блокирующая выборка для атомарной активации (защита от двойной активации одного ключа). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<License> findWithLockByLicenseKey(String licenseKey);
    List<License> findByOwnerUserId(Long ownerUserId);
    boolean existsByOwnerUserIdAndActiveTrueAndExpiresAtAfter(Long ownerUserId, Instant now);
    boolean existsByGroupIdAndOwnerUserIdIsNullAndActiveTrue(Long groupId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from License l where l.id = :id")
    Optional<License> findByIdForUpdate(@Param("id") Long id);

    /** Выборка строго в порядке ID, блокируем только запрошенное количество мест. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select l from License l where l.batchId = :batchId and l.active = true
              and l.ownerUserId is null and l.groupId is null
              and l.assignedTeacherUserId is not distinct from :teacherId
            order by l.id
            """)
    List<License> lockStock(@Param("batchId") Long batchId, @Param("teacherId") Long teacherUserId, Pageable limit);

    List<License> findByAssignedTeacherUserIdOrderById(Long teacherUserId);

    List<License> findByAssignedTeacherUserIdAndGroupIdAndOwnerUserIdIsNullAndActiveTrueOrderById(
            Long teacherUserId, Long groupId);
}
