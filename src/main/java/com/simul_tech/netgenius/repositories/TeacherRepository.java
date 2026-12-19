package com.simul_tech.netgenius.repositories;

import com.simul_tech.netgenius.models.Teacher;
import com.simul_tech.netgenius.dto.license.LicenseAllocationDtos.EligibleTeacher;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface TeacherRepository extends JpaRepository<Teacher, Long> {
    Optional<Teacher> findByUserId(Long userId);
    boolean existsByUserId(Long userId);

    @Query("""
            select new com.simul_tech.netgenius.dto.license.LicenseAllocationDtos$EligibleTeacher(u.id, t.fullName, u.email)
            from Teacher t join User u on u.id = t.userId
            where t.verified = true and u.enabled = true and u.role = com.simul_tech.netgenius.enums.Role.TEACHER
            order by t.fullName, u.id
            """)
    List<EligibleTeacher> eligibleForLicenses();
}
