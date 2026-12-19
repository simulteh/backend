package com.simul_tech.netgenius.dto.license;

import com.simul_tech.netgenius.enums.ActivationMethod;
import com.simul_tech.netgenius.enums.LicenseStatus;
import com.simul_tech.netgenius.models.License;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.Instant;

public final class LicenseAllocationDtos {
    private LicenseAllocationDtos() { }

    public record AssignRequest(
            @Schema(description = "ID аккаунта подтверждённого преподавателя")
            @NotNull @Positive Long teacherUserId,
            @Positive int quantity) { }

    public record DistributeRequest(@NotNull @Positive Long batchId,
                                    @NotNull @Positive Long groupId,
                                    @Positive int quantity) { }

    public record DirectRequest(@NotNull @Positive Long batchId,
                                @NotNull @Positive Long groupId,
                                @Schema(description = "ID аккаунта студента из /profile/me")
                                @NotNull @Positive Long studentId) { }

    public record EligibleTeacher(Long teacherUserId, String fullName, String email) { }

    @Schema(description = "Место преподавателя. Код доступен только в состоянии DISTRIBUTED.")
    public record TeacherLicense(Long id, Long batchId, Long universityId, Long teacherUserId,
                                 Long groupId, Long ownerUserId, LicenseStatus status,
                                 String licenseKey, Instant assignedAt, Instant distributedAt,
                                 Instant activatedAt, Instant expiresAt, ActivationMethod activationMethod) {
        public static TeacherLicense from(License l, Long universityId, Instant now) {
            LicenseStatus status = l.statusAt(now);
            return new TeacherLicense(l.getId(), l.getBatchId(), universityId, l.getAssignedTeacherUserId(),
                    l.getGroupId(), l.getOwnerUserId(), status,
                    status == LicenseStatus.DISTRIBUTED ? l.getLicenseKey() : null,
                    l.getAssignedAt(), l.getDistributedAt(), l.getActivatedAt(), l.getExpiresAt(), l.effectiveMethod());
        }
    }
}
