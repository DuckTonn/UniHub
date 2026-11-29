package com.unihub.backend.controller;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/email-deliveries")
@RequiredArgsConstructor
public class AdminEmailController {
    private final JdbcClient jdbc;
    public enum Status { ALL, QUEUED, SENDING, SUBMITTED, FAILED, DELIVERY_UNKNOWN, EXPIRED }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public List<Delivery> recent(@RequestParam(defaultValue = "ALL") Status status,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int page) {
        return jdbc.sql("""
                SELECT * FROM (
                    SELECT id::text AS reference, 'PASSWORD_RESET' AS type, delivery_status AS status,
                           failure_code, created_at, delivery_at
                    FROM password_reset_requests
                    UNION ALL
                    SELECT id::text, 'WORKSHOP_NOTIFICATION',
                           CASE status WHEN 'SUCCESS' THEN 'SUBMITTED' WHEN 'FAILED' THEN 'DELIVERY_UNKNOWN' ELSE 'QUEUED' END,
                           CASE WHEN status = 'FAILED' THEN 'SMTP_OUTCOME_UNCERTAIN' END,
                           created_at AT TIME ZONE 'Asia/Ho_Chi_Minh', NULL::timestamptz
                    FROM notifications WHERE channel = 'EMAIL'
                ) deliveries
                WHERE :status = 'ALL' OR status = :status
                ORDER BY created_at DESC, type, reference LIMIT :size OFFSET :offset
                """).param("status", status.name()).param("size", size).param("offset", page * size)
                .query((row, i) -> new Delivery(row.getString("reference"), row.getString("type"),
                        row.getString("status"), row.getString("failure_code"),
                        row.getObject("created_at", OffsetDateTime.class), row.getObject("delivery_at", OffsetDateTime.class)))
                .list();
    }

    public record Delivery(String reference, String type, String status, String failureCode,
                           OffsetDateTime createdAt, OffsetDateTime deliveryAt) {}
}
