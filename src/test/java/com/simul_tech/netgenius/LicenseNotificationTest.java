package com.simul_tech.netgenius;

import com.simul_tech.netgenius.enums.Role;
import com.simul_tech.netgenius.models.LicenseNotification;
import com.simul_tech.netgenius.models.User;
import com.simul_tech.netgenius.repositories.LicenseNotificationRepository;
import com.simul_tech.netgenius.repositories.UserRepository;
import com.simul_tech.netgenius.services.LicenseNotificationDispatcher;
import com.simul_tech.netgenius.services.LicenseNotificationService;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "app.frontend-url=https://frontend.example.test/")
class LicenseNotificationTest {
    @Autowired LicenseNotificationService notifications;
    @Autowired LicenseNotificationDispatcher dispatcher;
    @Autowired LicenseNotificationRepository outbox;
    @Autowired UserRepository users;
    @Autowired TransactionTemplate transaction;
    @MockitoBean JavaMailSender mail;
    private User teacher;

    @BeforeEach
    void setUp() {
        when(mail.createMimeMessage()).thenAnswer(call -> new MimeMessage(Session.getInstance(new Properties())));
        teacher = new User();
        teacher.setEmail(UUID.randomUUID() + "@example.ru");
        teacher.setFirstName("Иван");
        teacher.setLastName("Петров");
        teacher.setRole(Role.TEACHER);
        teacher.setEnabled(true);
        teacher.setPassword("unused");
        users.save(teacher);
    }

    @Test
    void onlySendsAfterCommitAndLinksToTeacherCabinet() throws Exception {
        transaction.executeWithoutResult(status -> {
            notifications.enqueue(teacher, 42L, "Лицей <А>", 17);
            verify(mail, never()).send(any(MimeMessage.class));
        });
        var sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail).send(sent.capture());
        assertThat(sent.getValue().getAllRecipients()[0].toString()).isEqualTo(teacher.getEmail());
        assertThat(body(sent.getValue())).contains("Лицей &lt;А&gt;", "17",
                        "href=\"https://frontend.example.test/teacher-profile\"")
                .doesNotContain("<А>", "token=", "licenseKey");
        assertThat(entry().getStatus()).isEqualTo(LicenseNotification.Status.SENT);
    }

    @Test
    void rollbackDoesNotSendOrKeepNotification() {
        long before = outbox.count();
        transaction.executeWithoutResult(status -> {
            notifications.enqueue(teacher, 42L, "Лицей", 17);
            status.setRollbackOnly();
        });
        dispatcher.retryPending();
        verify(mail, never()).send(any(MimeMessage.class));
        assertThat(outbox.count()).isEqualTo(before);
    }

    @Test
    void smtpFailureKeepsCommittedNotificationForRetry() {
        doThrow(new MailSendException("SMTP unavailable")).doNothing().when(mail).send(any(MimeMessage.class));
        notifications.enqueue(teacher, 42L, "Лицей", 17);
        LicenseNotification pending = entry();
        assertThat(pending.getBatchId()).isEqualTo(42L);
        assertThat(pending.getStatus()).isEqualTo(LicenseNotification.Status.PENDING);
        assertThat(pending.getAttempts()).isOne();
        assertThat(pending.getNextAttemptAt()).isAfter(Instant.now());
        dispatcher.retryPending();
        verify(mail).send(any(MimeMessage.class));

        pending.setNextAttemptAt(Instant.now().minusSeconds(1));
        outbox.save(pending);
        dispatcher.retryPending();
        notifications.deliver(pending.getId());
        verify(mail, times(2)).send(any(MimeMessage.class));
        assertThat(entry().getStatus()).isEqualTo(LicenseNotification.Status.SENT);
        assertThat(entry().getAttempts()).isEqualTo(2);
    }

    @Test
    void retryDoesNotUseAnUnconfirmedAddress() {
        doThrow(new MailSendException("SMTP unavailable")).when(mail).send(any(MimeMessage.class));
        notifications.enqueue(teacher, 42L, "Лицей", 17);
        teacher.setEnabled(false);
        teacher.setEmail(UUID.randomUUID() + "@example.ru");
        users.save(teacher);
        LicenseNotification pending = entry();
        pending.setNextAttemptAt(Instant.now().minusSeconds(1));
        outbox.save(pending);
        dispatcher.retryPending();
        verify(mail).send(any(MimeMessage.class));
        assertThat(entry().getStatus()).isEqualTo(LicenseNotification.Status.CANCELLED);
    }

    private LicenseNotification entry() {
        return outbox.findAll().stream().filter(n -> n.getTeacherUserId().equals(teacher.getId()))
                .findFirst().orElseThrow();
    }

    private String body(Part part) throws Exception {
        Object content = part.getContent();
        return content instanceof Multipart multipart ? body(multipart.getBodyPart(0)) : (String) content;
    }
}
