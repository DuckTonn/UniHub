package com.unihub.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

@Service
public class PasswordResetService {
    private final JdbcClient jdbc;
    private final StringRedisTemplate redis;
    private final PasswordEncoder passwords;
    private final boolean enabled;
    private final byte[] secret;

    public PasswordResetService(JdbcClient jdbc, StringRedisTemplate redis, PasswordEncoder passwords,
                                @Value("${app.password-reset.enabled}") boolean enabled,
                                @Value("${app.password-reset.secret}") String secret) {
        if (enabled && secret.length() < 32) {
            throw new IllegalStateException("PASSWORD_RESET_SECRET must contain at least 32 characters");
        }
        this.jdbc = jdbc;
        this.redis = redis;
        this.passwords = passwords;
        this.enabled = enabled;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public void request(String email) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset is unavailable");
        }
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        String rateKey = "password-reset:email:" + HexFormat.of().formatHex(hmac("email:" + normalized));
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(rateKey, "1", Duration.ofMinutes(5)))) {
            return;
        }

        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO password_reset_requests (id, user_id, token_hash, expires_at)
                SELECT :id, min(id), :hash, now() + interval '30 minutes'
                FROM (SELECT id FROM users WHERE lower(email) = :email AND status = 'ACTIVE' AND password IS NOT NULL
                      FOR SHARE) candidates
                HAVING count(*) = 1
                """).param("id", id).param("hash", hash(token(id))).param("email", normalized).update();
    }

    @Transactional
    public void confirm(String token, String password) {
        if (!enabled) {
            throw invalidLink();
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Password must use at most 72 bytes");
        }
        String hash = hash(token);
        long user = jdbc.sql("""
                SELECT u.id FROM users u JOIN password_reset_requests r ON r.user_id = u.id
                WHERE r.token_hash = ? AND r.used_at IS NULL AND r.expires_at > now()
                  AND u.status = 'ACTIVE' AND u.password IS NOT NULL
                FOR UPDATE OF u
                """).param(hash).query(Long.class).optional().orElseThrow(PasswordResetService::invalidLink);
        if (jdbc.sql("""
                UPDATE password_reset_requests SET used_at = now()
                WHERE token_hash = ? AND used_at IS NULL AND expires_at > clock_timestamp()
                """).param(hash).update() != 1) {
            throw invalidLink();
        }
        jdbc.sql("UPDATE users SET password = ?, refresh_version = refresh_version + 1 WHERE id = ?")
                .params(passwords.encode(password), user).update();
        jdbc.sql("UPDATE password_reset_requests SET used_at = now() WHERE user_id = ? AND used_at IS NULL")
                .param(user).update();
    }

    String token(UUID id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac("reset:" + id));
    }

    String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private byte[] hmac(String value) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static IllegalArgumentException invalidLink() {
        return new IllegalArgumentException("This reset link is invalid or expired");
    }
}
