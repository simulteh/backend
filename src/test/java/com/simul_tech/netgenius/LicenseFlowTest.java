package com.simul_tech.netgenius;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.simul_tech.netgenius.enums.ActivationMethod;
import com.simul_tech.netgenius.enums.Role;
import com.simul_tech.netgenius.exceptions.ConflictException;
import com.simul_tech.netgenius.impls.UserDetailsImpl;
import com.simul_tech.netgenius.models.*;
import com.simul_tech.netgenius.repositories.*;
import com.simul_tech.netgenius.security.JwtCore;
import com.simul_tech.netgenius.services.MailSenderService;
import com.simul_tech.netgenius.services.StudentEnrollmentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:license_flow;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "app.frontend-url=https://frontend.example.test"
})
@AutoConfigureMockMvc
class LicenseFlowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtCore jwt;
    @Autowired UserRepository users;
    @Autowired TeacherRepository teachers;
    @Autowired StudentRepository students;
    @Autowired GroupRepository groups;
    @Autowired StudentGroupRepository memberships;
    @Autowired UniversityRepository universities;
    @Autowired LicenseRepository licenses;
    @Autowired AuditLogRepository auditLog;
    @MockitoBean MailSenderService mail;
    @MockitoSpyBean StudentEnrollmentService enrollment;

    private User admin;
    private User teacher;
    private long universityId;
    private long groupId;

    @BeforeEach
    void setUp() {
        admin = users.findByEmail("admin@netgenius.ru").orElseThrow();
        teacher = teacher();
        universityId = university();
        groupId = group(teacher, universityId);
    }

    @Test
    void countersTrackEachSeatAndExpiredLicensesCanBeReplaced() throws Exception {
        long id = batch(5).required("batchId").asLong();
        expect(assign(id, teacher, 4), 200);
        JsonNode issued = expect(distribute(id, groupId, 2), 200);
        User recipient = user(Role.USER);
        String code = issued.get(0).required("licenseKey").asText();
        JsonNode result = expect(activate(recipient, " " + code.toLowerCase(java.util.Locale.ROOT) + " "), 200);
        assertThat(result.required("role").asText()).isEqualTo("STUDENT");
        assertThat(result.required("teacherName").asText()).isEqualTo("Иван Иванов");
        assertThat(result.required("universityId").asLong()).isEqualTo(universityId);
        assertThat(result.required("groupName").asText()).isEqualTo("Группа 1");
        assertThat(result.required("activationMethod").asText()).isEqualTo("KEY");
        assertCounters(id, 1, 2, 1, 1, 0, 0);

        License old = licenses.findById(result.required("id").asLong()).orElseThrow();
        old.setExpiresAt(Instant.now().minusSeconds(1));
        licenses.save(old);
        expect(activate(recipient, code), 409);
        expect(direct(id, recipient), 200);
        assertThat(memberships.countByGroupId(groupId)).isOne();
        assertCounters(id, 1, 1, 1, 1, 1, 0);
        expect(auth(delete("/groups/" + groupId + "/students/" + recipient.getId()), teacher), 200);
        assertThat(memberships.countByGroupId(groupId)).isZero();
        assertThat(licenses.existsByOwnerUserIdAndActiveTrueAndExpiresAtAfter(recipient.getId(), Instant.now())).isTrue();
        License revoked = licenses.findById(issued.get(1).required("id").asLong()).orElseThrow();
        revoked.setActive(false);
        licenses.save(revoked);
        expect(activate(user(Role.USER), revoked.getLicenseKey()), 409);
        assertCounters(id, 1, 1, 0, 1, 1, 1);
    }

    @Test
    void onlyVerifiedTeachersReceiveUniversityStockAndEmailChangesDoNotStrandDistributedKeys() throws Exception {
        User plain = user(Role.USER);
        User unverified = teacher();
        Teacher profile = teachers.findByUserId(unverified.getId()).orElseThrow();
        profile.setVerified(false);
        teachers.save(profile);
        JsonNode choices = expect(auth(get("/admin/licenses/teachers"), admin), 200);
        assertThat(choices.findValuesAsText("teacherUserId"))
                .contains(teacher.getId().toString()).doesNotContain(unverified.getId().toString(), plain.getId().toString());
        expect(json(admin, "/admin/licenses/batch", Map.of("universityId", Long.MAX_VALUE, "quantity", 1)), 400);
        JsonNode standalone = expect(auth(post("/admin/licenses/create"), admin), 201);
        assertThat(standalone.hasNonNull("batchId")).isFalse();
        expect(activate(plain, standalone.required("licenseKey").asText()), 200);
        JsonNode one = expect(json(admin, "/admin/licenses/create", Map.of("universityId", universityId)), 201);
        long id = one.required("batchId").asLong();
        expect(assign(id, unverified, 1), 409);
        expect(assign(id, plain, 1), 409);
        expect(assign(id, teacher, 1), 200);
        String code = distributeOne(id, groupId).required("licenseKey").asText();
        teacher.setEnabled(false);
        users.save(teacher);
        expect(auth(get("/teacher/licenses"), teacher), 403);
        expect(activate(user(Role.USER), code), 200);
        expect(auth(delete("/admin/universities/" + universityId), admin), 409);
    }

    private void assertCounters(long batchId, int... expected) throws Exception {
        JsonNode rows = expect(auth(get("/admin/licenses/batches"), admin), 200);
        for (JsonNode row : rows) {
            if (row.required("batchId").asLong() == batchId) {
                assertThat(List.of("free", "assigned", "distributed", "activated", "expired", "revoked"))
                        .extracting(name -> row.required(name).asInt())
                        .containsExactlyElementsOf(java.util.Arrays.stream(expected).boxed().toList());
                return;
            }
        }
        throw new AssertionError("Партия не найдена: " + batchId);
    }

    @Test
    void groupKeyPromotesUserAndEnrollsOnceWithoutExposingUsedOrReservedKeys() throws Exception {
        JsonNode batch = batch(2);
        long batchId = batch.required("batchId").asLong();
        JsonNode assigned = expect(assign(batchId, teacher, 2), 200);
        verify(mail).sendLicenseAllocationEmail(teacher.getEmail(),
                universities.findById(universityId).orElseThrow().getName(), 2);
        assertThat(assigned.size()).isEqualTo(2);
        for (JsonNode item : assigned) {
            assertThat(item.required("status").asText()).isEqualTo("ASSIGNED");
            assertThat(item.required("batchId").asLong()).isEqualTo(batchId);
            assertThat(item.hasNonNull("licenseKey")).isFalse();
        }
        assertThat(licenses.findByOwnerUserId(teacher.getId())).isEmpty();
        assertThat(inventory(teacher).findValuesAsText("status")).containsExactly("ASSIGNED", "ASSIGNED");
        User user = user(Role.USER);
        for (JsonNode original : batch.required("keys")) {
            expect(activate(user, original.asText()), 404);
        }
        String reservedKey = licenses.findById(assigned.required(0).required("id").asLong())
                .orElseThrow().getLicenseKey();
        mvc.perform(activate(user, reservedKey)).andExpect(status().is4xxClientError());

        JsonNode issued = distributeOne(batchId, groupId);
        String key = issued.required("licenseKey").asText();
        long licenseId = issued.required("id").asLong();
        assertThat(inventory(teacher).toString()).contains(key);
        assertActivation(expect(activate(user, key), 200));
        User promoted = users.findById(user.getId()).orElseThrow();
        assertThat(promoted.getRole()).isEqualTo(Role.STUDENT);
        assertEnrolled(promoted);
        License saved = licenses.findById(licenseId).orElseThrow();
        assertThat(saved.getOwnerUserId()).isEqualTo(user.getId());
        assertThat(saved.effectiveMethod()).isEqualTo(ActivationMethod.KEY);
        assertThat(Duration.between(saved.getActivatedAt(), saved.getExpiresAt())).isEqualTo(Duration.ofDays(365));
        mvc.perform(auth(get("/groups/my"), user)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(groupId));
        mvc.perform(auth(get("/licenses/me"), user)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].valid").value(true));
        JsonNode inventory = inventory(teacher);
        assertThat(inventory.findValuesAsText("status")).containsExactlyInAnyOrder("ACTIVATED", "ASSIGNED");
        assertThat(inventory.toString()).doesNotContain(key);
        expect(activate(user(Role.USER), key), 409);
        expect(auth(post("/teacher/licenses/" + licenseId + "/recall"), teacher), 409);
        expect(auth(post("/admin/licenses/" + licenseId + "/reclaim"), admin), 409);
        assertThat(memberships.countByGroupId(groupId)).isOne();
    }

    @Test
    void unassignedKeyDoesNotChangeRoleOrEnrollAndSecondLicenseIsNotConsumed() throws Exception {
        JsonNode keys = batch(2).required("keys");
        User user = user(Role.USER);
        JsonNode result = expect(activate(user, keys.get(0).asText()), 200);
        assertThat(result.hasNonNull("groupId")).isFalse();
        assertThat(users.findById(user.getId()).orElseThrow().getRole()).isEqualTo(Role.USER);
        assertThat(students.findByUserId(user.getId())).isEmpty();
        expect(activate(user, keys.get(1).asText()), 409);
        assertThat(licenses.findByOwnerUserId(user.getId())).hasSize(1);
        expect(activate(user(Role.USER), keys.get(1).asText()), 200);
    }

    @Test
    void addingMemberIsFreeAndDirectIssueUsesOneSeatEvenForExistingMember() throws Exception {
        long batchId = assignedBatch(2);
        User member = student(universityId);
        expect(json(teacher, "/groups/" + groupId + "/students", Map.of("studentId", member.getId())), 200);
        assertThat(licenses.findByOwnerUserId(member.getId())).isEmpty();
        assertThat(inventory(teacher).findValuesAsText("status")).containsExactly("ASSIGNED", "ASSIGNED");
        JsonNode result = expect(direct(batchId, member), 200);
        assertActivation(result);
        assertThat(result.hasNonNull("licenseKey")).isFalse();
        expect(direct(batchId, member), 409);
        assertThat(licenses.findByOwnerUserId(member.getId())).extracting(License::effectiveMethod)
                .containsExactly(ActivationMethod.DIRECT);
        assertEnrolled(member);

        User newcomer = student(universityId);
        assertActivation(expect(direct(batchId, newcomer), 200));
        assertEnrolled(newcomer);
        assertThat(memberships.countByGroupId(groupId)).isEqualTo(2);
        User excess = student(universityId);
        expect(direct(batchId, excess), 409);
        assertThat(licenses.findByOwnerUserId(excess.getId())).isEmpty();
        assertThat(memberships.countByGroupId(groupId)).isEqualTo(2);
    }

    @Test
    void failureAfterEnrollmentRollsBackRoleProfileMembershipAndLicense() throws Exception {
        String key = distributeOne(assignedBatch(1), groupId).required("licenseKey").asText();
        User user = user(Role.USER);
        // Stub the target without invoking the MANDATORY transaction interceptor outside the request.
        StudentEnrollmentService target = AopTestUtils.getUltimateTargetObject(enrollment);
        doAnswer(call -> {
            call.callRealMethod();
            throw new ConflictException("Ошибка после зачисления");
        }).doCallRealMethod().when(target).enrollLicensed(any(User.class), any(Group.class), eq(true));
        expect(activate(user, key), 409);
        assertThat(users.findById(user.getId()).orElseThrow().getRole()).isEqualTo(Role.USER);
        assertThat(students.findByUserId(user.getId())).isEmpty();
        assertThat(memberships.countByGroupId(groupId)).isZero();
        assertThat(licenses.findByOwnerUserId(user.getId())).isEmpty();
        assertThat(auditLog.findAll()).noneMatch(log -> user.getId().equals(log.getActorUserId())
                && List.of("PROMOTE_STUDENT_BY_LICENSE", "ADD_STUDENT", "ACTIVATED").contains(log.getAction()));
        assertThat(inventory(teacher).findValuesAsText("status")).containsExactly("DISTRIBUTED");
        assertActivation(expect(activate(user, key), 200));
        assertEnrolled(user);
    }

    @Test
    void rejectsWrongUniversityRoleAndUnconfirmedEmailWithoutSpendingSeat() throws Exception {
        long batchId = assignedBatch(1);
        long otherUniversity = university();
        expect(distribute(batchId, group(teacher, otherUniversity), 1), 409);
        User incompatible = student(otherUniversity);
        expect(direct(batchId, incompatible), 409);
        expect(direct(batchId, user(Role.USER)), 409);
        String key = distributeOne(batchId, groupId).required("licenseKey").asText();
        User unconfirmed = user(Role.USER);
        unconfirmed.setEnabled(false);
        users.save(unconfirmed);
        expect(activate(unconfirmed, key), 403);
        expect(activate(teacher, key), 409);
        expect(activate(incompatible, key), 409);
        assertThat(students.findByUserId(incompatible.getId()).orElseThrow().getUniversityId())
                .isEqualTo(otherUniversity);
        assertThat(licenses.findByOwnerUserId(incompatible.getId())).isEmpty();
        assertThat(memberships.countByGroupId(groupId)).isZero();
        User eligible = student(universityId);
        assertActivation(expect(activate(eligible, key), 200));
        assertEnrolled(eligible);
    }

    @Test
    void teacherInventoryAndCsvAreScopedToOwnerAndGroup() throws Exception {
        long batchId = assignedBatch(2);
        User other = teacher();
        expect(auth(get("/admin/licenses/batches"), teacher), 403);
        expect(auth(get("/teacher/licenses"), user(Role.STUDENT)), 403);
        expect(distribute(batchId, group(other, universityId), 1), 404);
        JsonNode issued = distributeOne(batchId, groupId);
        JsonNode second = distributeOne(batchId, group(teacher, universityId));
        assertThat(inventory(other).size()).isZero();
        expect(auth(post("/teacher/licenses/" + issued.required("id").asLong() + "/recall"), other), 404);
        String export = "/teacher/licenses/export?groupId=" + groupId;
        expect(auth(get(export), other), 404);
        String csv = mvc.perform(auth(get(export), teacher)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).contains(issued.required("licenseKey").asText())
                .doesNotContain(second.required("licenseKey").asText());
    }

    @Test
    void recallAndReclaimInvalidateIssuedKeysAndReturnTheSameSeatToStock() throws Exception {
        long batchId = assignedBatch(1);
        JsonNode first = distributeOne(batchId, groupId);
        long id = first.required("id").asLong();
        User user = user(Role.USER);
        expect(auth(post("/teacher/licenses/" + id + "/recall"), teacher), 200);
        assertThat(inventory(teacher).findValuesAsText("status")).containsExactly("ASSIGNED");
        expect(activate(user, first.required("licenseKey").asText()), 404);
        JsonNode second = distributeOne(batchId, groupId);
        assertThat(second.required("id").asLong()).isEqualTo(id);
        assertThat(second.required("licenseKey").asText()).isNotEqualTo(first.required("licenseKey").asText());
        expect(auth(post("/admin/licenses/" + id + "/reclaim"), admin), 200);
        assertThat(inventory(teacher).size()).isZero();
        expect(activate(user, second.required("licenseKey").asText()), 404);
        User nextTeacher = teacher();
        JsonNode reassigned = expect(assign(batchId, nextTeacher, 1), 200);
        assertThat(reassigned.get(0).required("id").asLong()).isEqualTo(id);
        assertThat(inventory(nextTeacher).findValuesAsText("status")).containsExactly("ASSIGNED");
    }

    @Test
    void exceedingRemainingQuantityNeverPartiallyAssignsOrDistributes() throws Exception {
        long batchId = batch(2).required("batchId").asLong();
        expect(auth(get("/admin/licenses/batches"), admin), 200);
        expect(assign(batchId, teacher, 3), 409);
        assertThat(inventory(teacher).size()).isZero();
        expect(assign(batchId, teacher, 2), 200);
        expect(distribute(batchId, groupId, 3), 409);
        assertThat(inventory(teacher).findValuesAsText("status")).containsExactly("ASSIGNED", "ASSIGNED");
        JsonNode issued = expect(distribute(batchId, groupId, 2), 200);
        assertThat(issued.size()).isEqualTo(2);
        assertThat(issued.findValuesAsText("licenseKey")).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void concurrentActivationOfSameKeyPromotesAndEnrollsOnlyWinner() throws Exception {
        String key = distributeOne(assignedBatch(1), groupId).required("licenseKey").asText();
        User a = user(Role.USER);
        User b = user(Role.USER);
        race(activate(a, key), activate(b, key));
        assertThat(memberships.countByGroupId(groupId)).isOne();
        List<User> contenders = users.findAllById(List.of(a.getId(), b.getId()));
        assertThat(contenders).extracting(User::getRole).containsExactlyInAnyOrder(Role.USER, Role.STUDENT);
        for (User contender : contenders) {
            if (contender.getRole() == Role.STUDENT) {
                assertEnrolled(contender);
                assertThat(licenses.findByOwnerUserId(contender.getId())).hasSize(1);
            } else {
                assertThat(students.findByUserId(contender.getId())).isEmpty();
                assertThat(licenses.findByOwnerUserId(contender.getId())).isEmpty();
            }
        }
    }

    @Test
    void concurrentActivationOfDifferentKeysSpendsOnlyOneForSameStudent() throws Exception {
        JsonNode issued = expect(distribute(assignedBatch(2), groupId, 2), 200);
        User student = student(universityId);
        race(activate(student, issued.get(0).required("licenseKey").asText()),
                activate(student, issued.get(1).required("licenseKey").asText()));
        assertThat(licenses.findByOwnerUserId(student.getId())).hasSize(1);
        assertThat(inventory(teacher).findValuesAsText("status")).containsExactlyInAnyOrder("ACTIVATED", "DISTRIBUTED");
        assertEnrolled(student);
    }

    @Test
    void directAndGroupDistributionCannotSpendTheSameSeat() throws Exception {
        long id = assignedBatch(1);
        User student = student(universityId);
        race(direct(id, student), distribute(id, groupId, 1));
        JsonNode seat = inventory(teacher).required(0);
        boolean used = seat.required("status").asText().equals("ACTIVATED");
        assertThat(memberships.countByGroupId(groupId)).isEqualTo(used ? 1 : 0);
        assertThat(licenses.findByOwnerUserId(student.getId())).hasSize(used ? 1 : 0);
        if (!used) assertThat(seat.required("licenseKey").asText()).isNotBlank();
        assertCounters(id, 0, 0, used ? 0 : 1, used ? 1 : 0, 0, 0);
    }

    @Test
    void concurrentAssignmentsCannotAllocateTheLastSeatTwice() throws Exception {
        long batchId = batch(1).required("batchId").asLong();
        User other = teacher();
        race(assign(batchId, teacher, 1), assign(batchId, other, 1));
        assertThat(inventory(teacher).size() + inventory(other).size()).isOne();
    }

    private void race(MockHttpServletRequestBuilder first, MockHttpServletRequestBuilder second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier start = new CyclicBarrier(2);
        try {
            List<Future<Integer>> results = List.of(first, second).stream().map(request -> pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return mvc.perform(request).andReturn().getResponse().getStatus();
            })).toList();
            assertThat(List.of(results.get(0).get(10, TimeUnit.SECONDS), results.get(1).get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private void assertActivation(JsonNode result) {
        assertThat(result.required("id").asLong()).isPositive();
        assertThat(result.required("active").asBoolean()).isTrue();
        assertThat(result.required("groupId").asLong()).isEqualTo(groupId);
        assertThat(result.hasNonNull("expiresAt")).isTrue();
    }

    private void assertEnrolled(User user) {
        Student student = students.findByUserId(user.getId()).orElseThrow();
        assertThat(student.isVerified()).isTrue();
        assertThat(student.getUniversityId()).isEqualTo(universityId);
        assertThat(memberships.findByStudentId(student.getId())).extracting(StudentGroup::getGroupId)
                .containsExactly(groupId);
    }

    private JsonNode batch(int quantity) throws Exception {
        JsonNode result = expect(json(admin, "/admin/licenses/batch",
                Map.of("universityId", universityId, "quantity", quantity)), 201);
        assertThat(result.required("quantity").asInt()).isEqualTo(quantity);
        assertThat(result.required("keys").size()).isEqualTo(quantity);
        return result;
    }

    private long assignedBatch(int quantity) throws Exception {
        long batchId = batch(quantity).required("batchId").asLong();
        expect(assign(batchId, teacher, quantity), 200);
        return batchId;
    }

    private MockHttpServletRequestBuilder assign(long batchId, User target, int quantity) throws Exception {
        return json(admin, "/admin/licenses/batches/" + batchId + "/assign",
                Map.of("teacherUserId", target.getId(), "quantity", quantity));
    }

    private MockHttpServletRequestBuilder distribute(long batchId, long targetGroup, int quantity) throws Exception {
        return json(teacher, "/teacher/licenses/distribute",
                Map.of("batchId", batchId, "groupId", targetGroup, "quantity", quantity));
    }

    private JsonNode distributeOne(long batchId, long targetGroup) throws Exception {
        JsonNode result = expect(distribute(batchId, targetGroup, 1), 200).required(0);
        assertThat(result.required("status").asText()).isEqualTo("DISTRIBUTED");
        assertThat(result.required("licenseKey").asText()).isNotBlank();
        return result;
    }

    private MockHttpServletRequestBuilder direct(long batchId, User student) throws Exception {
        return json(teacher, "/teacher/licenses/direct",
                Map.of("batchId", batchId, "groupId", groupId, "studentId", student.getId()));
    }

    private MockHttpServletRequestBuilder activate(User user, String key) throws Exception {
        return json(user, "/licenses/activate", Map.of("licenseKey", key));
    }

    private JsonNode inventory(User owner) throws Exception {
        return expect(auth(get("/teacher/licenses"), owner), 200);
    }

    private JsonNode expect(MockHttpServletRequestBuilder request, int code) throws Exception {
        byte[] response = mvc.perform(request).andExpect(status().is(code)).andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(response);
    }

    private MockHttpServletRequestBuilder json(User user, String path, Object body) throws Exception {
        return auth(post(path), user).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, User user) {
        return request.header("Authorization", "Bearer " + jwt.generateAccessToken(UserDetailsImpl.build(user)));
    }

    private User user(Role role) {
        User user = new User();
        user.setFirstName("Иван");
        user.setLastName("Иванов");
        user.setEmail(UUID.randomUUID() + "@example.ru");
        user.setPassword("unused-for-jwt-tests");
        user.setRole(role);
        user.setEnabled(true);
        return users.save(user);
    }

    private User teacher() {
        User user = user(Role.TEACHER);
        Teacher profile = new Teacher();
        profile.setUserId(user.getId());
        profile.setFullName("Иван Иванов");
        profile.setVerified(true);
        teachers.save(profile);
        return user;
    }

    private User student(long universityId) {
        User user = user(Role.STUDENT);
        Student profile = new Student();
        profile.setUserId(user.getId());
        profile.setFullName("Иван Иванов");
        profile.setUniversityId(universityId);
        profile.setVerified(true);
        students.save(profile);
        return user;
    }

    private long university() {
        University university = new University();
        university.setName("Университет " + UUID.randomUUID());
        return universities.save(university).getId();
    }

    private long group(User owner, long universityId) {
        Group group = new Group();
        group.setGroupName("Группа 1");
        group.setTeacherId(teachers.findByUserId(owner.getId()).orElseThrow().getId());
        group.setUniversityId(universityId);
        return groups.save(group).getId();
    }
}
