package com.unihub.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.unihub.backend.dto.CheckinSyncRequest;
import com.unihub.backend.dto.RoomRequest;
import com.unihub.backend.dto.WorkshopRequest;
import com.unihub.backend.security.JwtUtil;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.scheduled-maintenance.enabled=false", "app.followup.issuer=Đại học UniHub"
})
class WorkshopFollowupIntegrationTest {
    private static final String TITLE = "Kỹ năng nghiên cứu";
    private static final String STUDENT_NAME = "Nguyễn Thị Ánh";
    private static final String RESPONSE = """
            {"satisfaction":5,"contentRating":4,"comment":"Một góp ý"}
            """;

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private JwtUtil jwt;
    @Autowired private RoomService rooms;
    @Autowired private WorkshopService workshops;
    @Autowired private CheckinService checkins;
    @Autowired private WorkshopFollowupService followup;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void feedbackRequiresOwnershipAndCheckinAndSummarySuppressesSmallCohorts() throws Exception {
        long workshop = workshop(-2, "PUBLISHED");
        long owner = user("STUDENT", STUDENT_NAME);
        long stranger = user("STUDENT", "Another student");
        long admin = user("ADMIN", "Certificate administrator");
        long registration = register(workshop, owner, true);
        long absent = register(workshop, stranger, false);
        String feedback = "/api/v1/me/registrations/" + registration + "/feedback";
        String summary = "/api/v1/admin/workshops/" + workshop + "/feedback-summary";

        assertThat(call("PUT", feedback, stranger, "STUDENT", RESPONSE).statusCode()).isEqualTo(404);
        assertThat(call("PUT", "/api/v1/me/registrations/" + absent + "/feedback", stranger, "STUDENT", RESPONSE).statusCode())
                .isEqualTo(409);
        assertThat(call("PUT", feedback, owner, "STUDENT", "{\"satisfaction\":7,\"contentRating\":4}").statusCode()).isEqualTo(400);
        assertThat(call("PUT", feedback, owner, "STUDENT", RESPONSE).statusCode()).isEqualTo(204);
        assertThat(call("PUT", feedback, owner, "STUDENT", RESPONSE).statusCode()).isEqualTo(204);
        assertThat(followup.student(registration, owner).feedback().comment()).isEqualTo("Một góp ý");
        assertThat(call("GET", summary, owner, "STUDENT", null).statusCode()).isEqualTo(403);
        var small = json.readTree(body(call("GET", summary, admin, "ADMIN", null)));
        assertThat(small.path("suppressed").asBoolean()).isTrue();
        assertThat(small.path("responses").isNumber()).isFalse();

        for (int index = 0; index < 4; index++) {
            long attendee = user("STUDENT", "Attendee " + index);
            followup.submitFeedback(register(workshop, attendee, true), attendee,
                    new WorkshopFollowupService.Feedback(5, 4, "Private response"));
        }
        var aggregate = call("GET", summary, admin, "ADMIN", null);
        assertThat(body(aggregate)).doesNotContain("Private response", STUDENT_NAME);
        var result = json.readTree(body(aggregate));
        assertThat(result.path("responses").asInt()).isEqualTo(5);
        assertThat(result.path("satisfaction").asDouble()).isEqualTo(5.0);
        assertThat(result.path("contentRating").asDouble()).isEqualTo(4.0);
    }

