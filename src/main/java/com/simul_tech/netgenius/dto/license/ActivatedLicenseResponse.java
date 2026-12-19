package com.simul_tech.netgenius.dto.license;

import com.simul_tech.netgenius.enums.ActivationMethod;
import com.simul_tech.netgenius.enums.Role;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Лицензия и результат зачисления. Для обычного ключа поля группы пусты.")
public record ActivatedLicenseResponse(Long id, Instant expiresAt, boolean active,
                                       ActivationMethod activationMethod, Long ownerUserId, Role role,
                                       Long groupId, String groupName, Long universityId,
                                       String universityName, String teacherName) { }
