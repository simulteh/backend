package com.simul_tech.netgenius.services;

import com.simul_tech.netgenius.enums.Role;
import com.simul_tech.netgenius.enums.VerificationRequestType;
import com.simul_tech.netgenius.enums.VerificationStatus;
import com.simul_tech.netgenius.exceptions.ConflictException;
import com.simul_tech.netgenius.models.*;
import com.simul_tech.netgenius.repositories.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Вызывающий сервис проверяет право на зачисление и блокирует пользователя, затем группу.
 * Членство, подтверждение роли и выдача лицензии фиксируются в одной транзакции.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class StudentEnrollmentService {
    private final StudentRepository students;
    private final TeacherRepository teachers;
    private final StudentGroupRepository memberships;
    private final GroupRepository groups;
    private final VerificationRequestRepository verifications;
    private final CurrentUserService currentUser;
    private final AuditService audit;

    public void enroll(User user, Group group) {
        addMembership(profile(user, group, false), group);
    }

    /** Повышение роли разрешено только при самостоятельной активации группового ключа. */
    public void enrollLicensed(User user, Group group, boolean allowPromotion) {
        if (!user.isEnabled()) {
            throw new ConflictException("Студент должен подтвердить email");
        }
        Long universityId = group.getUniversityId();
        if (universityId == null) {
            throw new ConflictException("Для выдачи лицензии привяжите группу к вузу");
        }
        Student student = profile(user, group, allowPromotion);
        if (student.getUniversityId() == null && student.getId() != null
                && groups.hasMembershipAtOtherUniversity(student.getId(), universityId)) {
            throw new ConflictException("Студент уже состоит в группе другого вуза");
        }
        if (user.getRole() == Role.USER) {
            promote(user);
        }
        student.setUniversityId(universityId);
        student.setVerified(true);
        addMembership(student, group);
    }

    private Student profile(User user, Group group, boolean allowPromotion) {
        if (user.getRole() != Role.STUDENT && !(allowPromotion && user.getRole() == Role.USER)) {
            throw new ConflictException("Указанный пользователь не является студентом");
        }
        // Привязка текстовой группы к вузу берёт те же блокировки профилей её участников.
        Student student = students.findByUserIdForUpdate(user.getId()).orElseGet(() -> {
            Student created = new Student();
            created.setUserId(user.getId());
            created.setFullName(String.join(" ", user.getLastName(), user.getFirstName(),
                    user.getMiddleName() == null ? "" : user.getMiddleName()).trim());
            created.setVerified(true);
            return created;
        });
        if (group.getUniversityId() != null && student.getUniversityId() != null
                && !group.getUniversityId().equals(student.getUniversityId())) {
            throw new ConflictException("Группа принадлежит другому вузу");
        }
        return student;
    }

    private void promote(User user) {
        // Как и в VerificationService, конкурирующее рассмотрение заявки исключает блокировка пользователя.
        List<VerificationRequest> pending = verifications.findByUserIdAndStatus(user.getId(), VerificationStatus.PENDING);
        if (teachers.findByUserId(user.getId()).filter(Teacher::isVerified).isPresent()
                || pending.stream().anyMatch(request -> request.getRequestType() != VerificationRequestType.STUDENT)) {
            throw new ConflictException("У пользователя есть профиль преподавателя или заявка на эту роль");
        }
        for (VerificationRequest request : pending) {
            request.setStatus(VerificationStatus.APPROVED);
            request.setReviewedAt(Instant.now());
            request.setReviewedBy(null);
            request.setComment("Роль студента подтверждена автоматически при активации группового ключа");
            audit.recordChange(user.getId(), "VERIFICATION_REQUEST", request.getId(), "APPROVE_BY_LICENSE",
                    "PENDING", "APPROVED");
        }
        user.setRole(Role.STUDENT);
        audit.recordChange(user.getId(), "USER", user.getId(), "PROMOTE_STUDENT_BY_LICENSE", "USER", "STUDENT");
    }

    private void addMembership(Student student, Group group) {
        if (student.getId() == null) {
            students.save(student);
        }
        if (!memberships.existsByStudentIdAndGroupId(student.getId(), group.getId())) {
            StudentGroup link = new StudentGroup();
            link.setStudentId(student.getId());
            link.setGroupId(group.getId());
            memberships.save(link);
            audit.recordChange(currentUser.getCurrentUserId(), "GROUP", group.getId(),
                    "ADD_STUDENT", null, "userId=" + student.getUserId());
        }
    }
}
