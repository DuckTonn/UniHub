package com.unihub.backend.controller;

import com.unihub.backend.service.PasswordResetService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth/password-reset")
@RequiredArgsConstructor
public class PasswordResetController {
    private final PasswordResetService recovery;

    @PostMapping("/request")
    public ResponseEntity<Void> request(@Valid @RequestBody ResetRequest input) {
        try {
            recovery.request(input.email());
            return ResponseEntity.accepted().build();
        } catch (DataAccessException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset is unavailable");
        }
    }

    @PostMapping("/confirm")
    public ResponseEntity<Void> confirm(@Valid @RequestBody ResetConfirmation input) {
        try {
            recovery.confirm(input.token(), input.password());
            return ResponseEntity.noContent().build();
        } catch (DataAccessException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset is unavailable");
        }
    }

    public record ResetRequest(@NotBlank @Email @Size(max = 100) String email) {}
    public record ResetConfirmation(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
                                    @NotBlank @Size(min = 12, max = 72) String password) {}
}
