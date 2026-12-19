package com.simul_tech.netgenius.services;

import com.simul_tech.netgenius.models.AuditLog;
import com.simul_tech.netgenius.repositories.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Журналирование действий (требование безопасности: Audit Logging Required).
 * log ведёт независимый журнал, recordChange сохраняет запись в транзакции вызывающего сервиса.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {
    private final AuditLogRepository auditLogRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void log(Long actorUserId, String entityType, Long entityId, String action,
                    String oldValue, String newValue) {
        try {
            recordChange(actorUserId, entityType, entityId, action, oldValue, newValue);
        } catch (Exception e) {
            log.warn("Не удалось записать аудит [{} {} {}]: {}", entityType, entityId, action, e.getMessage());
        }
    }

    /** Для выдачи прав и лицензий журнал фиксируется вместе с бизнес-операцией, включая массовую выдачу. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordChange(Long actorUserId, String entityType, Long entityId, String action,
                             String oldValue, String newValue) {
        AuditLog entry = new AuditLog();
        entry.setActorUserId(actorUserId);
        entry.setEntityType(entityType);
        entry.setEntityId(entityId);
        entry.setAction(action);
        entry.setOldValue(truncate(oldValue));
        entry.setNewValue(truncate(newValue));
        auditLogRepository.save(entry);
    }

    public void log(Long actorUserId, String entityType, Long entityId, String action) {
        log(actorUserId, entityType, entityId, action, null, null);
    }

    private String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() > 2000 ? value.substring(0, 2000) : value;
    }
}
