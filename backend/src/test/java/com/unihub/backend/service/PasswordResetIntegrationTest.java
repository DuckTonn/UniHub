package com.unihub.backend.service;

import com.unihub.backend.dto.LoginRequest;
import com.unihub.backend.dto.RefreshTokenRequest;
import com.unihub.backend.exception.UnauthorizedException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "app.password-reset.enabled=true", "app.password-reset.secret=recovery-fixture-only-secret-key-123456789",
        "app.password-reset.initial-delay=PT1H", "spring.mail.username=qa@example.test",
        "notification.email.enabled=true", "management.health.mail.enabled=false",
        "app.scheduled-maintenance.enabled=false"
})
class PasswordResetIntegrationTest {
    @Autowired private PasswordResetService reset;
    @Autowired private PasswordResetMailWorker worker;
    @Autowired private AuthService auth;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder encoder;
    @MockitoBean private JavaMailSender mail;

    @Test
    void mailsOnceAndConsumesOnlyOnceAcrossConcurrentConfirmations() throws Exception {
        String email = seed();
        var session = auth.browserLogin(login(email, "Old QA password 123!"));
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(mail.createMimeMessage()).thenReturn(message);
        reset.request(email.toUpperCase(java.util.Locale.ROOT));
        reset.request(email);
        reset.request("missing-" + UUID.randomUUID() + "@example.test");
        worker.deliver();
        worker.deliver();
        verify(mail, times(1)).send(any(MimeMessage.class));
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo(email);
        var link = Pattern.compile("http://localhost:5173/reset-password#token=([A-Za-z0-9_-]{43})")
                .matcher((String) message.getContent());
        assertThat(link.find()).isTrue();
        String token = link.group(1);
        assertThat(jdbc.queryForObject("""
                SELECT delivery_status FROM password_reset_requests r JOIN users u ON u.id=r.user_id WHERE u.email=?
                """, String.class, email)).isEqualTo("SUBMITTED");

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> { start.await(); return tryConfirm(token); });
            var second = executor.submit(() -> { start.await(); return tryConfirm(token); });
            start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS) != second.get(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThatThrownBy(() -> auth.browserLogin(login(email, "Old QA password 123!")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> auth.refreshToken(RefreshTokenRequest.builder().refreshToken(session.getRefreshToken()).build()))
                .isInstanceOf(UnauthorizedException.class);
        var updated = auth.browserLogin(login(email, "New QA password 456!"));
        assertThat(auth.refreshToken(RefreshTokenRequest.builder().refreshToken(updated.getRefreshToken()).build()).getUserId())
                .isEqualTo(updated.getUserId());
    }

    @Test
    void expiredAndInterruptedRequestsDoNotSend() {
        String email = seed();
        reset.request(email);
        var id = jdbc.queryForObject("""
                SELECT r.id FROM password_reset_requests r JOIN users u ON u.id=r.user_id WHERE u.email=?
                """, UUID.class, email);
        jdbc.update("UPDATE password_reset_requests SET expires_at=now()-interval '1 second' WHERE id=?", id);
        assertThatThrownBy(() -> reset.confirm(reset.token(id), "New QA password 456!")).isInstanceOf(IllegalArgumentException.class);
        worker.deliver();
        assertThat(status(id)).isEqualTo("EXPIRED");
        jdbc.update("""
                UPDATE password_reset_requests SET delivery_status='SENDING', delivery_at=now()-interval '3 minutes'
                WHERE id=?
                """, id);
        worker.deliver();
        assertThat(status(id)).isEqualTo("DELIVERY_UNKNOWN");
        verifyNoInteractions(mail);
    }

    private boolean tryConfirm(String token) {
        try {
            reset.confirm(token, "New QA password 456!");
            return true;
        } catch (IllegalArgumentException invalidLink) {
            return false;
        }
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT delivery_status FROM password_reset_requests WHERE id=?", String.class, id);
    }

    private LoginRequest login(String email, String password) {
        return LoginRequest.builder().email(email).password(password).build();
    }

    private String seed() {
        String email = "recovery-" + UUID.randomUUID() + "@example.test";
        jdbc.update("""
                INSERT INTO users (email,full_name,role,status,password) VALUES (?, 'Recovery fixture','STUDENT','ACTIVE',?)
                """, email, encoder.encode("Old QA password 123!"));
        return email;
    }
}
