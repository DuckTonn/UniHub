package com.unihub.backend.service;

import com.unihub.backend.service.StudentPlanningService.UpcomingRegistration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

@Component
public class WorkshopCalendar {
    private static final DateTimeFormatter UTC =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private final URI frontend;

    public WorkshopCalendar(@Value("${spring.application.frontend-url}") String frontendUrl) {
        frontend = URI.create(frontendUrl);
        if (frontend.getHost() == null || frontend.getUserInfo() != null
                || !List.of("http", "https").contains(frontend.getScheme())) {
            throw new IllegalStateException("Calendar exports require a valid frontend URL");
        }
    }

    public String render(UpcomingRegistration event) {
        var eventUrl = frontend.resolve("/workshops?workshop=" + event.workshopId());
        var uid = UUID.nameUUIDFromBytes(("unihub-workshop:" + frontend.getHost() + ":" + event.workshopId())
                .getBytes(StandardCharsets.UTF_8));
        var calendar = new StringBuilder();
        for (String line : List.of("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//UniHub//Workshop Calendar//EN",
                "BEGIN:VEVENT", "UID:" + uid + "@unihub", "DTSTAMP:" + UTC.format(Instant.now()),
                "DTSTART:" + UTC.format(event.startTime()), "DTEND:" + UTC.format(event.endTime()),
                "SUMMARY:" + escape(event.title()), "LOCATION:" + escape(event.roomName()),
                "URL:" + eventUrl.toASCIIString(), "END:VEVENT", "END:VCALENDAR")) {
            appendLine(calendar, line);
        }
        return calendar.toString();
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\r\n", "\n").replace("\r", "\n")
                .replace("\n", "\\n").replace(";", "\\;").replace(",", "\\,");
    }

    private static void appendLine(StringBuilder output, String line) {
        int bytes = 0;
        for (int offset = 0; offset < line.length();) {
            int codePoint = line.codePointAt(offset);
            String character = Character.toString(codePoint);
            int length = character.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + length > 75) {
                output.append("\r\n ");
                bytes = 1;
            }
            output.append(character);
            bytes += length;
            offset += Character.charCount(codePoint);
        }
        output.append("\r\n");
    }
}
