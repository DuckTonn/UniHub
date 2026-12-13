package com.unihub.backend.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.unihub.backend.dto.PageResponse;
import com.unihub.backend.entity.Workshop;
import com.unihub.backend.exception.ConflictException;
import com.unihub.backend.exception.ResourceNotFoundException;
import com.unihub.backend.repository.RegistrationRepository;
import com.unihub.backend.repository.WorkshopRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class WorkshopWaitlistService {
    private static final List<String> OCCUPIED = List.of("PENDING", "SUCCESS");
    private static final String ACTIVE = "status IN ('WAITING', 'OFFERED')";
    private static final String STUDENT_ENTRIES = """
            FROM workshop_waitlist_entries e JOIN workshops w ON w.id = e.workshop_id
            WHERE e.user_id = :user AND NOT EXISTS (
                SELECT 1 FROM workshop_waitlist_entries newer
                WHERE newer.user_id = e.user_id AND newer.workshop_id = e.workshop_id AND newer.id > e.id
            )
            """;
    private static final String SUMMARY = """
            SELECT e.id, e.workshop_id, w.title,
                   CASE WHEN e.status = 'ACCEPTED' AND EXISTS (
                            SELECT 1 FROM registrations r WHERE r.id = e.registration_id AND r.status <> 'SUCCESS'
                        ) THEN 'CANCELLED'
                        WHEN e.status = 'OFFERED' AND e.offer_expires_at <= clock_timestamp()
                        THEN 'EXPIRED' ELSE e.status END AS status,
                   e.offer_expires_at
            """;

    private final JdbcClient jdbc;
    private final WorkshopRepository workshops;
    private final RegistrationRepository registrations;

    @Value("${app.waitlist.join-enabled:true}")
    private boolean joinEnabled;
    @Value("${app.waitlist.offer-duration:15m}")
    private Duration offerDuration;

    public record Entry(long id, long workshopId, String title, String status,
                        @JsonFormat(shape = JsonFormat.Shape.STRING) OffsetDateTime offerExpiresAt) {}
    public record AdminSummary(long waiting, long activeOffers, long acceptedOffers, long expiredOffers) {}
    record Offer(String status, Long registrationId) {}

    @Transactional(readOnly = true)
    public AdminSummary adminSummary(long workshopId) {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE e.status = 'WAITING') AS waiting,
                       count(*) FILTER (WHERE e.status = 'OFFERED' AND e.offer_expires_at > statement_timestamp()) AS active_offers,
                       count(*) FILTER (WHERE e.status = 'ACCEPTED') AS accepted_offers,
                       count(*) FILTER (WHERE e.status = 'EXPIRED' OR
                           (e.status = 'OFFERED' AND e.offer_expires_at <= statement_timestamp())) AS expired_offers
                FROM workshops w LEFT JOIN workshop_waitlist_entries e ON e.workshop_id = w.id
                WHERE w.id = :workshop GROUP BY w.id
                """).param("workshop", workshopId).query(AdminSummary.class).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Workshop not found"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Entry> list(long userId, int page, int size) {
        long total = jdbc.sql("SELECT count(*) " + STUDENT_ENTRIES)
                .param("user", userId).query(Long.class).single();
        var entries = jdbc.sql(SUMMARY + STUDENT_ENTRIES + """
                ORDER BY CASE e.status WHEN 'OFFERED' THEN 0 WHEN 'WAITING' THEN 1 ELSE 2 END, e.id DESC
                LIMIT :size OFFSET :offset
                """).param("user", userId).param("size", size).param("offset", (long) page * size)
                .query(Entry.class).list();
        int pages = (int) Math.ceilDiv(total, size);
        return PageResponse.<Entry>builder().content(entries).page(page).size(size)
                .totalElements(total).totalPages(pages).last(page >= pages - 1).build();
    }

    @Transactional(readOnly = true)
    public Optional<Entry> get(long workshopId, long userId) {
        return jdbc.sql(SUMMARY + """
                FROM workshop_waitlist_entries e JOIN workshops w ON w.id = e.workshop_id
                WHERE e.workshop_id = :workshop AND e.user_id = :user ORDER BY e.id DESC LIMIT 1
                """).param("workshop", workshopId).param("user", userId).query(Entry.class).optional();
    }

    @Transactional
    public Entry join(long workshopId, long userId) {
        Workshop workshop = lock(workshopId);
        LocalDateTime now = LocalDateTime.now();
        requireOpen(workshop, now);
        if (registrations.existsByUserIdAndWorkshopIdAndStatusIn(userId, workshopId, OCCUPIED)) {
            throw new ConflictException("You already have a registration");
        }
        var existing = get(workshopId, userId).filter(e -> List.of("WAITING", "OFFERED").contains(e.status()));
        if (existing.isPresent()) {
            return existing.get();
        }
        if (!joinEnabled) {
            throw new ConflictException("The waitlist is closed to new entries");
        }
        if (availableSeats(workshop) > 0 && !hasWaiting(workshopId)) {
            throw new ConflictException("Seats are available. Register directly.");
        }
        expireOffers(workshopId);
        jdbc.sql("INSERT INTO workshop_waitlist_entries (workshop_id, user_id, status) VALUES (:workshop, :user, 'WAITING')")
                .param("workshop", workshopId).param("user", userId).update();
        advanceLocked(workshop, now);
        return get(workshopId, userId).orElseThrow();
    }

    @Transactional
    public void leave(long workshopId, long userId) {
        Workshop workshop = lock(workshopId);
        expireOffers(workshopId);
        jdbc.sql("UPDATE workshop_waitlist_entries SET status = 'LEFT' WHERE workshop_id = :workshop AND user_id = :user AND " + ACTIVE)
                .param("workshop", workshopId).param("user", userId).update();
        advanceLocked(workshop, LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    public List<Long> dueWorkshops() {
        LocalDateTime now = LocalDateTime.now();
        return jdbc.sql("""
                SELECT DISTINCT w.id
                FROM workshop_waitlist_entries e JOIN workshops w ON w.id = e.workshop_id
                WHERE e.status IN ('WAITING', 'OFFERED') AND (
                    w.status <> 'PUBLISHED' OR w.price <> 0 OR w.registration_end_time <= :now
                    OR (e.status = 'OFFERED' AND e.offer_expires_at <= clock_timestamp())
                    OR (e.status = 'WAITING' AND w.remaining_slots > 0 AND w.registration_start_time <= :now)
                ) ORDER BY w.id
                """).param("now", now).query(Long.class).list();
    }

    @Transactional
    public void advance(long workshopId) {
        workshops.findByIdForUpdate(workshopId).ifPresent(w -> advanceLocked(w, LocalDateTime.now()));
    }

    void requireOpen(Workshop workshop, LocalDateTime now) {
        if (!"PUBLISHED".equals(workshop.getStatus()) || !Long.valueOf(0).equals(workshop.getPrice())
                || now.isBefore(workshop.getRegistrationStartTime()) || !now.isBefore(workshop.getRegistrationEndTime())) {
            throw new ConflictException("The waitlist is available only for open, free workshops");
        }
    }

    boolean hasWaiting(long workshopId) {
        return exists(workshopId, "status = 'WAITING'");
    }

    boolean hasOffer(long workshopId, long userId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM workshop_waitlist_entries
                    WHERE workshop_id = :workshop AND user_id = :user
                      AND status = 'OFFERED' AND offer_expires_at > clock_timestamp())
                """).param("workshop", workshopId).param("user", userId).query(Boolean.class).single();
    }

    boolean hasActive(long workshopId) {
        return exists(workshopId, ACTIVE);
    }

    private boolean exists(long workshopId, String filter) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM workshop_waitlist_entries WHERE workshop_id = :workshop AND " + filter + ")")
                .param("workshop", workshopId).query(Boolean.class).single();
    }

    long heldSeats(long workshopId) {
        return jdbc.sql("""
                SELECT count(*) FROM workshop_waitlist_entries
                WHERE workshop_id = :workshop AND status = 'OFFERED' AND offer_expires_at > clock_timestamp()
                """).param("workshop", workshopId).query(Long.class).single();
    }

    void close(long workshopId) {
        jdbc.sql("UPDATE workshop_waitlist_entries SET status = 'CANCELLED' WHERE workshop_id = :workshop AND " + ACTIVE)
                .param("workshop", workshopId).update();
    }

    Offer offer(long workshopId, long userId, long offerId) {
        return jdbc.sql("""
                SELECT status, registration_id FROM workshop_waitlist_entries
                WHERE id = :id AND workshop_id = :workshop AND user_id = :user
                """).param("id", offerId).param("workshop", workshopId).param("user", userId)
                .query(Offer.class).optional().orElseThrow(() -> new ResourceNotFoundException("Waitlist offer not found"));
    }

    boolean accept(Workshop workshop, long offerId, long registrationId) {
        return jdbc.sql("""
                UPDATE workshop_waitlist_entries SET status = 'ACCEPTED', registration_id = :registration
                WHERE id = :id AND status = 'OFFERED'
                  AND least(offer_expires_at, :close) > clock_timestamp()
                """).param("id", offerId).param("registration", registrationId)
                .param("close", registrationDeadline(workshop)).update() == 1;
    }

    private Workshop lock(long workshopId) {
        return workshops.findByIdForUpdate(workshopId)
                .orElseThrow(() -> new ResourceNotFoundException("Workshop not found"));
    }

    private int availableSeats(Workshop workshop) {
        long occupied = registrations.countByWorkshopIdAndStatusIn(workshop.getId(), OCCUPIED);
        return (int) Math.max(0, workshop.getTotalSlots() - occupied - heldSeats(workshop.getId()));
    }

    private void expireOffers(long workshopId) {
        jdbc.sql("""
                UPDATE workshop_waitlist_entries SET status = 'EXPIRED'
                WHERE workshop_id = :workshop AND status = 'OFFERED' AND offer_expires_at <= clock_timestamp()
                """).param("workshop", workshopId).update();
    }

    void rescheduleLocked(Workshop workshop) {
        jdbc.sql("""
                UPDATE workshop_waitlist_entries SET offer_expires_at = least(offer_expires_at, :close)
                WHERE workshop_id = :workshop AND status = 'OFFERED'
                """).param("workshop", workshop.getId()).param("close", registrationDeadline(workshop)).update();
        advanceLocked(workshop, LocalDateTime.now());
    }

    private OffsetDateTime registrationDeadline(Workshop workshop) {
        return workshop.getRegistrationEndTime().atZone(ZoneId.systemDefault()).toOffsetDateTime();
    }

    // Every caller holds the same workshop row lock as direct registration.
    void advanceLocked(Workshop workshop, LocalDateTime now) {
        long id = workshop.getId();
        expireOffers(id);
        if (!"PUBLISHED".equals(workshop.getStatus()) || !Long.valueOf(0).equals(workshop.getPrice())
                || !now.isBefore(workshop.getRegistrationEndTime())) {
            close(id);
            workshop.setRemainingSlots(availableSeats(workshop));
            return;
        }
        if (now.isBefore(workshop.getRegistrationStartTime())) {
            workshop.setRemainingSlots(availableSeats(workshop));
            return;
        }

        int available = availableSeats(workshop);
        if (available > 0) {
            var close = registrationDeadline(workshop);
            int offered = jdbc.sql("""
                    WITH offered AS (
                        UPDATE workshop_waitlist_entries SET status = 'OFFERED',
                            offer_expires_at = least(clock_timestamp() + make_interval(secs => :seconds), :close)
                        WHERE id IN (
                            SELECT e.id FROM workshop_waitlist_entries e WHERE e.workshop_id = :workshop
                            AND e.status = 'WAITING' AND NOT EXISTS (
                                SELECT 1 FROM registrations r WHERE r.workshop_id = e.workshop_id
                                AND r.user_id = e.user_id AND r.status IN ('PENDING', 'SUCCESS')
                            ) ORDER BY e.joined_at, e.id LIMIT :seats
                        ) AND clock_timestamp() < :close
                        RETURNING user_id
                    )
                    INSERT INTO notifications (user_id, title, content_html, channel, status, retry_count, created_at)
                    SELECT user_id, 'A workshop seat is available',
                           '<p>Visit <a href="/registration-history/waitlist">your waitlist</a> to accept your reserved seat before it expires.</p>',
                           'IN_APP', 'SUCCESS', 0, :now FROM offered
                    """).param("workshop", id).param("seconds", offerDuration.toSeconds())
                    .param("close", close).param("seats", available).param("now", now).update();
            available -= offered;
        }
        workshop.setRemainingSlots(available);
    }
}