    @Test
    void issuesOnceSupportsLateAndroidSyncAndVerifiesRevocationWithoutPersonalData() throws Exception {
        long workshop = workshop(-3, "COMPLETED");
        long admin = user("ADMIN", "Certificate administrator");
        long owner = user("STUDENT", STUDENT_NAME);
        long lateStudent = user("STUDENT", "Trần Khánh");
        long registration = register(workshop, owner, true);
        long late = register(workshop, lateStudent, false);
        String route = "/api/v1/admin/workshops/" + workshop + "/certificates";
        assertThat(call("POST", route + "/issue", owner, "STUDENT", null).statusCode()).isEqualTo(403);
        var queued = call("POST", route + "/issue", admin, "ADMIN", null);
        assertThat(queued.statusCode()).isEqualTo(202);
        long job = json.readTree(body(queued)).path("id").asLong();
        followup.failJob(job);
        assertThat(followup.queueIssuance(workshop, admin).id()).isEqualTo(job);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> followup.issue(job));
            var two = pool.submit(() -> followup.issue(job));
            one.get(15, TimeUnit.SECONDS);
            two.get(15, TimeUnit.SECONDS);
        }
        assertThat(followup.latestJob(workshop).orElseThrow().issuedCount()).isEqualTo(1);
        assertThat(followup.student(late, lateStudent).certificateStatus()).isEqualTo("UNISSUED");

        String qr = jdbc.queryForObject("SELECT qr_code FROM registrations WHERE id = ?", String.class, late);
        long staff = user("STAFF", "Late sync staff");
        var sync = checkins.syncCheckins(new CheckinSyncRequest(workshop,
                List.of(new CheckinSyncRequest.CheckinEntry(qr, LocalDateTime.now().minusDays(3).withHour(9)))), staff);
        assertThat(sync.getSuccessCount()).isEqualTo(1);
        var next = followup.queueIssuance(workshop, admin);
        followup.issue(next.id());
        assertThat(followup.latestJob(workshop).orElseThrow().issuedCount()).isEqualTo(1);
        assertThat(followup.certificates(workshop, 0)).hasSize(2);

        String download = "/api/v1/me/registrations/" + registration + "/certificate";
        assertThat(call("GET", download, lateStudent, "STUDENT", null).statusCode()).isEqualTo(404);
        var pdf = call("GET", download, owner, "STUDENT", null);
        assertThat(pdf.statusCode()).isEqualTo(200);
        assertThat(pdf.headers().firstValue("Content-Type")).contains("application/pdf");
        assertThat(pdf.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        UUID code = followup.certificate(registration, owner).verificationCode();
        try (var document = Loader.loadPDF(pdf.body())) {
            assertThat(new PDFTextStripper().getText(document)).contains(STUDENT_NAME, TITLE, "Đại học UniHub", code.toString());
            var annotation = (PDAnnotationLink) document.getPage(0).getAnnotations().getFirst();
            assertThat(((PDActionURI) annotation.getAction()).getURI()).endsWith("/certificates/verify/" + code);
        }

        String verify = "/api/v1/certificates/verify/" + code;
        var valid = call("GET", verify, null, null, null);
        assertThat(valid.statusCode()).isEqualTo(200);
        assertThat(body(valid)).contains("VALID", TITLE).doesNotContain(STUDENT_NAME, "QR-", "registrationId");
        assertThat(json.readTree(body(valid)).path("issuedOn").asText()).matches("\\d{4}-\\d{2}-\\d{2}");
        assertThat(call("GET", "/api/v1/certificates/verify/" + UUID.randomUUID(), null, null, null).statusCode()).isEqualTo(404);
        String revoke = route + "/" + registration + "/revoke";
        assertThat(call("POST", revoke, admin, "ADMIN", "{\"reason\":\"  \"}").statusCode()).isEqualTo(400);
        assertThat(call("POST", revoke, admin, "ADMIN", "{\"reason\":\"Incorrect attendance\"}").statusCode()).isEqualTo(204);
        assertThat(call("POST", revoke, admin, "ADMIN", "{\"reason\":\"Retry must preserve reason\"}").statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT revocation_reason FROM workshop_certificates WHERE registration_id = ?",
                String.class, registration)).isEqualTo("Incorrect attendance");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM workshop_audit_events
                WHERE workshop_id = ? AND action = 'CERTIFICATE_REVOKED' AND actor_id = ? AND detail = ''
                """, Long.class, workshop, admin)).isEqualTo(1L);
        assertThat(body(call("GET", verify, null, null, null))).contains("REVOKED");
        assertThat(call("GET", download, owner, "STUDENT", null).statusCode()).isEqualTo(404);
    }

    @Test
    void blocksCancelledWorkshopsAndWaitsForReconciliation() throws Exception {
        long admin = user("ADMIN", "Certificate administrator");
        long student = user("STUDENT", STUDENT_NAME);
        long cancelled = workshop(-3, "CANCELLED");
        long recent = workshop(0, "COMPLETED");
        long archived = workshop(-20, "COMPLETED");
        for (long workshop : List.of(cancelled, recent)) {
            assertThat(call("POST", "/api/v1/admin/workshops/" + workshop + "/certificates/issue", admin, "ADMIN", null).statusCode())
                    .isEqualTo(409);
        }
        for (long workshop : List.of(cancelled, archived)) {
            long registration = register(workshop, student, true);
            assertThat(call("PUT", "/api/v1/me/registrations/" + registration + "/feedback", student, "STUDENT", RESPONSE).statusCode())
                    .isEqualTo(409);
        }
    }

    private long workshop(int days, String status) {
        long room = rooms.createRoom(new RoomRequest("Followup " + UUID.randomUUID(), 10)).getId();
        var start = days == 0 ? LocalDateTime.now().minusHours(2) : LocalDateTime.now().plusDays(days).toLocalDate().atTime(9, 0);
        if (start.plusHours(1).toLocalDate().isAfter(start.toLocalDate())) start = start.withHour(9);
        long id = workshops.createWorkshop(new WorkshopRequest(TITLE, null, room, null, 10, 0L, start,
                start.plusHours(1), start.minusDays(4), start.minusDays(2))).getId();
        jdbc.update("UPDATE workshops SET status = ? WHERE id = ?", status, id);
        return id;
    }

    private long user(String role, String name) {
        return jdbc.queryForObject("""
                INSERT INTO users(email, full_name, role, status) VALUES (?, ?, ?, 'ACTIVE') RETURNING id
                """, Long.class, UUID.randomUUID() + "@example.test", name, role);
    }

    private long register(long workshop, long student, boolean checkedIn) {
        long registration = jdbc.queryForObject("""
                INSERT INTO registrations(workshop_id, user_id, qr_code, status) VALUES (?, ?, ?, 'SUCCESS') RETURNING id
                """, Long.class, workshop, student, "QR-" + UUID.randomUUID());
        if (checkedIn) jdbc.update("""
                INSERT INTO checkin_records(registration_id, scanned_at)
                SELECT ?, start_time FROM workshops WHERE id = ?
                """, registration, workshop);
        return registration;
    }

    private HttpResponse<byte[]> call(String method, String path, Long user, String role, String payload) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (user != null) request.header("Authorization", "Bearer " + jwt.generateAccessToken(user, role));
        if (payload != null) request.header("Content-Type", "application/json");
        return http.send(request.method(method, payload == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private String body(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }
}
