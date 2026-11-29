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
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StudentPlanningIntegrationTest {
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JwtUtil jwt;
    @Autowired private ObjectMapper json;
    @Autowired private WorkshopService workshops;
    @Autowired private RoomService rooms;
    @Autowired private RegistrationService registrations;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void savingIsIdempotentPrivateAndDoesNotReserveSeats() throws Exception {
        long owner = student();
        long other = student();
        long workshop = workshop("Planning save " + UUID.randomUUID(), LocalDateTime.now().plusDays(2));
        String root = "/api/v1/me/saved-workshops";
        assertThat(call("GET", root, null).statusCode()).isEqualTo(403);
        assertThat(call("PUT", root + "/" + workshop, owner).statusCode()).isEqualTo(204);
        assertThat(call("PUT", root + "/" + workshop, owner).statusCode()).isEqualTo(204);
        var saved = json.readTree(call("GET", root, owner).body());
        assertThat(saved.path("totalElements").asInt()).isEqualTo(1);
        assertThat(saved.path("content").get(0).path("saved").asBoolean()).isTrue();
        assertThat(saved.path("content").get(0).path("remainingSlots").asInt()).isEqualTo(2);
        assertThat(json.readTree(call("GET", root, other).body()).path("totalElements").asInt()).isZero();
        assertThat(json.readTree(call("GET", "/api/v1/workshops/" + workshop, owner).body()).path("saved").asBoolean()).isTrue();
        workshops.cancelWorkshop(workshop);
        assertThat(json.readTree(call("GET", root, owner).body()).path("content").get(0).path("status").asText())
                .isEqualTo("CANCELLED");
        assertThat(call("DELETE", root + "/" + workshop, other).statusCode()).isEqualTo(204);
        assertThat(call("DELETE", root + "/" + workshop, owner).statusCode()).isEqualTo(204);
        assertThat(call("DELETE", root + "/" + workshop, owner).statusCode()).isEqualTo(204);
        assertThat(json.readTree(call("GET", root, owner).body()).path("totalElements").asInt()).isZero();
    }

    @Test
    void onlyOwnerDownloadsCurrentCalendarAndCancellationHidesTicket() throws Exception {
        long owner = student();
        long other = student();
        var start = LocalDateTime.now().plusDays(2).withHour(9).withMinute(30).withSecond(0).withNano(0);
        String title = "Lập trình; lịch, tiếng Việt 🗓️ " + "Ánh sáng ".repeat(10);
        long workshop = workshop(title, start);
        registrations.register(workshop, owner);
        long registration = jdbc.queryForObject("select id from registrations where user_id=? and workshop_id=?",
                Long.class, owner, workshop);
        String upcoming = "/api/v1/me/registrations/upcoming";
        var item = json.readTree(call("GET", upcoming + "?size=1", owner).body()).path("content").get(0);
        assertThat(item.path("startTime").asText()).endsWith("+07:00");
        assertThat(item.path("qrCode").asText()).startsWith("QR-");

        String path = "/api/v1/me/registrations/" + registration + "/calendar.ics";
        assertThat(call("GET", path, other).statusCode()).isEqualTo(404);
        var download = call("GET", path, owner);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(download.headers().firstValue("Content-Type").orElse("")).startsWith("text/calendar");
        assertThat(download.headers().firstValue("Content-Disposition").orElse("")).contains(".ics");
        String unfolded = download.body().replace("\r\n ", "");
        String utc = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
                .withZone(ZoneOffset.UTC).format(start.atZone(StudentPlanningService.CAMPUS).toInstant());
        assertThat(unfolded).contains("DTSTART:" + utc, "SUMMARY:Lập trình\\; lịch\\, tiếng Việt", "?workshop=" + workshop);
        assertThat(unfolded).doesNotContain(item.path("qrCode").asText(), "@example.test");
        assertThat(download.body().split("\r\n")).allMatch(line -> line.getBytes(StandardCharsets.UTF_8).length <= 75);
        String uid = unfolded.lines().filter(line -> line.startsWith("UID:")).findFirst().orElseThrow();
        assertThat(call("GET", path, owner).body()).contains(uid);
        workshops.cancelWorkshop(workshop);
        assertThat(call("GET", path, owner).statusCode()).isEqualTo(404);
        var cancelled = json.readTree(call("GET", upcoming, owner).body()).path("content").get(0);
        assertThat(cancelled.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.path("qrCode").isTextual()).isFalse();
    }

    private HttpResponse<String> call(String method, String path, Long user) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (user != null) request.header("Authorization", "Bearer " + jwt.generateAccessToken(user, "STUDENT"));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private long student() {
        return jdbc.queryForObject("""
                INSERT INTO users(email,full_name,role,status) VALUES (?, 'Planning fixture', 'STUDENT','ACTIVE') RETURNING id
                """, Long.class, UUID.randomUUID() + "@example.test");
    }

    private long workshop(String title, LocalDateTime start) {
        long room = rooms.createRoom(new RoomRequest("Planning room " + UUID.randomUUID(), 2)).getId();
        long id = workshops.createWorkshop(new WorkshopRequest(title, null, room, null, 2, 0L, start,
                start.plusHours(1), start.minusDays(4), start.minusDays(1))).getId();
        workshops.publishWorkshop(id);
        return id;
    }
}
