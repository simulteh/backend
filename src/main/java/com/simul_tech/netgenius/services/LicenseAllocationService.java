package com.simul_tech.netgenius.services;

import com.simul_tech.netgenius.dto.license.AdminLicenseResponse;
import com.simul_tech.netgenius.dto.license.LicenseAllocationDtos.*;
import com.simul_tech.netgenius.dto.license.LicenseBatchSummary;
import com.simul_tech.netgenius.enums.LicenseStatus;
import com.simul_tech.netgenius.enums.Role;
import com.simul_tech.netgenius.exceptions.ConflictException;
import com.simul_tech.netgenius.exceptions.ForbiddenOperationException;
import com.simul_tech.netgenius.exceptions.ResourceNotFoundException;
import com.simul_tech.netgenius.models.*;
import com.simul_tech.netgenius.repositories.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Одна лицензия — одно место. Источник прав преподавателя — назначенные ему записи конкретной партии. */
@Service
@RequiredArgsConstructor
@Transactional
public class LicenseAllocationService {
    private final LicenseRepository licenses;
    private final LicenseBatchRepository batches;
    private final TeacherRepository teachers;
    private final UserRepository users;
    private final GroupRepository groups;
    private final UniversityRepository universities;
    private final CurrentUserService current;
    private final LicenseNotificationService notifications;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<LicenseBatchSummary> batches() {
        return batches.summaries(Instant.now());
    }

    @Transactional(readOnly = true)
    public List<EligibleTeacher> eligibleTeachers() {
        return teachers.eligibleForLicenses();
    }

    public List<TeacherLicense> assign(Long batchId, AssignRequest request) {
        User teacher = users.findByIdForUpdate(request.teacherUserId())
                .orElseThrow(() -> new ResourceNotFoundException("Преподаватель не найден"));
        if (!teacher.isEnabled()) throw new ConflictException("Преподаватель должен подтвердить почту");
        verifiedTeacher(teacher);
        University university = batchUniversity(batchId);
        List<License> stock = take(batchId, null, request.quantity());
        Instant now = Instant.now();
        for (License license : stock) {
            // Администратор мог получить исходный код при создании партии.
            license.rotateKey();
            license.setAssignedTeacherUserId(teacher.getId());
            license.setAssignedAt(now);
            audit.recordChange(current.getCurrentUserId(), "LICENSE", license.getId(), "ASSIGN",
                    null, "teacherUserId=" + teacher.getId());
        }
        notifications.enqueue(teacher, batchId, university.getName(), stock.size());
        return stock.stream().map(l -> TeacherLicense.from(l, university.getId(), now)).toList();
    }

    @Transactional(readOnly = true)
    public List<TeacherLicense> inventory() {
        Teacher teacher = currentTeacher();
        List<License> items = licenses.findByAssignedTeacherUserIdOrderById(teacher.getUserId());
        Map<Long, Long> universityIds = batches.findAllById(items.stream().map(License::getBatchId).distinct().toList())
                .stream().collect(Collectors.toMap(LicenseBatch::getId, LicenseBatch::getUniversityId));
        Instant now = Instant.now();
        return items.stream().map(l -> TeacherLicense.from(l, universityIds.get(l.getBatchId()), now)).toList();
    }

    public List<TeacherLicense> distribute(DistributeRequest request) {
        Allocation allocation = allocate(request.batchId(), request.groupId(), request.quantity());
        Instant now = Instant.now();
        for (License license : allocation.items()) {
            audit.recordChange(current.getCurrentUserId(), "LICENSE", license.getId(), "DISTRIBUTE",
                    null, "groupId=" + request.groupId());
        }
        return allocation.items().stream()
                .map(l -> TeacherLicense.from(l, allocation.target().university().getId(), now)).toList();
    }

    @Transactional(readOnly = true)
    public String export(Long groupId) {
        Teacher teacher = currentTeacher();
        groups.findByIdAndTeacherId(groupId, teacher.getId()).orElseThrow(this::groupNotFound);
        StringBuilder csv = new StringBuilder("licenseId,batchId,groupId,licenseKey\r\n");
        for (License item : licenses.findByAssignedTeacherUserIdAndGroupIdAndOwnerUserIdIsNullAndActiveTrueOrderById(
                teacher.getUserId(), groupId)) {
            csv.append(item.getId()).append(',').append(item.getBatchId()).append(',')
                    .append(groupId).append(',').append(item.getLicenseKey()).append("\r\n");
        }
        return csv.toString();
    }

    public TeacherLicense recall(Long id) {
        Teacher teacher = currentTeacher();
        License license = licenses.findByIdForUpdate(id)
                .filter(l -> teacher.getUserId().equals(l.getAssignedTeacherUserId()))
                .orElseThrow(this::licenseNotFound);
        Instant now = Instant.now();
        if (license.statusAt(now) != LicenseStatus.DISTRIBUTED) {
            throw new ConflictException("Отозвать можно только выданный неактивированный ключ");
        }
        resetAllocation(license, false);
        return TeacherLicense.from(license, batchUniversity(license.getBatchId()).getId(), now);
    }

