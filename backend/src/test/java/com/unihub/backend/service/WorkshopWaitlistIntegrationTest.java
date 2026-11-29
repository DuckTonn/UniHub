package com.unihub.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.unihub.backend.dto.RoomRequest;
import com.unihub.backend.dto.WorkshopRequest;
import com.unihub.backend.exception.ConflictException;
import com.unihub.backend.exception.SeatUnavailableException;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.scheduled-maintenance.enabled=false"})
class WorkshopWaitlistIntegrationTest {
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JwtUtil jwt;
    @Autowired private ObjectMapper json;
    @Autowired private RoomService rooms;
    @Autowired private WorkshopService workshops;
    @Autowired private RegistrationService registrations;
    @Autowired private WorkshopWaitlistService waitlist;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void withdrawalOffersFirstSeatAndConcurrentAcceptanceCreatesOnlyOneTicket() throws Exception {
        long holder = student();
        long first = student();
        long second = student();
        long outsider = student();
        long workshop = publish(0L);
        registrations.register(workshop, holder);
        long booking = booking(workshop, holder);
        String root = "/api/v1/workshops/" + workshop + "/waitlist";
        assertThat(call("GET", root + "/me", null).statusCode()).isEqualTo(403);
        assertThat(call("GET", root + "/me", outsider).statusCode()).isEqualTo(204);
        var joined = call("PUT", root + "/me", first);
        assertThat(joined.statusCode()).isEqualTo(200);
        long offer = json.readTree(joined.body()).path("id").asLong();
        assertThat(offer).isPositive();
        assertThat(call("PUT", root + "/me", first).body()).isEqualTo(joined.body());
        waitlist.join(workshop, second);
        assertThat(call("GET", "/api/v1/me/workshop-waitlist", outsider).body()).contains("\"totalElements\":0");
        String withdrawal = "/api/v1/me/registrations/" + booking + "/free-booking";
        assertThat(call("DELETE", withdrawal, outsider).statusCode()).isEqualTo(404);
        assertThat(call("DELETE", withdrawal, holder).statusCode()).isEqualTo(204);
        assertThat(call("DELETE", withdrawal, holder).statusCode()).isEqualTo(204);
        var entry = waitlist.get(workshop, first).orElseThrow();
        assertThat(entry.status()).isEqualTo("OFFERED");
        assertThat(entry.offerExpiresAt()).isNotNull();
        assertThat(waitlist.get(workshop, second).orElseThrow().status()).isEqualTo("WAITING");
        assertThat(notices(first)).isEqualTo(1);
        assertThat(notices(second)).isZero();
        assertThat(call("POST", root + "/offers/" + offer + "/accept", outsider).statusCode()).isEqualTo(404);

        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(together(start, () -> registrations.acceptWaitlistOffer(workshop, first, offer)));
            var b = pool.submit(together(start, () -> registrations.acceptWaitlistOffer(workshop, first, offer)));
            var worker = pool.submit(together(start, () -> { waitlist.advance(workshop); return true; }));
            var secondWorker = pool.submit(together(start, () -> { waitlist.advance(workshop); return true; }));
            var direct = pool.submit(together(start, () -> {
                assertThatThrownBy(() -> registrations.register(workshop, outsider))
                        .isInstanceOf(SeatUnavailableException.class);
                return true;
            }));
            start.countDown();
            var qr = a.get(15, TimeUnit.SECONDS).getQrCode();
            assertThat(qr).startsWith("QR-").isEqualTo(b.get(15, TimeUnit.SECONDS).getQrCode());
            worker.get(15, TimeUnit.SECONDS);
            secondWorker.get(15, TimeUnit.SECONDS);
            direct.get(15, TimeUnit.SECONDS);
        }
        assertThat(countRegistrations(workshop)).isEqualTo(1);
        assertThat(workshops.getPublishedWorkshopById(workshop).getRemainingSlots()).isZero();
        assertThat(notices(first)).isEqualTo(1);
        assertThat(notices(second)).isZero();
        assertThat(waitlist.get(workshop, first).orElseThrow().status()).isEqualTo("ACCEPTED");
        assertThat(call("GET", "/api/v1/me/registrations/upcoming", holder).body()).doesNotContain("QR-");
    }

    @Test
    void expiredOfferCannotBeAcceptedBeforeWorkerRunsAndNextStudentCanDecline() {
        long workshop = publish(0L);
        long holder = student();
        long first = student();
        long next = student();
        long third = student();
        registrations.register(workshop, holder);
        long firstOffer = waitlist.join(workshop, first).id();
        waitlist.join(workshop, next);
        waitlist.join(workshop, third);
        registrations.withdrawFreeRegistration(booking(workshop, holder), holder);
        jdbc.update("UPDATE workshop_waitlist_entries SET offer_expires_at = clock_timestamp() - interval '1 second' WHERE id = ?",
                firstOffer);
        assertThat(waitlist.get(workshop, first).orElseThrow().status()).isEqualTo("EXPIRED");
        assertThatThrownBy(() -> registrations.acceptWaitlistOffer(workshop, first, firstOffer))
                .isInstanceOf(ConflictException.class).hasMessageContaining("expired");
        assertThat(countRegistrations(workshop)).isZero();
        assertThatThrownBy(() -> registrations.register(workshop, holder)).isInstanceOf(SeatUnavailableException.class);
        assertThat(waitlist.dueWorkshops()).contains(workshop);
        waitlist.advance(workshop);
        assertThat(waitlist.get(workshop, next).orElseThrow().status()).isEqualTo("OFFERED");
        waitlist.leave(workshop, next);
        assertThat(waitlist.get(workshop, next).orElseThrow().status()).isEqualTo("LEFT");
        assertThat(waitlist.get(workshop, third).orElseThrow().status()).isEqualTo("OFFERED");
        assertThat(notices(next)).isEqualTo(1);
        assertThat(notices(third)).isEqualTo(1);
    }

    @Test
    void invitationIsCappedByCloseAndCancellationStopsOutstandingOffer() {
        long holder = student();
        long waiting = student();
        long workshop = publish(0L);
        registrations.register(workshop, holder);
        long offer = waitlist.join(workshop, waiting).id();
        var closes = LocalDateTime.now().plusMinutes(2).withNano(0);
        jdbc.update("UPDATE workshops SET registration_end_time = ? WHERE id = ?", closes, workshop);
        registrations.withdrawFreeRegistration(booking(workshop, holder), holder);
        assertThat(waitlist.get(workshop, waiting).orElseThrow().offerExpiresAt().toInstant())
                .isEqualTo(closes.atZone(ZoneId.systemDefault()).toInstant());
        workshops.cancelWorkshop(workshop);
        assertThat(waitlist.get(workshop, waiting).orElseThrow().status()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> registrations.acceptWaitlistOffer(workshop, waiting, offer))
                .isInstanceOf(ConflictException.class);
        assertThat(countRegistrations(workshop)).isZero();
    }

    @Test
    void paidOrAvailableWorkshopRejectsJoining() {
        long student = student();
        long paid = publish(19_000L);
        registrations.register(paid, student());
        assertThatThrownBy(() -> waitlist.join(paid, student)).isInstanceOf(ConflictException.class)
                .hasMessageContaining("free workshops");
        long free = publish(0L);
        assertThatThrownBy(() -> waitlist.join(free, student)).isInstanceOf(ConflictException.class)
                .hasMessageContaining("Register directly");
    }

    private static <T> Callable<T> together(CountDownLatch start, Callable<T> operation) {
        return () -> {
            if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test did not start");
            return operation.call();
        };
    }

    private long publish(long price) {
        long room = rooms.createRoom(new RoomRequest("Waitlist " + UUID.randomUUID(), 1)).getId();
        var now = LocalDateTime.now();
        var start = now.plusDays(3).toLocalDate().atTime(9, 0);
        long workshop = workshops.createWorkshop(new WorkshopRequest("Waitlist fixture", null, room, null, 1, price,
                start, start.plusHours(1), now.minusHours(1), now.plusDays(1))).getId();
        workshops.publishWorkshop(workshop);
        return workshop;
    }

    private long student() {
        return jdbc.queryForObject("""
                INSERT INTO users(email, full_name, role, status)
                VALUES (?, 'Waitlist fixture', 'STUDENT', 'ACTIVE') RETURNING id
                """, Long.class, UUID.randomUUID() + "@example.test");
    }

    private long booking(long workshop, long user) {
        return jdbc.queryForObject("SELECT id FROM registrations WHERE workshop_id = ? AND user_id = ?", Long.class, workshop, user);
    }

    private int countRegistrations(long workshop) {
        return jdbc.queryForObject("SELECT count(*) FROM registrations WHERE workshop_id = ? AND status = 'SUCCESS'",
                Integer.class, workshop);
    }

    private int notices(long user) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM notifications WHERE user_id = ?
                AND channel = 'IN_APP' AND status = 'SUCCESS' AND title = 'A workshop seat is available'
                """, Integer.class, user);
    }

    private HttpResponse<String> call(String method, String path, Long user) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (user != null) request.header("Authorization", "Bearer " + jwt.generateAccessToken(user, "STUDENT"));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
