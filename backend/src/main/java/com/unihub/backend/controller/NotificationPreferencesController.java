package com.unihub.backend.controller;

import com.unihub.backend.service.notification.NotificationPreferences;
import com.unihub.backend.service.notification.NotificationPreferences.Reminder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/me/notification-preferences")
@RequiredArgsConstructor
public class NotificationPreferencesController {
    private final NotificationPreferences preferences;

    @GetMapping
    public Reminder get(@AuthenticationPrincipal Long userId) {
        return preferences.forUsers(List.of(userId)).getOrDefault(userId, NotificationPreferences.DEFAULT_REMINDER);
    }

    @PutMapping
    public Reminder update(@AuthenticationPrincipal Long userId, @Valid @RequestBody Update input) {
        return preferences.update(userId, new Reminder(input.email(), input.telegram()));
    }

    public record Update(@NotNull Boolean email, @NotNull Boolean telegram) {}
}
