package com.unihub.backend.service;

import com.unihub.backend.exception.ConflictException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

@Service
@RequiredArgsConstructor
public class WorkshopAttendanceExport {
    private static final int MAX_ROWS = 5000;
    private final WorkshopService workshops;
    private final WorkshopAuditService audit;

    @Transactional
    public byte[] csv(long id, Boolean checkedIn, String keyword) {
        var attendance = workshops.getWorkshopAttendances(id, 0, MAX_ROWS + 1, checkedIn, keyword);
        if (attendance.getTotalElements() > MAX_ROWS || attendance.getContent().size() > MAX_ROWS) {
            throw new ConflictException("The export exceeds 5,000 rows. Narrow the attendance filters and try again.");
        }
        var csv = new StringBuilder("\uFEFFStudent code,Full name,Check-in status,Checked-in at\r\n");
        for (var row : attendance.getContent()) {
            csv.append(textCell(row.getStudentCode())).append(',').append(textCell(row.getFullName())).append(',')
                    .append(row.getCheckedIn() ? "CHECKED_IN" : "NOT_CHECKED_IN").append(',')
                    .append(row.getCheckedInAt() == null ? "" : row.getCheckedInAt().toString()).append("\r\n");
        }
        audit.record(id, WorkshopAuditService.Action.ATTENDANCE_EXPORTED, Long.toString(id),
                "rows=" + attendance.getContent().size() + ", checkedIn=" + (checkedIn == null ? "ALL" : checkedIn));
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String textCell(String value) {
        if (value == null) return "\"\"";
        String inspected = Normalizer.normalize(value, Normalizer.Form.NFKC);
        var first = inspected.codePoints().dropWhile(cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp)
                || Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT || cp == '\'' || cp == '"')
                .findFirst();
        boolean formula = first.isPresent() && "=+-@".indexOf(first.getAsInt()) >= 0;
        // Use a visible text prefix because spreadsheet editors can remove CSV quote markers on re-save.
        String text = formula || (!value.isEmpty() && "\t\r\n".indexOf(value.charAt(0)) >= 0) ? "[text] " + value : value;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
