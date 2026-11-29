package com.unihub.backend.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class WorkshopAuditService {
    private static final int PAGE_SIZE = 25;
    private final JdbcClient jdbc;

    public enum Action {
        SCHEDULE_UPDATED, WORKSHOP_PUBLISHED, WORKSHOP_CANCELLED, ATTENDANCE_EXPORTED,
        SANDBOX_REFUND_REQUESTED, SANDBOX_REFUND_OUTCOME, CERTIFICATE_REVOKED,
        STAFF_ASSIGNED, STAFF_REVOKED, STAFF_POLICY_CHANGED, CHECKIN_HANDOFF_SUBMITTED, CHECKIN_HANDOFF_DECIDED
    }

    public record Entry(long id, Long actorId, String actorName, String action, String targetId, String detail, String requestId,
                        @JsonFormat(shape = JsonFormat.Shape.STRING) OffsetDateTime occurredAt) {}
    public record AuditPage(List<Entry> content, Long nextBefore) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long workshopId, Action action, String target, String detail) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        Long actor = authentication != null && authentication.getPrincipal() instanceof Long id ? id : null;
        insert(workshopId, action, target, detail, actor);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long workshopId, Action action, String target, String detail, long actor) {
        insert(workshopId, action, target, detail, actor);
    }

    private void insert(long workshopId, Action action, String target, String detail, Long actor) {
        jdbc.sql("""
                INSERT INTO workshop_audit_events (workshop_id, actor_id, action, target_id, detail, request_id)
                VALUES (:workshop, :actor, :action, :target, :detail, :request)
                """).param("workshop", workshopId).param("actor", actor, java.sql.Types.BIGINT)
                .param("action", action.name()).param("target", target).param("detail", detail)
                .param("request", MDC.get("requestId"), java.sql.Types.VARCHAR).update();
    }

    public AuditPage list(long workshopId, long before) {
        var rows = jdbc.sql("""
                SELECT e.id, e.actor_id, u.full_name AS actor_name, e.action, e.target_id, e.detail, e.request_id, e.occurred_at
                FROM workshop_audit_events e LEFT JOIN users u ON u.id = e.actor_id
                WHERE e.workshop_id = :workshop AND e.id < :before
                ORDER BY e.id DESC LIMIT :size
                """).param("workshop", workshopId).param("before", before).param("size", PAGE_SIZE + 1)
                .query(Entry.class).list();
        if (rows.size() <= PAGE_SIZE) return new AuditPage(rows, null);
        return new AuditPage(rows.subList(0, PAGE_SIZE), rows.get(PAGE_SIZE - 1).id());
    }
}
