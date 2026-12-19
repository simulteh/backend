package com.simul_tech.netgenius.dto.license;

import com.simul_tech.netgenius.enums.ActivationMethod;
import com.simul_tech.netgenius.enums.LicenseStatus;
import com.simul_tech.netgenius.models.License;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Лицензия для администратора. Код скрыт для зарезервированных мест и прямой выдачи.")
public record AdminLicenseResponse(
        Long id, String licenseKey, Long ownerUserId, Instant activatedAt, Instant expiresAt,
        boolean active, Long batchId, Long teacherUserId, Long groupId, LicenseStatus status,
        Instant assignedAt, Instant distributedAt, ActivationMethod activationMethod
) {
    public static AdminLicenseResponse from(License l, Instant now) {
        LicenseStatus status = l.statusAt(now);
        String key = status == LicenseStatus.ASSIGNED || l.effectiveMethod() == ActivationMethod.DIRECT
                ? null : l.getLicenseKey();
        return new AdminLicenseResponse(l.getId(), key, l.getOwnerUserId(), l.getActivatedAt(), l.getExpiresAt(),
                l.isActive(), l.getBatchId(), l.getAssignedTeacherUserId(), l.getGroupId(), status,
                l.getAssignedAt(), l.getDistributedAt(), l.effectiveMethod());
    }
}
