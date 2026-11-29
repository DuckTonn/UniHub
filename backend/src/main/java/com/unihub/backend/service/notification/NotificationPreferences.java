package com.unihub.backend.service.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class NotificationPreferences {
    public static final Reminder DEFAULT_REMINDER = new Reminder(true, true);
    private final JdbcClient jdbc;

    public Map<Long, Reminder> forUsers(List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return jdbc.sql("""
                SELECT user_id, reminder_email, reminder_telegram FROM notification_preferences WHERE user_id IN (:ids)
                """).param("ids", ids).query((row, i) -> Map.entry(row.getLong("user_id"),
                        new Reminder(row.getBoolean("reminder_email"), row.getBoolean("reminder_telegram"))))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public Reminder update(long id, Reminder reminder) {
        jdbc.sql("""
                INSERT INTO notification_preferences (user_id, reminder_email, reminder_telegram)
                VALUES (?, ?, ?) ON CONFLICT (user_id) DO UPDATE SET
                    reminder_email = EXCLUDED.reminder_email, reminder_telegram = EXCLUDED.reminder_telegram
                """).params(id, reminder.email(), reminder.telegram()).update();
        return reminder;
    }

    public record Reminder(boolean email, boolean telegram) {}
}
