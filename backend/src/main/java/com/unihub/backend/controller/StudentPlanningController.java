package com.unihub.backend.controller;

import com.unihub.backend.dto.PageResponse;
import com.unihub.backend.dto.WorkshopResponse;
import com.unihub.backend.service.StudentPlanningService;
import com.unihub.backend.service.StudentPlanningService.UpcomingRegistration;
import com.unihub.backend.service.WorkshopCalendar;
import com.unihub.backend.service.WorkshopService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1/me")
@RequiredArgsConstructor
public class StudentPlanningController {
    private final WorkshopService workshops;
    private final StudentPlanningService planning;
    private final WorkshopCalendar calendar;

    @GetMapping("/saved-workshops")
    public PageResponse<WorkshopResponse> saved(@AuthenticationPrincipal Long userId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "12") @Min(1) @Max(100) int size) {
        return workshops.getSavedWorkshops(userId, page, size);
    }

    @PutMapping("/saved-workshops/{id}")
    public ResponseEntity<Void> save(@AuthenticationPrincipal Long userId, @PathVariable @Positive long id) {
        workshops.saveWorkshop(userId, id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/saved-workshops/{id}")
    public ResponseEntity<Void> remove(@AuthenticationPrincipal Long userId, @PathVariable @Positive long id) {
        workshops.removeSavedWorkshop(userId, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/registrations/upcoming")
    public PageResponse<UpcomingRegistration> upcoming(@AuthenticationPrincipal Long userId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "12") @Min(1) @Max(100) int size) {
        return planning.upcoming(userId, page, size);
    }

    @GetMapping("/registrations/{id}/calendar.ics")
    public ResponseEntity<byte[]> downloadCalendar(@AuthenticationPrincipal Long userId, @PathVariable @Positive long id) {
        var content = calendar.render(planning.calendarEntry(userId, id)).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("text/calendar; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("unihub-workshop-" + id + ".ics").build().toString())
                .body(content);
    }
}
