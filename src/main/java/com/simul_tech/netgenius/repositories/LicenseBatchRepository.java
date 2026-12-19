package com.simul_tech.netgenius.repositories;

import com.simul_tech.netgenius.models.LicenseBatch;
import com.simul_tech.netgenius.dto.license.LicenseBatchSummary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;

public interface LicenseBatchRepository extends JpaRepository<LicenseBatch, Long> {
    boolean existsByUniversityId(Long universityId);

    @Query("""
            select new com.simul_tech.netgenius.dto.license.LicenseBatchSummary(
              b.id, b.universityId, b.quantity, b.createdAt,
              sum(case when l.active and l.ownerUserId is null and l.groupId is null and l.assignedTeacherUserId is null then 1 else 0 end),
              sum(case when l.active and l.ownerUserId is null and l.groupId is null and l.assignedTeacherUserId is not null then 1 else 0 end),
              sum(case when l.active and l.ownerUserId is null and l.groupId is not null then 1 else 0 end),
              sum(case when l.active and l.ownerUserId is not null and l.expiresAt > :now then 1 else 0 end),
              sum(case when l.active and l.ownerUserId is not null and (l.expiresAt is null or l.expiresAt <= :now) then 1 else 0 end),
              sum(case when l.active = false then 1 else 0 end))
            from LicenseBatch b left join License l on l.batchId = b.id
            group by b.id, b.universityId, b.quantity, b.createdAt order by b.id desc
            """)
    List<LicenseBatchSummary> summaries(@Param("now") Instant now);
}
