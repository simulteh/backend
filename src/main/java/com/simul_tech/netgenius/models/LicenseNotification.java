package com.simul_tech.netgenius.models;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Уведомление об одной выдаче лицензий. Ключи и токены в очередь не попадают. */
@Entity
@Getter
@Setter
@Table(name = "license_notifications", indexes = {
        @Index(name = "idx_license_notifications_due", columnList = "status,next_attempt_at")})
public class LicenseNotification {
    public enum Status { PENDING, SENT, CANCELLED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "teacher_user_id", nullable = false)
    private Long teacherUserId;
    @Column(name = "batch_id", nullable = false)
    private Long batchId;
    @Column(name = "university_name", nullable = false)
    private String universityName;
    @Column(nullable = false)
    private int quantity;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private Status status = Status.PENDING;
    @Column(nullable = false)
    private int attempts;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt = createdAt;
    @Column(name = "sent_at")
    private Instant sentAt;
}
