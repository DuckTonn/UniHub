package com.unihub.backend.scheduler;

import com.unihub.backend.service.WorkshopFollowupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.scheduled-maintenance.enabled", matchIfMissing = true)
public class CertificateIssueScheduler {
    private final WorkshopFollowupService followup;

    @Scheduled(fixedDelay = 5000)
    public void issuePendingCertificates() {
        for (long id : followup.pendingJobs()) {
            try {
                followup.issue(id);
            } catch (RuntimeException failure) {
                log.error("Certificate issuance job {} failed", id, failure);
                followup.failJob(id);
            }
        }
    }
}
