package com.unihub.backend.controller;

import com.unihub.backend.dto.CheckinSyncRequest;
import com.unihub.backend.dto.PageResponse;
import com.unihub.backend.dto.WorkshopFilters;
import com.unihub.backend.dto.WorkshopResponse;
import com.unihub.backend.service.CheckinHandoffService;
import com.unihub.backend.service.WorkshopService;
import com.unihub.backend.service.WorkshopStaffService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class WorkshopStaffController {
    private final WorkshopService workshops;
    private final WorkshopStaffService staff;
    private final CheckinHandoffService handoffs;

    @GetMapping("/staff/workshops")
    public PageResponse<WorkshopResponse> workshops(@AuthenticationPrincipal Long staffId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "12") @Min(1) @Max(100) int size, @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return workshops.getStaffWorkshops(staffId, page, size, new WorkshopFilters(q, from, to, null, false));
    }

    @GetMapping("/admin/workshops/{id}/staff")
    public ResponseEntity<WorkshopStaffService.Staffing> staffing(@PathVariable @Positive long id,
            @RequestParam(defaultValue = "0") @PositiveOrZero long after) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(staff.staffing(id, after));
    }

    @GetMapping("/admin/workshops/{id}/staff/candidates")
    public List<WorkshopStaffService.StaffOption> search(@RequestParam @Size(min = 2, max = 100) String q) {
        return q.strip().length() < 2 ? List.of() : staff.search(q.strip());
    }

    @PutMapping("/admin/workshops/{id}/staff/{staffId}")
    public ResponseEntity<Void> assign(@PathVariable @Positive long id, @PathVariable @Positive long staffId) {
        staff.assign(id, staffId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/admin/workshops/{id}/staff/{staffId}")
    public ResponseEntity<Void> revoke(@PathVariable @Positive long id, @PathVariable @Positive long staffId) {
        staff.revoke(id, staffId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/admin/workshops/{id}/staff-policy")
    public ResponseEntity<Void> policy(@PathVariable @Positive long id, @Valid @RequestBody Policy policy) {
        staff.setRequired(id, policy.required());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/staff/checkin-handoffs")
    public ResponseEntity<CheckinHandoffService.Receipt> handoff(@AuthenticationPrincipal Long staffId,
                                                                  @Valid @RequestBody CheckinSyncRequest request) {
        var receipt = handoffs.submit(request, staffId);
        return ("PENDING".equals(receipt.status()) ? ResponseEntity.accepted() : ResponseEntity.ok())
                .cacheControl(CacheControl.noStore()).body(receipt);
    }

    @GetMapping("/admin/workshops/{id}/checkin-handoffs")
    public ResponseEntity<CheckinHandoffService.HandoffPage> handoffs(@PathVariable @Positive long id,
            @RequestParam(defaultValue = "9223372036854775807") @Positive long before) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(handoffs.list(id, before));
    }

    @PutMapping("/admin/workshops/{id}/checkin-handoffs/{handoffId}/decision")
    public ResponseEntity<Void> decide(@PathVariable @Positive long id, @PathVariable @Positive long handoffId,
            @AuthenticationPrincipal Long admin, @Valid @RequestBody Review review) {
        handoffs.decide(id, handoffId, admin, review.decision(), review.reason());
        return ResponseEntity.noContent().build();
    }

    public record Policy(@NotNull Boolean required) {}
    public record Review(@NotNull CheckinHandoffService.Decision decision, @NotBlank @Size(max = 300) String reason) {}
}