    public AdminLicenseResponse reclaim(Long id) {
        License license = licenses.findByIdForUpdate(id).orElseThrow(this::licenseNotFound);
        Instant now = Instant.now();
        LicenseStatus status = license.statusAt(now);
        if (status != LicenseStatus.ASSIGNED && status != LicenseStatus.DISTRIBUTED) {
            throw new ConflictException("Вернуть в партию можно только неиспользованное место преподавателя");
        }
        resetAllocation(license, true);
        return AdminLicenseResponse.from(license, now);
    }

    private void resetAllocation(License license, boolean returnToBatch) {
        String previous = "teacherUserId=" + license.getAssignedTeacherUserId() + ",groupId=" + license.getGroupId();
        license.rotateKey();
        license.setGroupId(null);
        license.setDistributedAt(null);
        if (returnToBatch) {
            license.setAssignedTeacherUserId(null);
            license.setAssignedAt(null);
        }
        audit.recordChange(current.getCurrentUserId(), "LICENSE", license.getId(),
                returnToBatch ? "RECLAIM" : "RECALL", previous, null);
    }

    record Target(Group group, Teacher teacher, University university) { }
    record Allocation(Target target, List<License> items) { }

    /** Ключи и прямая выдача используют один запас. Блокировки берём в порядке пользователь → лицензии → группа. */
    Allocation allocate(Long batchId, Long groupId, int quantity) {
        Teacher teacher = currentTeacher();
        List<License> stock = take(batchId, teacher.getUserId(), quantity);
        Target target = target(teacher, groupId, batchId);
        Instant now = Instant.now();
        for (License license : stock) {
            license.setGroupId(groupId);
            license.setDistributedAt(now);
        }
        return new Allocation(target, stock);
    }

    Target activationTarget(License license) {
        Long teacherUserId = license.getAssignedTeacherUserId();
        if (teacherUserId == null) throw new ConflictException("Для ключа не назначен преподаватель");
        User teacher = users.findById(teacherUserId)
                .orElseThrow(() -> new ConflictException("Преподаватель недоступен"));
        return target(verifiedTeacher(teacher), license.getGroupId(), license.getBatchId());
    }

    private Target target(Teacher teacher, Long groupId, Long batchId) {
        Group group = groups.findByIdForUpdate(groupId)
                .filter(g -> teacher.getId().equals(g.getTeacherId())).orElseThrow(this::groupNotFound);
        University university = batchUniversity(batchId);
        if (!university.getId().equals(group.getUniversityId())) {
            throw new ConflictException("Группа должна быть привязана к вузу партии лицензий");
        }
        return new Target(group, teacher, university);
    }

    private University batchUniversity(Long batchId) {
        LicenseBatch batch = batches.findById(batchId)
                .orElseThrow(() -> new ResourceNotFoundException("Партия лицензий не найдена"));
        if (batch.getUniversityId() == null) throw new ConflictException("Для партии не указан вуз");
        return universities.findById(batch.getUniversityId())
                .orElseThrow(() -> new ConflictException("Вуз партии не найден"));
    }

    private List<License> take(Long batchId, Long teacherUserId, int quantity) {
        List<License> stock = licenses.lockStock(batchId, teacherUserId, PageRequest.of(0, quantity));
        if (stock.size() != quantity || stock.stream().anyMatch(l ->
                !Objects.equals(l.getAssignedTeacherUserId(), teacherUserId)
                        || l.getGroupId() != null || l.getOwnerUserId() != null || !l.isActive())) {
            throw new ConflictException("Недостаточно свободных лицензий в партии");
        }
        return stock;
    }

    private Teacher currentTeacher() {
        current.requireEmailConfirmed();
        if (current.getPrincipal().getRole() != Role.TEACHER) {
            throw new ForbiddenOperationException("Требуется роль преподавателя");
        }
        return verifiedTeacher(current.getCurrentUser());
    }

    private Teacher verifiedTeacher(User account) {
        // Смена адреса преподавателя после выдачи не должна блокировать активацию уже розданных ключей.
        if (account.getRole() != Role.TEACHER) {
            throw new ConflictException("Требуется аккаунт преподавателя");
        }
        return teachers.findByUserId(account.getId()).filter(Teacher::isVerified)
                .orElseThrow(() -> new ConflictException("Профиль преподавателя не подтверждён"));
    }

    private ResourceNotFoundException groupNotFound() {
        return new ResourceNotFoundException("Группа не найдена");
    }

    private ResourceNotFoundException licenseNotFound() {
        return new ResourceNotFoundException("Лицензия не найдена");
    }
}
