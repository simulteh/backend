package com.simul_tech.netgenius.repositories;

import com.simul_tech.netgenius.models.Group;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface GroupRepository extends JpaRepository<Group, Long> {
    List<Group> findByTeacherId(Long teacherId);
    boolean existsByUniversityId(Long universityId);
    Optional<Group> findByIdAndTeacherId(Long id, Long teacherId);

    @Query("select count(g) > 0 from Group g where g.universityId <> :universityId "
            + "and g.id in (select m.groupId from StudentGroup m where m.studentId = :studentId)")
    boolean hasMembershipAtOtherUniversity(@Param("studentId") Long studentId, @Param("universityId") Long universityId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from Group g where g.id = :id")
    Optional<Group> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from Group g where g.inviteCode = :code")
    Optional<Group> findByInviteCodeForUpdate(@Param("code") String code);
}
