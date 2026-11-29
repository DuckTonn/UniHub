package com.unihub.backend.scheduler;

import com.unihub.backend.service.WorkshopWaitlistService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "app.scheduled-maintenance.enabled", havingValue = "true", matchIfMissing = true)
public class WorkshopWaitlistScheduler {
    private final WorkshopWaitlistService waitlist;

    @Scheduled(fixedDelayString = "${app.waitlist.poll-delay:5000}")
    public void advanceWaitlists() {
        for (long workshopId : waitlist.dueWorkshops()) {
            try {
                waitlist.advance(workshopId);
            } catch (RuntimeException failure) {
                log.error("Could not advance waitlist for workshop {}", workshopId, failure);
            }
        }
    }
}
