package com.simul_tech.netgenius.services;

import com.simul_tech.netgenius.dto.license.*;
import com.simul_tech.netgenius.dto.license.LicenseAllocationDtos.DirectRequest;
import com.simul_tech.netgenius.enums.ActivationMethod;
import com.simul_tech.netgenius.enums.LicenseAction;
import com.simul_tech.netgenius.exceptions.BadRequestException;
import com.simul_tech.netgenius.exceptions.ConflictException;
import com.simul_tech.netgenius.exceptions.ForbiddenOperationException;
import com.simul_tech.netgenius.exceptions.ResourceNotFoundException;
import com.simul_tech.netgenius.models.*;
import com.simul_tech.netgenius.repositories.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
@Transactional
@RequiredArgsConstructor
public class LicenseService {
    private static final Duration LICENSE_DURATION = Duration.ofDays(365);

    private final LicenseRepository licenses;
    private final LicenseBatchRepository batches;
    private final LicenseActivationLogRepository history;
    private final UserRepository users;
    private final UniversityRepository universities;
    private final LicenseAllocationService allocation;
    private final StudentEnrollmentService enrollment;
    private final CurrentUserService current;
    private final AuditService audit;

    public ActivatedLicenseResponse activate(String licenseKey) {
        User user = lockedUser(current.getCurrentUserId());
        if (!user.isEnabled()) throw new ForbiddenOperationException("Требуется подтверждение email");
        String key = licenseKey.trim();
        String normalized = key.toUpperCase(Locale.ROOT);
        // Сохраняем точное совпадение для кодов из старой БД и принимаем новые UUID в любом регистре.
        var match = licenses.findWithLockByLicenseKey(key);
        if (match.isEmpty() && !normalized.equals(key)) {
            match = licenses.findWithLockByLicenseKey(normalized);
        }
        License license = match
                .orElseThrow(() -> new ResourceNotFoundException("Лицензия не найдена"));
        LicenseAllocationService.Target target = switch (license.statusAt(Instant.now())) {
            case FREE -> null;
            case DISTRIBUTED -> allocation.activationTarget(license);
            case ASSIGNED, REVOKED -> throw new ConflictException("Ключ недоступен для активации");
            case ACTIVATED, EXPIRED -> throw new ConflictException("Ключ уже активирован");
        };
        return activateFor(user, license, target, ActivationMethod.KEY);
    }

    public ActivatedLicenseResponse direct(DirectRequest request) {
        User student = lockedUser(request.studentId());
        LicenseAllocationService.Allocation grant = allocation.allocate(request.batchId(), request.groupId(), 1);
        return activateFor(student, grant.items().get(0), grant.target(), ActivationMethod.DIRECT);
    }

    private User lockedUser(Long id) {
        // Блокировка владельца защищает и от двух разных ключей, активируемых одновременно.
        return users.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
    }

    private ActivatedLicenseResponse activateFor(User user, License license, LicenseAllocationService.Target target,
                                                 ActivationMethod method) {
        Instant now = Instant.now();
        if (licenses.existsByOwnerUserIdAndActiveTrueAndExpiresAtAfter(user.getId(), now)) {
            throw new ConflictException("У пользователя уже есть действующая лицензия");
        }
        if (target != null) {
            enrollment.enrollLicensed(user, target.group(), method == ActivationMethod.KEY);
        }
        license.setOwnerUserId(user.getId());
        license.setActivatedAt(now);
        license.setExpiresAt(now.plus(LICENSE_DURATION));
        license.setActivationMethod(method);
        writeLog(license.getId(), user.getId(), LicenseAction.ACTIVATED);
        audit.recordChange(current.getCurrentUserId(), "LICENSE", license.getId(), "ACTIVATED", null,
                "method=" + method + ",ownerUserId=" + user.getId() + ",groupId=" + license.getGroupId());

        return new ActivatedLicenseResponse(license.getId(), license.getExpiresAt(), license.isActive(),
                method, user.getId(), user.getRole(), license.getGroupId(),
                target == null ? null : target.group().getGroupName(),
                target == null ? null : target.university().getId(),
                target == null ? null : target.university().getName(),
                target == null ? null : target.teacher().getFullName());
    }

    @Transactional(readOnly = true)
    public List<MyLicenseResponse> myLicenses() {
        Instant now = Instant.now();
        return licenses.findByOwnerUserId(current.getCurrentUserId()).stream()
                .map(license -> MyLicenseResponse.from(license, now)).toList();
    }

    @Transactional(readOnly = true)
    public List<LicenseHistoryResponse> history() {
        return history.findByUserIdOrderByCreatedAtDesc(current.getCurrentUserId()).stream()
                .map(LicenseHistoryResponse::from).toList();
    }

    public CreatedLicenseResponse create(CreateLicenseRequest request) {
        Long adminId = current.getCurrentUserId();
        Long batchId = request.universityId() == null ? null : newBatch(request.universityId(), 1, adminId).getId();
        License license = issue(adminId, batchId);
        audit.recordChange(adminId, "LICENSE", license.getId(), "CREATED", null, null);
        return CreatedLicenseResponse.from(license);
    }

    public LicenseBatchResponse createBatch(CreateLicenseBatchRequest request) {
        Long adminId = current.getCurrentUserId();
        LicenseBatch batch = newBatch(request.universityId(), request.quantity(), adminId);
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < batch.getQuantity(); i++) {
            keys.add(issue(adminId, batch.getId()).getLicenseKey());
        }
        return new LicenseBatchResponse(batch.getId(), batch.getQuantity(), keys);
    }

    private LicenseBatch newBatch(Long universityId, int quantity, Long adminId) {
        if (universityId != null && universities.findByIdForShare(universityId).isEmpty()) {
            throw new BadRequestException("Вуз не найден");
        }
        LicenseBatch batch = new LicenseBatch();
        batch.setUniversityId(universityId);
        batch.setQuantity(quantity);
        batch.setCreatedByAdmin(adminId);
        batches.save(batch);
        audit.recordChange(adminId, "LICENSE_BATCH", batch.getId(), "CREATED", null, "quantity=" + quantity);
        return batch;
    }

    private License issue(Long adminId, Long batchId) {
        License license = new License();
        license.rotateKey();
        license.setIssuedByAdmin(adminId);
        license.setBatchId(batchId);
        licenses.save(license);
        writeLog(license.getId(), adminId, LicenseAction.CREATED);
        return license;
    }

    @Transactional(readOnly = true)
    public List<AdminLicenseResponse> findAll() {
        Instant now = Instant.now();
        return licenses.findAll().stream().map(l -> AdminLicenseResponse.from(l, now)).toList();
    }

    private void writeLog(Long licenseId, Long userId, LicenseAction action) {
        LicenseActivationLog log = new LicenseActivationLog();
        log.setLicenseId(licenseId);
        log.setUserId(userId);
        log.setAction(action);
        history.save(log);
    }
}
