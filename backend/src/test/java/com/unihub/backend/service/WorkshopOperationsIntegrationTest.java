package com.unihub.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.unihub.backend.dto.RoomRequest;
import com.unihub.backend.dto.WorkshopRequest;
import com.unihub.backend.security.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.scheduled-maintenance.enabled=false")
class WorkshopOperationsIntegrationTest {
    private static final String REQUEST_ID = "abc123abc123abc123abc123abc123ab";
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private JwtUtil jwt;
    @Autowired private RoomService rooms;
    @Autowired private WorkshopService workshops;
    @Autowired private WorkshopAuditService audit;
    @Autowired private TransactionTemplate transaction;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void summarizesExpiredOffersBeforeMaintenanceAndRestrictsAccessToAdmins() throws Exception {
        long workshop = workshops.createWorkshop(request()).getId();
        long otherWorkshop = workshops.createWorkshop(request()).getId();
        long admin = user("ADMIN", "QA Admin", null);
        long staff = user("STAFF", "QA Staff", null);
        long student = user("STUDENT", "QA Student", null);
        long acceptedStudent = user("STUDENT", "QA Accepted", null);
        register(workshop, acceptedStudent, false, "SUCCESS");
        jdbc.update("""
                INSERT INTO workshop_waitlist_entries (workshop_id, user_id, status, offer_expires_at, registration_id)
                VALUES (?, ?, 'WAITING', NULL, NULL),
                       (?, ?, 'OFFERED', statement_timestamp() + interval '10 minutes', NULL),
                       (?, ?, 'OFFERED', statement_timestamp(), NULL),
                       (?, ?, 'EXPIRED', statement_timestamp() - interval '1 minute', NULL),
                       (?, ?, 'ACCEPTED', statement_timestamp(),
                           (SELECT id FROM registrations WHERE workshop_id = ? AND user_id = ?)),
                       (?, ?, 'WAITING', NULL, NULL),
                       (?, ?, 'LEFT', NULL, NULL)
                """, workshop, student, workshop, user("STUDENT", "QA Active", null),
                workshop, user("STUDENT", "QA Just Expired", null), workshop, user("STUDENT", "QA Expired", null),
                workshop, acceptedStudent, workshop, acceptedStudent, otherWorkshop, student, workshop, student);

        String endpoint = "/api/v1/admin/workshops/" + workshop + "/waitlist-summary";
        assertThat(call("GET", endpoint, staff, "STAFF", null).statusCode()).isEqualTo(403);
        assertThat(call("GET", endpoint, student, "STUDENT", null).statusCode()).isEqualTo(403);
        var response = call("GET", endpoint, admin, "ADMIN", null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(json.readTree(response.body())).isEqualTo(json.readTree("""
                {"waiting":1,"activeOffers":1,"acceptedOffers":1,"expiredOffers":2}
                """));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM workshop_waitlist_entries WHERE workshop_id = ? AND status = 'OFFERED'
                """, Long.class, workshop)).isEqualTo(2);

        long emptyWorkshop = workshops.createWorkshop(request()).getId();
        var empty = call("GET", "/api/v1/admin/workshops/" + emptyWorkshop + "/waitlist-summary", admin, "ADMIN", null);
        assertThat(empty.statusCode()).isEqualTo(200);
        assertThat(json.readTree(empty.body())).isEqualTo(json.readTree("""
                {"waiting":0,"activeOffers":0,"acceptedOffers":0,"expiredOffers":0}
                """));
        assertThat(call("GET", "/api/v1/admin/workshops/9223372036854775807/waitlist-summary", admin, "ADMIN", null)
                .statusCode()).isEqualTo(404);
    }

    @Test
    void exportsAllFilteredRowsWithAdminAuthorizationAndRecordsNoStudentDetailsInAudit() throws Exception {
        var request = request();
        long workshop = workshops.createWorkshop(request).getId();
        long admin = user("ADMIN", "QA Admin", null);
        long staff = user("STAFF", "QA Staff", null);
        String marker = "Đào tạo";
        for (int index = 0; index < 5; index++) {
            register(workshop, user("STUDENT", marker + " " + index, null), true, "SUCCESS");
        }
        register(workshop, user("STUDENT", "  ＝1+2, \"Đào tạo\"\nNguyễn", "@csv-risk"), true, "SUCCESS");
        register(workshop, user("STUDENT", marker + " absent", null), false, "SUCCESS");
        register(workshop, user("STUDENT", marker + " cancelled", null), true, "CANCELLED");
        register(workshop, user("STUDENT", "Other student", null), true, "SUCCESS");
        String base = "/api/v1/admin/workshops/" + workshop;
        String filter = "?q=%C4%90%C3%A0o%20t%E1%BA%A1o&checkedIn=true";
        var preview = call("GET", base + "/attendances" + filter + "&size=2", admin, "ADMIN", null);
        var page = json.readTree(preview.body());
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(page.path("content").size()).isEqualTo(2);
        assertThat(page.path("totalElements").asInt()).isEqualTo(6);
        assertThat(call("GET", base + "/attendances/export.csv" + filter, staff, "STAFF", null).statusCode()).isEqualTo(403);
        var download = call("GET", base + "/attendances/export.csv" + filter, admin, "ADMIN", null);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.headers().firstValue("Content-Type").orElse("")).startsWith("text/csv");
        assertThat(download.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(download.headers().firstValue("Content-Disposition").orElse("")).contains("unihub-attendance-" + workshop + ".csv");
        assertThat(download.body()).startsWith("\uFEFFStudent code,Full name,Check-in status,Checked-in at\r\n")
                .contains("\"[text] @csv-risk\",\"[text]   ＝1+2, \"\"Đào tạo\"\"\nNguyễn\"")
                .doesNotContain("absent", "cancelled", "Other student", "@example.test", "QR-");
        assertThat(download.body().split(",CHECKED_IN,", -1)).hasSize(7);

        var logged = call("GET", base + "/audit-log", admin, "ADMIN", null);
        assertThat(logged.statusCode()).isEqualTo(200);
        assertThat(logged.body()).doesNotContain(marker, "csv-risk", "@example.test", "QR-");
        var events = json.readTree(logged.body()).path("content");
        assertThat(events.size()).isEqualTo(1);
        assertThat(events.get(0).path("action").asText()).isEqualTo("ATTENDANCE_EXPORTED");
        assertThat(events.get(0).path("actorId").asLong()).isEqualTo(admin);
        assertThat(events.get(0).path("actorName").asText()).isEqualTo("QA Admin");
        assertThat(events.get(0).path("requestId").asText()).isEqualTo(REQUEST_ID);
        assertThat(events.get(0).path("detail").asText()).contains("rows=6");
        assertThat(call("GET", base + "/audit-log", staff, "STAFF", null).statusCode()).isEqualTo(403);
    }

    @Test
    void logsScheduleAndLifecycleOnlyWhenTheirTransactionsCommit() throws Exception {
        var request = request();
        long workshop = workshops.createWorkshop(request).getId();
        long admin = user("ADMIN", "QA Audit", null);
        String base = "/api/v1/admin/workshops/" + workshop;
        transaction.executeWithoutResult(status -> {
            workshops.publishWorkshop(workshop);
            status.setRollbackOnly();
        });
        assertThat(audit.list(workshop, Long.MAX_VALUE).content()).isEmpty();

        assertThat(call("PUT", base + "/publish", admin, "ADMIN", null).statusCode()).isEqualTo(200);
        var move = """
                {"title":"Workshop operations fixture","roomId":%s,"totalSlots":10,"price":0,
                "startTime":"%s","endTime":"%s","registrationStartTime":"%s","registrationEndTime":"%s"}
                """.formatted(request.roomId(), request.startTime().plusHours(1), request.endTime().plusHours(1),
                request.registrationStartTime(), request.registrationEndTime());
        assertThat(call("PUT", base, admin, "ADMIN", move).statusCode()).isEqualTo(200);
        assertThat(call("PUT", base, admin, "ADMIN", move).statusCode()).isEqualTo(200);
        assertThat(call("PUT", base + "/cancel", admin, "ADMIN", null).statusCode()).isEqualTo(200);
        var log = audit.list(workshop, Long.MAX_VALUE).content();
        assertThat(log).extracting(WorkshopAuditService.Entry::action)
                .containsExactly("WORKSHOP_CANCELLED", "SCHEDULE_UPDATED", "WORKSHOP_PUBLISHED");
        assertThat(log).allSatisfy(event -> {
            assertThat(event.actorId()).isEqualTo(admin);
            assertThat(event.requestId()).isEqualTo(REQUEST_ID);
        });
        assertThat(audit.list(workshop, log.get(0).id()).content()).hasSize(2);
    }

    private WorkshopRequest request() {
        long room = rooms.createRoom(new RoomRequest("Operations " + UUID.randomUUID(), 10)).getId();
        var start = LocalDateTime.now().plusDays(3).toLocalDate().atTime(9, 0);
        return new WorkshopRequest("Workshop operations fixture", null, room, null, 10, 0L, start,
                start.plusHours(1), start.minusDays(4), start.minusDays(2));
    }

    private long user(String role, String name, String studentCode) {
        return jdbc.queryForObject("""
                INSERT INTO users(email, full_name, role, student_code, status) VALUES (?, ?, ?, ?, 'ACTIVE') RETURNING id
                """, Long.class, UUID.randomUUID() + "@example.test", name, role, studentCode);
    }

    private void register(long workshop, long student, boolean checkedIn, String status) {
        long registration = jdbc.queryForObject("""
                INSERT INTO registrations(workshop_id, user_id, qr_code, status) VALUES (?, ?, ?, ?) RETURNING id
                """, Long.class, workshop, student, "QR-" + UUID.randomUUID(), status);
        if (checkedIn) jdbc.update("""
                INSERT INTO checkin_records(registration_id, scanned_at) SELECT ?, start_time FROM workshops WHERE id = ?
                """, registration, workshop);
    }

    private HttpResponse<String> call(String method, String path, long user, String role, String payload) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-Request-ID", REQUEST_ID).header("Authorization", "Bearer " + jwt.generateAccessToken(user, role));
        if (payload != null) request.header("Content-Type", "application/json");
        return http.send(request.method(method, payload == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
