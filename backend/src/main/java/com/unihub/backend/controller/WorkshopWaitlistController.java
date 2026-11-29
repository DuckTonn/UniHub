package com.unihub.backend.controller;

import com.unihub.backend.dto.PageResponse;
import com.unihub.backend.dto.RegistrationResponse;
import com.unihub.backend.service.RegistrationService;
import com.unihub.backend.service.WorkshopWaitlistService;
import com.unihub.backend.service.WorkshopWaitlistService.Entry;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@PreAuthorize("hasRole('STUDENT')")
public class WorkshopWaitlistController {
    private final WorkshopWaitlistService waitlist;
    private final RegistrationService registrations;

    @GetMapping("/me/workshop-waitlist")
    public PageResponse<Entry> list(@AuthenticationPrincipal Long userId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "12") @Min(1) @Max(100) int size) {
        return waitlist.list(userId, page, size);
    }

    @GetMapping("/workshops/{id}/waitlist/me")
    public ResponseEntity<Entry> get(@PathVariable @Positive long id, @AuthenticationPrincipal Long userId) {
        return waitlist.get(id, userId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/workshops/{id}/waitlist/me")
    public Entry join(@PathVariable @Positive long id, @AuthenticationPrincipal Long userId) {
        return waitlist.join(id, userId);
    }

    @DeleteMapping("/workshops/{id}/waitlist/me")
    public ResponseEntity<Void> leave(@PathVariable @Positive long id, @AuthenticationPrincipal Long userId) {
        waitlist.leave(id, userId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/workshops/{id}/waitlist/offers/{offerId}/accept")
    public RegistrationResponse accept(@PathVariable @Positive long id, @PathVariable @Positive long offerId,
            @AuthenticationPrincipal Long userId) {
        return registrations.acceptWaitlistOffer(id, userId, offerId);
    }

    @DeleteMapping("/me/registrations/{registrationId}/free-booking")
    public ResponseEntity<Void> withdraw(@PathVariable @Positive long registrationId, @AuthenticationPrincipal Long userId) {
        registrations.withdrawFreeRegistration(registrationId, userId);
        return ResponseEntity.noContent().build();
    }
}
