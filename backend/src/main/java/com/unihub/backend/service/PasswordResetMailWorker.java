package com.unihub.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "app.password-reset.enabled", havingValue = "true")
public class PasswordResetMailWorker {
    private final JdbcClient jdbc;
    private final PasswordResetService recovery;
    private final JavaMailSender mail;
    private final String sender;
    private final boolean emailEnabled;
    private final String resetPage;

    public PasswordResetMailWorker(JdbcClient jdbc, PasswordResetService recovery, JavaMailSender mail,
                                   @Value("${spring.mail.username:}") String sender,
                                   @Value("${notification.email.enabled}") boolean emailEnabled,
                                   @Value("${spring.application.frontend-url}") String frontendUrl) {
        URI origin = URI.create(frontendUrl);
        boolean loopback = "localhost".equals(origin.getHost()) || "127.0.0.1".equals(origin.getHost());
        if (origin.getHost() == null || origin.getUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || !("https".equals(origin.getScheme()) || (loopback && "http".equals(origin.getScheme())))) {
            throw new IllegalStateException("Password reset requires a trusted HTTPS frontend or HTTP loopback");
        }
        this.resetPage = origin.resolve("/reset-password").toString();
        this.jdbc = jdbc;
        this.recovery = recovery;
        this.mail = mail;
        this.sender = sender;
        this.emailEnabled = emailEnabled;
    }

    @Scheduled(fixedDelayString = "${app.password-reset.poll-interval:PT2S}",
            initialDelayString = "${app.password-reset.initial-delay:PT2S}", scheduler = "passwordResetScheduler")
    void deliver() {
        jdbc.sql("""
                UPDATE password_reset_requests SET delivery_status = 'DELIVERY_UNKNOWN', failure_code = 'WORKER_INTERRUPTED'
                WHERE delivery_status = 'SENDING' AND delivery_at < now() - interval '2 minutes'
                """).update();
        jdbc.sql("""
                UPDATE password_reset_requests SET delivery_status = 'EXPIRED'
                WHERE delivery_status = 'QUEUED' AND (expires_at <= now() OR used_at IS NOT NULL)
                """).update();
        jdbc.sql("""
                WITH due AS (
                    SELECT r.id, u.email, r.token_hash FROM password_reset_requests r JOIN users u ON u.id = r.user_id
                    WHERE r.delivery_status = 'QUEUED' AND r.expires_at > now() AND r.used_at IS NULL
                    ORDER BY r.created_at, r.id LIMIT 1 FOR UPDATE OF r SKIP LOCKED
                )
                UPDATE password_reset_requests r SET delivery_status = 'SENDING', delivery_at = now()
                FROM due WHERE r.id = due.id RETURNING r.id, due.email, due.token_hash
                """).query((row, index) -> new Delivery(row.getObject("id", UUID.class), row.getString("email"),
                        row.getString("token_hash"))).optional().ifPresent(this::send);
    }

    private void send(Delivery delivery) {
        String token = recovery.token(delivery.id());
        if (!emailEnabled || sender.isBlank() || !recovery.hash(token).equals(delivery.hash())) {
            finish(delivery.id(), "FAILED", "EMAIL_CONFIGURATION");
            return;
        }
        try {
            var message = mail.createMimeMessage();
            var helper = new MimeMessageHelper(message, "UTF-8");
            helper.setFrom(sender);
            helper.setTo(delivery.email());
            helper.setSubject("Reset your UniHub password");
            helper.setText("""
                    A password reset was requested for your UniHub account.
                    Open this link within 30 minutes to choose a new password:

                    %s#token=%s

                    If you did not request a reset, you can ignore this message.
                    """.formatted(resetPage, token));
            mail.send(message);
        } catch (MailAuthenticationException exception) {
            finish(delivery.id(), "FAILED", "SMTP_AUTH_REJECTED");
            return;
        } catch (Exception exception) {
            finish(delivery.id(), "DELIVERY_UNKNOWN", "SMTP_OUTCOME_UNCERTAIN");
            return;
        }
        finish(delivery.id(), "SUBMITTED", null);
    }

    private void finish(UUID id, String status, String reason) {
        jdbc.sql("""
                UPDATE password_reset_requests SET delivery_status = ?, failure_code = ?, delivery_at = now()
                WHERE id = ? AND delivery_status = 'SENDING'
                """).params(status, reason, id).update();
    }

    private record Delivery(UUID id, String email, String hash) {}
}
