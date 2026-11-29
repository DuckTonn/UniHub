package com.unihub.backend.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.unihub.backend.entity.Workshop;
import com.unihub.backend.exception.ConflictException;
import com.unihub.backend.exception.ForbiddenOperationException;
import com.unihub.backend.exception.ResourceNotFoundException;
import com.unihub.backend.exception.WorkshopStaffAccessException;
import com.unihub.backend.repository.WorkshopRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

import static com.unihub.backend.service.WorkshopAuditService.Action.*;

@Service
@RequiredArgsConstructor
public class WorkshopStaffService {
    private final JdbcClient jdbc;
    private final WorkshopRepository workshops;
    private final WorkshopAuditService audit;

    public record Assignment(long staffId, String staffName, boolean accountActive,
            @JsonFormat(shape = JsonFormat.Shape.STRING) OffsetDateTime assignedAt,
            @JsonFormat(shape = JsonFormat.Shape.STRING) OffsetDateTime revokedAt) {}
    public record Staffing(boolean required, List<Assignment> assignments, Long nextAfter) {}
    public record StaffOption(long id, String name) {}

    @Transactional(readOnly = true)
    public Staffing staffing(long workshopId, long after) {
        var required = workshops.findById(workshopId).orElseThrow(() -> new ResourceNotFoundException("Workshop not found"))
                .isStaffAssignmentRequired();
        var rows = jdbc.sql("""
                SELECT a.staff_id, u.full_name AS staff_name, (u.role = 'STAFF' AND u.status = 'ACTIVE') AS account_active,
                       a.assigned_at, a.revoked_at
                FROM workshop_staff_assignments a JOIN users u ON u.id = a.staff_id
                WHERE a.workshop_id = :id AND a.staff_id > :after AND NOT EXISTS (
                    SELECT 1 FROM workshop_staff_assignments later
                    WHERE later.workshop_id = a.workshop_id AND later.staff_id = a.staff_id AND later.id > a.id
                ) ORDER BY a.staff_id LIMIT 26
                """).param("id", workshopId).param("after", after).query(Assignment.class).list();
        return rows.size() <= 25 ? new Staffing(required, rows, null)
                : new Staffing(required, rows.subList(0, 25), rows.get(24).staffId());
    }

    public List<StaffOption> search(String keyword) {
        return jdbc.sql("""
                SELECT id, full_name AS name FROM users WHERE role = 'STAFF' AND status = 'ACTIVE'
                  AND strpos(lower(full_name), lower(:keyword)) > 0 ORDER BY full_name, id LIMIT 20
                """).param("keyword", keyword).query(StaffOption.class).list();
    }

    @Transactional
    public void assign(long workshopId, long staffId) {
        lockWorkshop(workshopId);
        requireCurrentStaff(staffId, true);
        int changed = jdbc.sql("""
                INSERT INTO workshop_staff_assignments (workshop_id, staff_id) VALUES (:id, :staff)
                ON CONFLICT (workshop_id, staff_id) WHERE revoked_at IS NULL DO NOTHING
                """).param("id", workshopId).param("staff", staffId).update();
        if (changed == 1) audit.record(workshopId, STAFF_ASSIGNED, Long.toString(staffId), "");
    }

    @Transactional
    public void revoke(long workshopId, long staffId) {
        lockWorkshop(workshopId);
        int changed = jdbc.sql("""
                UPDATE workshop_staff_assignments SET revoked_at = clock_timestamp()
                WHERE workshop_id = :id AND staff_id = :staff AND revoked_at IS NULL
                """).param("id", workshopId).param("staff", staffId).update();
        if (changed == 1) audit.record(workshopId, STAFF_REVOKED, Long.toString(staffId), "");
    }

    @Transactional
    public void setRequired(long workshopId, boolean required) {
        Workshop workshop = lockWorkshop(workshopId);
        if (required == workshop.isStaffAssignmentRequired()) return;
        if (required && !jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM workshop_staff_assignments a JOIN users u ON u.id = a.staff_id
                    WHERE a.workshop_id = :id AND a.revoked_at IS NULL AND u.role = 'STAFF' AND u.status = 'ACTIVE')
                """).param("id", workshopId).query(Boolean.class).single()) {
            throw new ConflictException("Assign at least one active staff member before enabling this pilot");
        }
        workshop.setStaffAssignmentRequired(required);
        audit.record(workshopId, STAFF_POLICY_CHANGED, Long.toString(workshopId), "assignmentRequired=" + required);
    }

    Workshop lockWorkshop(long id) {
        return workshops.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Workshop not found"));
    }

    public void requireCurrentStaff(long id) {
        requireCurrentStaff(id, false);
    }

    private void requireCurrentStaff(long id, boolean lock) {
        boolean active = jdbc.sql("""
                SELECT role = 'STAFF' AND status = 'ACTIVE' AS active FROM users WHERE id = :id
                """ + (lock ? " FOR SHARE" : "")).param("id", id).query(Boolean.class).optional().orElse(false);
        if (!active) throw new ForbiddenOperationException("An active STAFF account is required");
    }

    void requireWorkshopAccess(Workshop workshop, long staffId) {
        requireCurrentStaff(staffId, true);
        if (!workshop.isStaffAssignmentRequired()) return;
        var current = assignmentRevoked(workshop.getId(), staffId);
        if (current != null && !current) return;
        throw new WorkshopStaffAccessException(Boolean.TRUE.equals(current));
    }

    void requireHandoffAccess(Workshop workshop, long staffId) {
        if (!workshop.isStaffAssignmentRequired() || !Boolean.TRUE.equals(assignmentRevoked(workshop.getId(), staffId))) {
            throw new ForbiddenOperationException("A revoked workshop assignment is required to submit a handoff");
        }
    }

    void lockCurrentStaff(long staffId) {
        requireCurrentStaff(staffId, true);
    }

    private Boolean assignmentRevoked(long workshopId, long staffId) {
        return jdbc.sql("""
                SELECT revoked_at IS NOT NULL AS revoked FROM workshop_staff_assignments
                WHERE workshop_id = :id AND staff_id = :staff ORDER BY id DESC LIMIT 1
                """).param("id", workshopId).param("staff", staffId).query(Boolean.class).optional().orElse(null);
    }
}
