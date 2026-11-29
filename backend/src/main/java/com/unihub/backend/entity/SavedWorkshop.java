package com.unihub.backend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(name = "saved_workshops")
public class SavedWorkshop {
    @Id
    private Long id;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "workshop_id", nullable = false)
    private Long workshopId;
    @Column(name = "saved_at", nullable = false)
    private OffsetDateTime savedAt;
}
