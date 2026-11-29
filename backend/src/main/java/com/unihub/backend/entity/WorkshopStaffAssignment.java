package com.unihub.backend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.OffsetDateTime;

@Entity
@Immutable
@Table(name = "workshop_staff_assignments")
public class WorkshopStaffAssignment {
    @Id
    private Long id;
    @Column(name = "workshop_id")
    private Long workshopId;
    @Column(name = "staff_id")
    private Long staffId;
    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;
}
