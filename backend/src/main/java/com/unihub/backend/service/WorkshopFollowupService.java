package com.unihub.backend.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.unihub.backend.entity.Workshop;
import com.unihub.backend.exception.ConflictException;
import com.unihub.backend.exception.ResourceNotFoundException;
import com.unihub.backend.repository.WorkshopRepository;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class WorkshopFollowupService {
    private static final int QUESTION_VERSION = 1;
    private static final int TEMPLATE_VERSION = 1;
    private static final int MIN_REPORT_SIZE = 5;
    private final JdbcClient jdbc;
    private final WorkshopRepository workshops;
    private final WorkshopAuditService audit;

    @Value("${app.followup.feedback-enabled}")
    private boolean feedbackEnabled;
    @Value("${app.followup.feedback-window}")
    private Duration feedbackWindow;
    @Value("${app.followup.issuance-enabled}")
    private boolean issuanceEnabled;
    @Value("${app.followup.reconciliation-window}")
    private Duration reconciliationWindow;
    @Value("${app.followup.issuer}")
    private String issuer;

    public record Feedback(@NotNull @Min(1) @Max(5) Integer satisfaction,
                           @NotNull @Min(1) @Max(5) Integer contentRating, @Size(max = 1000) String comment) {}
    public record StudentFollowup(String workshopTitle, boolean checkedIn, boolean feedbackOpen,
                                  Feedback feedback, String certificateStatus) {}
    public record FeedbackSummary(boolean suppressed, Long responses, Double satisfaction, Double contentRating) {}
    public record Job(long id, String status, int issuedCount) {}
    public record Certificate(long registrationId, String workshopTitle, String recipientName,
                              String issuer, int templateVersion, LocalDate issuedOn, UUID verificationCode) {}
    public record CertificateRow(long registrationId, String recipientName,
                                 @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate issuedOn, boolean revoked) {}
    public record Verification(String status, String workshopTitle, String issuer,
                               @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate issuedOn) {}

    private record Attendance(long workshopId, String workshopTitle, String workshopStatus, LocalDateTime endTime,
                              String registrationStatus, boolean checkedIn, String certificateStatus) {}
    private record FeedbackAverages(long responses, Double satisfaction, Double contentRating) {}

    @Transactional(readOnly = true)
    public StudentFollowup student(long registrationId, long userId) {
        Attendance attendance = attendance(registrationId, userId);
        Feedback feedback = jdbc.sql("""
                SELECT satisfaction, content_rating, comment FROM workshop_feedback WHERE registration_id = :id
                """).param("id", registrationId).query(Feedback.class).optional().orElse(null);
        return new StudentFollowup(attendance.workshopTitle(), attendance.checkedIn(),
                feedbackOpen(attendance, LocalDateTime.now()), feedback, attendance.certificateStatus());
    }

    @Transactional
    public void submitFeedback(long registrationId, long userId, Feedback feedback) {
        Attendance attendance = attendance(registrationId, userId);
        lockWorkshop(attendance.workshopId());
        attendance = attendance(registrationId, userId);
        if (!feedbackOpen(attendance, LocalDateTime.now())) {
            throw new ConflictException("Feedback is unavailable for this registration");
        }
        int changed = jdbc.sql("""
                INSERT INTO workshop_feedback (registration_id, question_version, satisfaction, content_rating, comment)
                VALUES (:id, :version, :satisfaction, :content, :comment)
                ON CONFLICT (registration_id) DO UPDATE
                SET satisfaction = excluded.satisfaction, content_rating = excluded.content_rating,
                    comment = excluded.comment, updated_at = now()
                WHERE workshop_feedback.question_version = excluded.question_version
                """).param("id", registrationId).param("version", QUESTION_VERSION)
                .param("satisfaction", feedback.satisfaction()).param("content", feedback.contentRating())
                .param("comment", feedback.comment() == null ? "" : feedback.comment().strip()).update();
        if (changed == 0) throw new ConflictException("The previous questionnaire version is closed");
    }

    @Transactional(readOnly = true)
    public FeedbackSummary feedbackSummary(long workshopId) {
        var summary = jdbc.sql("""
                SELECT count(*) AS responses, round(avg(f.satisfaction), 1) AS satisfaction,
                       round(avg(f.content_rating), 1) AS content_rating
                FROM workshop_feedback f JOIN registrations r ON r.id = f.registration_id
                WHERE r.workshop_id = :workshop AND f.question_version = :version
                """).param("workshop", workshopId).param("version", QUESTION_VERSION).query(FeedbackAverages.class).single();
        return summary.responses() < MIN_REPORT_SIZE ? new FeedbackSummary(true, null, null, null)
                : new FeedbackSummary(false, summary.responses(), summary.satisfaction(), summary.contentRating());
    }

    @Transactional
    public Job queueIssuance(long workshopId, long adminId) {
        Workshop workshop = lockWorkshop(workshopId);
        requireIssuanceOpen(workshop);
        return latestJob(workshopId).filter(job -> !"COMPLETED".equals(job.status())).map(job -> {
            if ("FAILED".equals(job.status())) {
                jdbc.sql("UPDATE certificate_issue_jobs SET status = 'PENDING', completed_at = NULL WHERE id = :id AND status = 'FAILED'")
                        .param("id", job.id()).update();
            }
            return new Job(job.id(), "PENDING", 0);
        }).orElseGet(() -> jdbc.sql("""
                INSERT INTO certificate_issue_jobs (workshop_id, requested_by, status) VALUES (:workshop, :admin, 'PENDING')
                RETURNING id, status, issued_count
                """).param("workshop", workshopId).param("admin", adminId).query(Job.class).single());
    }

    public java.util.Optional<Job> latestJob(long workshopId) {
        return jdbc.sql("""
                SELECT id, status, issued_count FROM certificate_issue_jobs WHERE workshop_id = :workshop
                ORDER BY id DESC LIMIT 1
                """).param("workshop", workshopId).query(Job.class).optional();
    }

    public List<Long> pendingJobs() {
        return issuanceEnabled ? jdbc.sql("""
                SELECT id FROM certificate_issue_jobs WHERE status = 'PENDING' ORDER BY id LIMIT 20
                """).query(Long.class).list() : List.of();
    }

    @Transactional
    public void issue(long jobId) {
        if (!issuanceEnabled) return;
        var pending = jdbc.sql("""
                SELECT workshop_id FROM certificate_issue_jobs WHERE id = :id AND status = 'PENDING'
                """).param("id", jobId).query(Long.class).optional();
        if (pending.isEmpty()) return;
        long workshopId = pending.get();
        Workshop workshop = lockWorkshop(workshopId);
        if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM certificate_issue_jobs WHERE id = :id AND status = 'PENDING')")
                .param("id", jobId).query(Boolean.class).single()) return;
        requireIssuanceOpen(workshop);
        int count = jdbc.sql("""
                INSERT INTO workshop_certificates (registration_id, workshop_id, issue_job_id, workshop_title,
                                                   recipient_name, issuer, template_version, issued_on)
                SELECT r.id, r.workshop_id, :job, :title, u.full_name, :issuer, :version, :date
                FROM registrations r JOIN users u ON u.id = r.user_id
                JOIN checkin_records c ON c.registration_id = r.id
                WHERE r.workshop_id = :workshop AND r.status = 'SUCCESS' AND u.role = 'STUDENT'
                ON CONFLICT (registration_id) DO NOTHING
                """).param("job", jobId).param("title", workshop.getTitle()).param("version", TEMPLATE_VERSION)
                .param("workshop", workshopId).param("issuer", issuer)
                .param("date", LocalDate.now(StudentPlanningService.CAMPUS)).update();
        jdbc.sql("""
                UPDATE certificate_issue_jobs SET status = 'COMPLETED', issued_count = :count, completed_at = now()
                WHERE id = :job
                """).param("count", count).param("job", jobId).update();
    }

    @Transactional
    public void failJob(long jobId) {
        jdbc.sql("""
                UPDATE certificate_issue_jobs SET status = 'FAILED', completed_at = now() WHERE id = :id AND status = 'PENDING'
                """).param("id", jobId).update();
    }

    public List<CertificateRow> certificates(long workshopId, long after) {
        return jdbc.sql("""
                SELECT c.registration_id, c.recipient_name, c.issued_on,
                       c.revoked_at IS NOT NULL OR w.status = 'CANCELLED' AS revoked
                FROM workshop_certificates c JOIN workshops w ON w.id = c.workshop_id
                WHERE c.workshop_id = :workshop AND c.registration_id > :after
                ORDER BY c.registration_id LIMIT 26
                """).param("workshop", workshopId).param("after", after).query(CertificateRow.class).list();
    }

    @Transactional
    public void revoke(long workshopId, long registrationId, long adminId, String reason) {
        if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM workshop_certificates WHERE workshop_id = :workshop AND registration_id = :id)")
                .param("workshop", workshopId).param("id", registrationId).query(Boolean.class).single()) {
            throw new ResourceNotFoundException("Certificate not found");
        }
        int changed = jdbc.sql("""
                UPDATE workshop_certificates SET revoked_at = now(), revoked_by = :admin, revocation_reason = :reason
                WHERE workshop_id = :workshop AND registration_id = :id AND revoked_at IS NULL
                """).param("workshop", workshopId).param("id", registrationId).param("admin", adminId)
                .param("reason", reason.strip()).update();
        if (changed == 1) {
            audit.record(workshopId, WorkshopAuditService.Action.CERTIFICATE_REVOKED,
                    Long.toString(registrationId), "", adminId);
        }
    }

    public Certificate certificate(long registrationId, long userId) {
        return jdbc.sql("""
                SELECT c.registration_id, c.workshop_title, c.recipient_name, c.issuer, c.template_version,
                       c.issued_on, c.verification_code
                FROM workshop_certificates c JOIN registrations r ON r.id = c.registration_id
                JOIN workshops w ON w.id = c.workshop_id
                WHERE c.registration_id = :id AND r.user_id = :user AND c.revoked_at IS NULL AND w.status <> 'CANCELLED'
                """).param("id", registrationId).param("user", userId).query(Certificate.class).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Certificate not found"));
    }

    public Verification verify(UUID code) {
        return jdbc.sql("""
                SELECT CASE WHEN c.revoked_at IS NULL AND w.status <> 'CANCELLED'
                       THEN 'VALID' ELSE 'REVOKED' END AS status, c.workshop_title, c.issuer, c.issued_on
                FROM workshop_certificates c JOIN workshops w ON w.id = c.workshop_id WHERE c.verification_code = :code
                """).param("code", code).query(Verification.class).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Certificate not found"));
    }

    private Attendance attendance(long registrationId, long userId) {
        return jdbc.sql("""
                SELECT w.id AS workshop_id, w.title AS workshop_title, w.status AS workshop_status, w.end_time,
                       r.status AS registration_status, c.registration_id IS NOT NULL AS checked_in,
                       CASE WHEN cert.registration_id IS NULL THEN 'UNISSUED'
                            WHEN cert.revoked_at IS NOT NULL OR w.status = 'CANCELLED' THEN 'REVOKED'
                            ELSE 'VALID' END AS certificate_status
                FROM registrations r JOIN workshops w ON w.id = r.workshop_id
                LEFT JOIN checkin_records c ON c.registration_id = r.id
                LEFT JOIN workshop_certificates cert ON cert.registration_id = r.id
                WHERE r.id = :id AND r.user_id = :user
                """).param("id", registrationId).param("user", userId).query(Attendance.class).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Registration not found"));
    }

    private boolean feedbackOpen(Attendance attendance, LocalDateTime now) {
        return feedbackEnabled && attendance.checkedIn() && "SUCCESS".equals(attendance.registrationStatus())
                && ended(attendance.workshopStatus(), attendance.endTime(), now)
                && now.isBefore(attendance.endTime().plus(feedbackWindow));
    }

    private boolean ended(String status, LocalDateTime end, LocalDateTime now) {
        return List.of("PUBLISHED", "COMPLETED").contains(status) && !now.isBefore(end);
    }

    private void requireIssuanceOpen(Workshop workshop) {
        var now = LocalDateTime.now();
        if (!issuanceEnabled || !ended(workshop.getStatus(), workshop.getEndTime(), now)
                || now.isBefore(workshop.getEndTime().plus(reconciliationWindow))) {
            throw new ConflictException("Certificate issuance is unavailable until the check-in reconciliation window closes");
        }
    }

    private Workshop lockWorkshop(long workshopId) {
        return workshops.findByIdForUpdate(workshopId)
                .orElseThrow(() -> new ResourceNotFoundException("Workshop not found"));
    }
}
