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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WorkshopStaffPilotIntegrationTest {
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private JwtUtil jwt;
    @Autowired private RoomService rooms;
    @Autowired private WorkshopService workshops;
    private final HttpClient http = HttpClient.newHttpClient();
    private record Account(long id, String role) {}

    @Test
    void pilotScopesNewAndLegacyCatalogsAndChecksCurrentRole() throws Exception {
        Account admin = user("ADMIN");
        Account assigned = user("STAFF");
        Account other = user("STAFF");
        Account student = user("STUDENT");
        String tag = "Pilot-" + UUID.randomUUID();
        long scoped = workshop(tag + " scoped");
        long legacy = workshop(tag + " legacy");
        String management = "/api/v1/admin/workshops/" + scoped;
        assertThat(send("PUT", management + "/staff-policy", admin, "{\"required\":true}").statusCode()).isEqualTo(409);
        assertThat(send("PUT", management + "/staff/" + student.id(), admin, null).statusCode()).isEqualTo(403);
        assertThat(send("PUT", management + "/staff/" + assigned.id(), other, null).statusCode()).isEqualTo(403);
        assertThat(send("PUT", management + "/staff/" + assigned.id(), admin, null).statusCode()).isEqualTo(204);
        assertThat(send("PUT", management + "/staff-policy", admin, "{\"required\":true}").statusCode()).isEqualTo(204);
        String query = "?q=" + tag;
        assertThat(send("GET", "/api/v1/staff/workshops" + query, assigned, null).body()).contains("scoped", "legacy");
        assertThat(send("GET", "/api/v1/staff/workshops" + query, other, null).body()).contains("legacy").doesNotContain("scoped");
        assertThat(send("GET", "/api/v1/workshops" + query, other, null).body()).contains("legacy").doesNotContain("scoped");
        assertThat(send("GET", "/api/v1/workshops" + query, student, null).body()).contains("legacy", "scoped");
        assertThat(send("GET", "/api/v1/workshops/" + legacy + "/attendees", other, null).statusCode()).isEqualTo(200);
        var blocked = send("GET", "/api/v1/workshops/" + scoped + "/attendees", other, null);
        assertThat(blocked.statusCode()).isEqualTo(403);
        assertThat(blocked.body()).contains("WORKSHOP_STAFF_UNASSIGNED");
        assertThat(send("GET", "/api/v1/workshops/" + scoped + "/attendees", assigned, null).statusCode()).isEqualTo(200);
        jdbc.update("UPDATE users SET role = 'STUDENT' WHERE id = ?", assigned.id());
        assertThat(send("GET", "/api/v1/workshops/" + scoped + "/attendees", assigned, null).statusCode()).isEqualTo(403);
    }

    @Test
    void revocationQueuesPrivateBatchAndApprovalRecordsEligibleScansOnlyOnce() throws Exception {
        Account admin = user("ADMIN");
        Account assigned = user("STAFF");
        Account outsider = user("STAFF");
        long workshop = workshop("Handoff " + UUID.randomUUID());
        String management = "/api/v1/admin/workshops/" + workshop;
        String assignment = management + "/staff/" + assigned.id();
        String handoff = "/api/v1/staff/checkin-handoffs";
        String sync = "/api/v1/checkins/sync";
        String ticket = ticket(workshop);
        String duplicate = ticket(workshop);
        String invalid = "UNMATCHED-PRIVATE-CODE";
        String timestamp = LocalDateTime.now().minusHours(2).withNano(0).toString();
        var oldBatch = body(workshop, ticket, invalid, duplicate, timestamp);
        assertThat(send("POST", sync, user("STUDENT"), oldBatch).statusCode()).isEqualTo(400);
        assertThat(send("PUT", assignment, admin, null).statusCode()).isEqualTo(204);
        assertThat(send("PUT", assignment, admin, null).statusCode()).isEqualTo(204);
        assertThat(send("PUT", management + "/staff-policy", admin, "{\"required\":true}").statusCode()).isEqualTo(204);
        assertThat(send("POST", sync, assigned, body(workshop, duplicate, null, null, timestamp)).statusCode()).isEqualTo(200);
        assertThat(send("DELETE", assignment, admin, null).statusCode()).isEqualTo(204);
        assertThat(send("DELETE", assignment, admin, null).statusCode()).isEqualTo(204);
        var denied = send("POST", sync, assigned, oldBatch);
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.body()).contains("WORKSHOP_STAFF_REVOKED");
        assertThat(send("POST", handoff, outsider, oldBatch).statusCode()).isEqualTo(403);
        var queued = send("POST", handoff, assigned, oldBatch);
        assertThat(queued.statusCode()).isEqualTo(202);
        long batch = json.readTree(queued.body()).path("id").asLong();
        assertThat(batch).isPositive();
        var reordered = body(workshop, invalid, duplicate, ticket, timestamp);
        assertThat(send("POST", handoff, assigned, reordered).body()).isEqualTo(queued.body());
        assertThat(countCheckins(workshop)).isEqualTo(1);

        String batches = management + "/checkin-handoffs";
        var preview = send("GET", batches, admin, null);
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(preview.body()).doesNotContain(ticket, duplicate, invalid);
        var row = json.readTree(preview.body()).path("content").get(0);
        assertThat(row.path("matchedScans").asInt()).isEqualTo(2);
        assertThat(row.path("totalScans").asInt()).isEqualTo(3);
        String decision = batches + "/" + batch + "/decision";
        String approval = "{\"decision\":\"APPROVE\",\"reason\":\"QA review\"}";
        assertThat(send("PUT", decision, assigned, approval).statusCode()).isEqualTo(403);
        assertThat(send("PUT", decision, admin, approval).statusCode()).isEqualTo(204);
        assertThat(send("PUT", decision, admin, approval).statusCode()).isEqualTo(204);
        assertThat(send("PUT", decision, admin, "{\"decision\":\"REJECT\",\"reason\":\"QA\"}").statusCode()).isEqualTo(409);
        var acknowledged = send("POST", handoff, assigned, reordered);
        assertThat(acknowledged.statusCode()).isEqualTo(200);
        var receipt = json.readTree(acknowledged.body());
        assertThat(receipt.path("status").asText()).isEqualTo("APPROVED");
        assertThat(receipt.path("result").path("successCount").asInt()).isEqualTo(1);
        assertThat(receipt.path("result").path("duplicateCount").asInt()).isEqualTo(1);
        assertThat(receipt.path("result").path("failures").get(0).path("qrCode").asText()).isEqualTo(invalid);
        assertThat(countCheckins(workshop)).isEqualTo(2);
        String audit = send("GET", management + "/audit-log", admin, null).body();
        assertThat(audit).contains("STAFF_ASSIGNED", "STAFF_REVOKED", "CHECKIN_HANDOFF_SUBMITTED", "CHECKIN_HANDOFF_DECIDED")
                .doesNotContain(invalid, ticket, duplicate, "QA review");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM workshop_audit_events WHERE workshop_id = ? AND action = 'CHECKIN_HANDOFF_DECIDED'
                """, Long.class, workshop)).isEqualTo(1L);

        var rejectedBatch = body(workshop, ticket(workshop), null, null, timestamp);
        var second = send("POST", handoff, assigned, rejectedBatch);
        assertThat(second.statusCode()).isEqualTo(202);
        long secondId = json.readTree(second.body()).path("id").asLong();
        String reject = batches + "/" + secondId + "/decision";
        workshops.cancelWorkshop(workshop);
        assertThat(send("PUT", reject, admin, approval).statusCode()).isEqualTo(409);
        assertThat(send("PUT", reject, admin, "{\"decision\":\"REJECT\",\"reason\":\"Workshop cancelled\"}").statusCode())
                .isEqualTo(204);
        var rejected = send("POST", handoff, assigned, rejectedBatch);
        assertThat(json.readTree(rejected.body()).path("status").asText()).isEqualTo("REJECTED");
        assertThat(json.readTree(rejected.body()).path("result").isNull()).isTrue();
        assertThat(countCheckins(workshop)).isEqualTo(2);
    }

    private String body(long workshop, String first, String second, String third, String scannedAt) {
        var records = json.createArrayNode();
        for (String code : new String[]{first, second, third}) {
            if (code != null) records.addObject().put("qrCode", code).put("scannedAt", scannedAt);
        }
        return json.createObjectNode().put("workshopId", workshop).set("records", records).toString();
    }

    private long workshop(String title) {
        long room = rooms.createRoom(new RoomRequest("Pilot room " + UUID.randomUUID(), 10)).getId();
        var start = LocalDateTime.now().plusDays(1).toLocalDate().atTime(9, 0);
        long id = workshops.createWorkshop(new WorkshopRequest(title, null, room, null, 10, 0L,
                start, start.plusHours(1), start.minusDays(3), start.minusDays(2))).getId();
        workshops.publishWorkshop(id);
        return id;
    }

    private Account user(String role) {
        long id = jdbc.queryForObject("""
                INSERT INTO users (email, full_name, role, status) VALUES (?, ?, ?, 'ACTIVE') RETURNING id
                """, Long.class, UUID.randomUUID() + "@example.test", "QA " + role, role);
        return new Account(id, role);
    }

    private String ticket(long workshop) {
        String qr = "QR-" + UUID.randomUUID();
        jdbc.update("INSERT INTO registrations (workshop_id,user_id,qr_code,status) VALUES (?,?,?,'SUCCESS')",
                workshop, user("STUDENT").id(), qr);
        return qr;
    }

    private long countCheckins(long workshop) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM checkin_records c JOIN registrations r ON r.id = c.registration_id WHERE r.workshop_id = ?
                """, Long.class, workshop);
    }

    private HttpResponse<String> send(String method, String path, Account account, String request) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", "Bearer " + jwt.generateAccessToken(account.id(), account.role()));
        if (request != null) builder.header("Content-Type", "application/json");
        return http.send(builder.method(method, request == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(request)).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
