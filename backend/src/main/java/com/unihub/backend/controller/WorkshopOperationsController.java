package com.unihub.backend.controller;

import com.unihub.backend.service.WorkshopAttendanceExport;
import com.unihub.backend.service.WorkshopAuditService;
import com.unihub.backend.service.WorkshopWaitlistService;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/workshops/{id}")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class WorkshopOperationsController {
    private final WorkshopAttendanceExport export;
    private final WorkshopAuditService audit;
    private final WorkshopWaitlistService waitlist;

    @GetMapping("/waitlist-summary")
    public ResponseEntity<WorkshopWaitlistService.AdminSummary> waitlistSummary(@PathVariable @Positive long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(waitlist.adminSummary(id));
    }

    @GetMapping("/audit-log")
    public ResponseEntity<WorkshopAuditService.AuditPage> auditLog(@PathVariable @Positive long id,
            @RequestParam(defaultValue = "9223372036854775807") @Positive long before) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(audit.list(id, before));
    }

    @GetMapping("/attendances/export.csv")
    public ResponseEntity<byte[]> export(@PathVariable @Positive long id, @RequestParam(required = false) Boolean checkedIn,
                                         @RequestParam(defaultValue = "") @Size(max = 120) String q) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("unihub-attendance-" + id + ".csv").build().toString())
                .body(export.csv(id, checkedIn, q.strip()));
    }
}
