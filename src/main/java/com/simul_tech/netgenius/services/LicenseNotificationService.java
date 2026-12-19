package com.simul_tech.netgenius.services;

import com.simul_tech.netgenius.enums.Role;
import com.simul_tech.netgenius.models.LicenseNotification;
import com.simul_tech.netgenius.models.User;
import com.simul_tech.netgenius.repositories.LicenseNotificationRepository;
import com.simul_tech.netgenius.repositories.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class LicenseNotificationService {
    public record Queued(Long id) { }

    private final LicenseNotificationRepository notifications;
    private final UserRepository users;
    private final MailSenderService mail;
    private final ApplicationEventPublisher events;

    @Transactional
    public void enqueue(User teacher, Long batchId, String universityName, int quantity) {
        LicenseNotification entry = new LicenseNotification();
        entry.setTeacherUserId(teacher.getId());
        entry.setBatchId(batchId);
        entry.setUniversityName(universityName);
        entry.setQuantity(quantity);
        notifications.save(entry);
        events.publishEvent(new Queued(entry.getId()));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deliver(Long id) {
        LicenseNotification entry = notifications.findByIdForUpdate(id).orElse(null);
        if (entry == null || entry.getStatus() != LicenseNotification.Status.PENDING
                || entry.getNextAttemptAt().isAfter(Instant.now())) return;

        // При повторной попытке используем только актуальный подтверждённый адрес.
        User teacher = users.findByIdForUpdate(entry.getTeacherUserId()).orElse(null);
        if (teacher == null || !teacher.isEnabled() || teacher.getRole() != Role.TEACHER) {
            entry.setStatus(LicenseNotification.Status.CANCELLED);
            return;
        }
        entry.setAttempts(entry.getAttempts() + 1);
        try {
            mail.sendLicenseAllocationEmail(teacher.getEmail(), entry.getUniversityName(), entry.getQuantity());
            entry.setSentAt(Instant.now());
            entry.setStatus(LicenseNotification.Status.SENT);
        } catch (RuntimeException e) {
            long delay = Math.min(900L, 60L << Math.min(entry.getAttempts() - 1, 4));
            entry.setNextAttemptAt(Instant.now().plusSeconds(delay));
            log.warn("License notification {} attempt {} failed ({})", id, entry.getAttempts(), e.getClass().getSimpleName());
        }
    }
}
