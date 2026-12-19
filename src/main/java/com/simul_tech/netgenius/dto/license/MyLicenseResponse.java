package com.simul_tech.netgenius.dto.license;

import com.simul_tech.netgenius.models.License;
import com.simul_tech.netgenius.enums.ActivationMethod;
import com.simul_tech.netgenius.enums.LicenseStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** Лицензия текущего пользователя (GET /licenses/me). Ключ маскируется. */
@Schema(description = "Лицензия пользователя")
public record MyLicenseResponse(
        Long id,
        String licenseKey,
        Instant activatedAt,
        Instant expiresAt,
        boolean valid,
        Long groupId,
        ActivationMethod activationMethod
) {
    public static MyLicenseResponse from(License license, Instant now) {
        return new MyLicenseResponse(
                license.getId(),
                license.effectiveMethod() == ActivationMethod.DIRECT ? null : mask(license.getLicenseKey()),
                license.getActivatedAt(),
                license.getExpiresAt(),
                license.statusAt(now) == LicenseStatus.ACTIVATED,
                license.getGroupId(),
                license.effectiveMethod()
        );
    }

    /** Показываем только последние 4 символа ключа. */
    private static String mask(String key) {
        if (key == null || key.length() <= 4) {
            return key;
        }
        return "****-" + key.substring(key.length() - 4);
    }
}
