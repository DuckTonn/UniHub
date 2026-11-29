package com.unihub.backend.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.unihub.backend.dto.CheckinSyncRequest;
import com.unihub.backend.dto.CheckinSyncRequest.CheckinEntry;
import com.unihub.backend.dto.CheckinSyncResponse;
import com.unihub.backend.exception.ConflictException;
import com.unihub.backend.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

import static com.unihub.backend.service.WorkshopAuditService.Action.CHECKIN_HANDOFF_DECIDED;
import static com.unihub.backend.service.WorkshopAuditService.Action.CHECKIN_HANDOFF_SUBMITTED;

@Service
@RequiredArgsConstructor
public class CheckinHandoffService {
    private final JdbcClient jdbc;
    private final JdbcTemplate batches;
    private final WorkshopStaffService staff;
    private final CheckinService checkins;
    private final WorkshopAuditService audit;

    private record Handoff(long id, String status) {}
    private record Outcome(int ordinal, String outcome) {}
    public record Receipt(long id, String status, CheckinSyncResponse result) {}
    public record Summary(long id, long staffId, String staffName, int totalScans, int matchedScans, String status,
            @JsonFormat(shape = JsonFormat.Shape.STRING) OffsetDateTime submittedAt) {}
    public record HandoffPage(List<Summary> content, Long nextBefore) {}
    public enum Decision { APPROVE, REJECT }

    @Transactional
    public Receipt submit(CheckinSyncRequest request, long staffId) {
        var records = canonicalRecords(request);
        long workshopId = request.getWorkshopId();
        var workshop = staff.lockWorkshop(workshopId);
        staff.lockCurrentStaff(staffId);
        String fingerprint = digest(records);
        var replay = jdbc.sql("""
                SELECT id, status FROM checkin_handoffs WHERE workshop_id = :workshop AND staff_id = :staff AND digest = :digest
                """).param("workshop", workshopId).param("staff", staffId).param("digest", fingerprint)
                .query(Handoff.class).optional();
        if (replay.isPresent()) return receipt(replay.get(), records);

        staff.requireHandoffAccess(workshop, staffId);
        if (!List.of("PUBLISHED", "COMPLETED").contains(workshop.getStatus())) {
            throw new ConflictException("This workshop cannot receive check-in handoffs");
        }
        long id = jdbc.sql("""
                INSERT INTO checkin_handoffs (workshop_id, staff_id, digest, status)
                VALUES (:workshop, :staff, :digest, 'PENDING') RETURNING id
                """).param("workshop", workshopId).param("staff", staffId).param("digest", fingerprint)
                .query(Long.class).single();
        var tickets = checkins.confirmedTickets(request);
        var rows = new java.util.ArrayList<Object[]>(records.size());
        for (int i = 0; i < records.size(); i++) {
            var entry = records.get(i);
            var ticket = tickets.get(entry.getQrCode());
            rows.add(new Object[]{id, i, ticket == null ? null : ticket.getId(), entry.getScannedAt()});
        }
        batches.batchUpdate("""
                INSERT INTO checkin_handoff_entries (handoff_id, ordinal, registration_id, scanned_at)
                VALUES (?, ?, ?, ?)
                """, rows, new int[]{java.sql.Types.BIGINT, java.sql.Types.INTEGER, java.sql.Types.BIGINT, java.sql.Types.TIMESTAMP});
        audit.record(workshopId, CHECKIN_HANDOFF_SUBMITTED, Long.toString(id),
                "scans=" + records.size() + ", matched=" + tickets.size(), staffId);
        return new Receipt(id, "PENDING", null);
    }

    @Transactional(readOnly = true)
    public HandoffPage list(long workshopId, long before) {
        var rows = jdbc.sql("""
                SELECT b.id, b.staff_id, u.full_name AS staff_name, count(e.ordinal) AS total_scans,
                       count(e.registration_id) AS matched_scans, b.status, b.submitted_at
                FROM checkin_handoffs b JOIN users u ON u.id = b.staff_id
                JOIN checkin_handoff_entries e ON e.handoff_id = b.id
                WHERE b.workshop_id = :workshop AND b.id < :before
                GROUP BY b.id, u.full_name ORDER BY b.id DESC LIMIT 26
                """).param("workshop", workshopId).param("before", before).query(Summary.class).list();
        return rows.size() <= 25 ? new HandoffPage(rows, null)
                : new HandoffPage(rows.subList(0, 25), rows.get(24).id());
    }

