ALTER TABLE workshops ADD COLUMN staff_assignment_required BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE workshop_staff_assignments (
    id BIGSERIAL PRIMARY KEY,
    workshop_id BIGINT NOT NULL REFERENCES workshops(id) ON DELETE CASCADE,
    staff_id BIGINT NOT NULL REFERENCES users(id),
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    revoked_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX idx_workshop_staff_active ON workshop_staff_assignments (workshop_id, staff_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_workshop_staff_history ON workshop_staff_assignments (workshop_id, staff_id, id DESC);
ALTER TABLE workshop_staff_assignments ENABLE ROW LEVEL SECURITY;

CREATE TABLE checkin_handoffs (
    id BIGSERIAL PRIMARY KEY,
    workshop_id BIGINT NOT NULL REFERENCES workshops(id),
    staff_id BIGINT NOT NULL REFERENCES users(id),
    digest CHAR(64) NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('PENDING','APPROVED','REJECTED')),
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    decided_at TIMESTAMPTZ,
    decided_by BIGINT REFERENCES users(id),
    decision_reason VARCHAR(300),
    UNIQUE (workshop_id, staff_id, digest)
);
CREATE INDEX idx_checkin_handoffs_pending ON checkin_handoffs (workshop_id, id DESC) WHERE status = 'PENDING';
ALTER TABLE checkin_handoffs ENABLE ROW LEVEL SECURITY;

CREATE TABLE checkin_handoff_entries (
    handoff_id BIGINT NOT NULL REFERENCES checkin_handoffs(id),
    ordinal INTEGER NOT NULL,
    registration_id BIGINT REFERENCES registrations(id),
    scanned_at TIMESTAMP NOT NULL,
    outcome VARCHAR(12) CHECK (outcome IN ('RECORDED','DUPLICATE','REJECTED')),
    PRIMARY KEY (handoff_id, ordinal)
);
ALTER TABLE checkin_handoff_entries ENABLE ROW LEVEL SECURITY;
