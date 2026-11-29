package com.unihub.backend.controller;

import com.unihub.backend.service.WorkshopCertificatePdf;
import com.unihub.backend.service.WorkshopFollowupService;
import com.unihub.backend.service.WorkshopFollowupService.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class WorkshopFollowupController {
    private final WorkshopFollowupService followup;
    private final WorkshopCertificatePdf pdf;

    @GetMapping("/me/registrations/{id}/followup")
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<StudentFollowup> student(@PathVariable @Positive long id, @AuthenticationPrincipal Long user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(followup.student(id, user));
    }

    @PutMapping("/me/registrations/{id}/feedback")
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<Void> feedback(@PathVariable @Positive long id, @AuthenticationPrincipal Long user,
                                         @Valid @RequestBody Feedback feedback) {
        followup.submitFeedback(id, user, feedback);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/registrations/{id}/certificate")
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<byte[]> certificate(@PathVariable @Positive long id, @AuthenticationPrincipal Long user) throws IOException {
        byte[] data = pdf.render(followup.certificate(id, user));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("unihub-certificate-" + id + ".pdf").build().toString())
                .body(data);
    }

    @GetMapping("/certificates/verify/{code}")
    public ResponseEntity<Verification> verify(@PathVariable UUID code) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(followup.verify(code));
    }

    @GetMapping("/admin/workshops/{id}/feedback-summary")
    @PreAuthorize("hasRole('ADMIN')")
    public FeedbackSummary summary(@PathVariable @Positive long id) {
        return followup.feedbackSummary(id);
    }

    @PostMapping("/admin/workshops/{id}/certificates/issue")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Job> issue(@PathVariable @Positive long id, @AuthenticationPrincipal Long admin) {
        return ResponseEntity.accepted().body(followup.queueIssuance(id, admin));
    }

    @GetMapping("/admin/workshops/{id}/certificates")
    @PreAuthorize("hasRole('ADMIN')")
    public CertificatePage list(@PathVariable @Positive long id,
                                @RequestParam(defaultValue = "0") @PositiveOrZero long after) {
        var rows = followup.certificates(id, after);
        boolean hasNext = rows.size() > 25;
        return new CertificatePage(followup.latestJob(id).orElse(null),
                hasNext ? rows.subList(0, 25) : rows, hasNext ? rows.get(24).registrationId() : null);
    }

    @PostMapping("/admin/workshops/{id}/certificates/{registration}/revoke")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> revoke(@PathVariable @Positive long id, @PathVariable @Positive long registration,
                                       @AuthenticationPrincipal Long admin, @Valid @RequestBody Revocation input) {
        followup.revoke(id, registration, admin, input.reason());
        return ResponseEntity.noContent().build();
    }

    public record CertificatePage(Job job, List<CertificateRow> content, Long next) {}
    public record Revocation(@NotBlank @Size(max = 300) String reason) {}
}
