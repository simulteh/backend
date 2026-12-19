package com.simul_tech.netgenius.models;

import com.simul_tech.netgenius.enums.ActivationMethod;
import com.simul_tech.netgenius.enums.LicenseStatus;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Лицензия на доступ к симулятору. Действует 365 дней с момента активации.
 * Один ключ может быть активирован только один раз.
 */
@Entity
@Getter
@Setter
@Table(name = "licenses",
        uniqueConstraints = {@UniqueConstraint(name = "uk_license_key", columnNames = "license_key")},
        indexes = {
                @Index(name = "idx_licenses_owner", columnList = "owner_user_id"),
                @Index(name = "idx_licenses_batch_stock", columnList = "batch_id,assigned_teacher_user_id,group_id,owner_user_id"),
                @Index(name = "idx_licenses_teacher", columnList = "assigned_teacher_user_id"),
                @Index(name = "idx_licenses_group", columnList = "group_id")
        })
public class License {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "license_id")
    private Long id;

    @Column(name = "license_key", nullable = false, unique = true)
    private String licenseKey;

    /** Владелец после активации; до активации null. */
    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Column(name = "issued_by_admin")
    private Long issuedByAdmin;

    /** Партия, в рамках которой выпущена лицензия (если применимо). */
    @Column(name = "batch_id")
    private Long batchId;

    /** Публичный ID преподавателя в users. Право на места конкретного вуза даёт только администратор. */
    @Column(name = "assigned_teacher_user_id")
    private Long assignedTeacherUserId;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Column(name = "group_id")
    private Long groupId;

    @Column(name = "distributed_at")
    private Instant distributedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "activation_method", length = 16)
    private ActivationMethod activationMethod;

    @Column(name = "activated_at")
    private Instant activatedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    /** Активна (выдана и не отозвана). */
    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    public boolean isActivated() {
        return ownerUserId != null && activatedAt != null;
    }

    public LicenseStatus statusAt(Instant now) {
        if (!active) return LicenseStatus.REVOKED;
        if (ownerUserId != null) {
            return expiresAt != null && expiresAt.isAfter(now) ? LicenseStatus.ACTIVATED : LicenseStatus.EXPIRED;
        }
        if (groupId != null) return LicenseStatus.DISTRIBUTED;
        return assignedTeacherUserId != null ? LicenseStatus.ASSIGNED : LicenseStatus.FREE;
    }

    /** Все активации до внедрения прямой выдачи были выполнены по ключу. */
    public ActivationMethod effectiveMethod() {
        return activationMethod == null && isActivated() ? ActivationMethod.KEY : activationMethod;
    }

    /** При смене ответственного предыдущая копия кода перестаёт действовать. */
    public void rotateKey() {
        licenseKey = UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT);
    }
}