    @Transactional
    public void decide(long workshopId, long handoffId, long adminId, Decision decision, String reason) {
        var workshop = staff.lockWorkshop(workshopId);
        var existing = jdbc.sql("SELECT status FROM checkin_handoffs WHERE id = :id AND workshop_id = :workshop")
                .param("id", handoffId).param("workshop", workshopId).query(String.class).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Check-in handoff not found"));
        String result = decision == Decision.APPROVE ? "APPROVED" : "REJECTED";
        if (existing.equals(result)) return;
        if (!"PENDING".equals(existing)) throw new ConflictException("This handoff already has a decision");
        if (decision == Decision.APPROVE) {
            if (!List.of("PUBLISHED", "COMPLETED").contains(workshop.getStatus())) {
                throw new ConflictException("Check-ins cannot be imported for this workshop");
            }
            apply(workshopId, handoffId);
        }
        jdbc.sql("""
                UPDATE checkin_handoffs SET status = :status, decided_at = clock_timestamp(),
                    decided_by = :admin, decision_reason = :reason WHERE id = :id
                """).param("status", result).param("admin", adminId).param("reason", reason.strip())
                .param("id", handoffId).update();
        audit.record(workshopId, CHECKIN_HANDOFF_DECIDED, Long.toString(handoffId), "status=" + result, adminId);
    }

    private void apply(long workshopId, long handoffId) {
        jdbc.sql("""
                WITH eligible AS (
                    SELECT e.registration_id, e.scanned_at
                    FROM checkin_handoff_entries e JOIN registrations r ON r.id = e.registration_id
                    WHERE e.handoff_id = :id AND r.workshop_id = :workshop AND r.status = 'SUCCESS'
                ), recorded AS (
                    INSERT INTO checkin_records (registration_id, scanned_at, synced_at)
                    SELECT registration_id, scanned_at, :now FROM eligible
                    ON CONFLICT (registration_id) DO NOTHING RETURNING registration_id
                )
                UPDATE checkin_handoff_entries e SET outcome = CASE
                    WHEN EXISTS (SELECT 1 FROM recorded n WHERE n.registration_id = e.registration_id) THEN 'RECORDED'
                    WHEN EXISTS (SELECT 1 FROM eligible a WHERE a.registration_id = e.registration_id) THEN 'DUPLICATE'
                    ELSE 'REJECTED' END
                WHERE e.handoff_id = :id
                """).param("id", handoffId).param("workshop", workshopId).param("now", LocalDateTime.now()).update();
    }

    private Receipt receipt(Handoff handoff, List<CheckinEntry> sorted) {
        if (!"APPROVED".equals(handoff.status())) return new Receipt(handoff.id(), handoff.status(), null);
        var outcomes = jdbc.sql("""
                SELECT ordinal, outcome FROM checkin_handoff_entries WHERE handoff_id = :id ORDER BY ordinal
                """).param("id", handoff.id()).query(Outcome.class).list();
        var result = new CheckinSyncResponse();
        result.setTotalReceived(sorted.size());
        for (var row : outcomes) {
            switch (row.outcome()) {
                case "RECORDED" -> result.setSuccessCount(result.getSuccessCount() + 1);
                case "DUPLICATE" -> result.setDuplicateCount(result.getDuplicateCount() + 1);
                default -> result.getFailures().add(new CheckinSyncResponse.FailedEntry(
                        sorted.get(row.ordinal()).getQrCode(), "Ticket is not eligible for this workshop"));
            }
        }
        result.setFailedCount(result.getFailures().size());
        return new Receipt(handoff.id(), handoff.status(), result);
    }

    private List<CheckinEntry> canonicalRecords(CheckinSyncRequest request) {
        var records = request.getRecords();
        if (request.getWorkshopId() <= 0 || records.isEmpty() || records.size() > 1000
                || records.stream().anyMatch(r -> r.getQrCode().isBlank() || r.getQrCode().length() > 255)
                || records.stream().map(CheckinEntry::getQrCode).distinct().count() != records.size()) {
            throw new IllegalArgumentException("A handoff requires 1–1000 unique check-in tickets");
        }
        return records.stream().sorted(Comparator.comparing(CheckinEntry::getQrCode)).toList();
    }

    private String digest(List<CheckinEntry> sorted) {
        try {
            var message = MessageDigest.getInstance("SHA-256");
            for (var record : sorted) {
                byte[] qr = record.getQrCode().getBytes(StandardCharsets.UTF_8);
                byte[] time = record.getScannedAt().toString().getBytes(StandardCharsets.UTF_8);
                message.update(ByteBuffer.allocate(8).putInt(qr.length).putInt(time.length).array());
                message.update(qr);
                message.update(time);
            }
            return HexFormat.of().formatHex(message.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
