package com.unihub.backend.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.unihub.backend.dto.PageResponse;
import com.unihub.backend.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

@Service
@RequiredArgsConstructor
public class StudentPlanningService {
    static final ZoneId CAMPUS = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String REGISTRATIONS = """
            FROM registrations r JOIN workshops w ON w.id = r.workshop_id JOIN rooms room ON room.id = w.room_id
            """;
    private static final String UPCOMING = """
            WHERE r.user_id = :user AND w.end_time > :now AND
              ((r.status = 'SUCCESS' AND w.status = 'PUBLISHED')
              OR (r.status = 'CANCELLED' AND w.status = 'CANCELLED' AND r.qr_code LIKE 'QR-%'))
            """;
    private static final String COLUMNS = """
            SELECT r.id, w.id AS workshop_id, w.title, w.start_time, w.end_time,
                   room.name, room.layout_map_url, r.status AS status,
                   CASE WHEN r.status = 'SUCCESS' AND w.price = 0 AND w.status = 'PUBLISHED'
                     AND NOT EXISTS (SELECT 1 FROM checkin_records c WHERE c.registration_id = r.id)
                     THEN least(w.registration_end_time, w.start_time) END AS free_booking_cancellable_until,
                   CASE WHEN r.status = 'SUCCESS' THEN r.qr_code END AS qr_code
            """;

    private final JdbcClient jdbc;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<UpcomingRegistration> upcoming(long user, int page, int size) {
        var now = LocalDateTime.now(CAMPUS);
        var content = jdbc.sql(COLUMNS + REGISTRATIONS + UPCOMING + " ORDER BY w.start_time, r.id LIMIT :size OFFSET :offset")
                .param("user", user).param("now", now).param("size", size).param("offset", (long) page * size)
                .query(this::map).list();
        long total = jdbc.sql("SELECT count(*) " + REGISTRATIONS + UPCOMING)
                .param("user", user).param("now", now).query(Long.class).single();
        int pages = (int) Math.ceilDiv(total, size);
        return PageResponse.<UpcomingRegistration>builder().content(content).page(page).size(size)
                .totalElements(total).totalPages(pages).last(page >= pages - 1).build();
    }

    public UpcomingRegistration calendarEntry(long user, long registrationId) {
        return jdbc.sql(COLUMNS + REGISTRATIONS + """
                WHERE r.user_id = ? AND r.id = ? AND r.status = 'SUCCESS' AND w.status IN ('PUBLISHED','COMPLETED')
                """).params(user, registrationId).query(this::map).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Calendar entry not found"));
    }

    private UpcomingRegistration map(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        var cancellableUntil = row.getObject("free_booking_cancellable_until", LocalDateTime.class);
        return new UpcomingRegistration(row.getLong("id"), row.getLong("workshop_id"), row.getString("title"),
                campusTime(row.getObject("start_time", LocalDateTime.class)),
                campusTime(row.getObject("end_time", LocalDateTime.class)), row.getString("name"),
                row.getString("layout_map_url"), row.getString("status"), row.getString("qr_code"),
                cancellableUntil == null ? null : campusTime(cancellableUntil));
    }

    private static OffsetDateTime campusTime(LocalDateTime value) {
        return value.atZone(CAMPUS).toOffsetDateTime();
    }

    public record UpcomingRegistration(long registrationId, long workshopId, String title,
                                       @JsonFormat(shape = JsonFormat.Shape.STRING) OffsetDateTime startTime,
                                       @JsonFormat(shape = JsonFormat.Shape.STRING) OffsetDateTime endTime, String roomName, String layoutMapUrl,
                                       String status, String qrCode,
                                       @JsonFormat(shape = JsonFormat.Shape.STRING) OffsetDateTime freeBookingCancellableUntil) {}
}
