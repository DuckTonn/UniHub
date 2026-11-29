CREATE TABLE workshop_waitlist_entries (
    id BIGSERIAL PRIMARY KEY,
    workshop_id BIGINT NOT NULL REFERENCES workshops(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status VARCHAR(12) NOT NULL CHECK (status IN ('WAITING', 'OFFERED', 'ACCEPTED', 'EXPIRED', 'LEFT', 'CANCELLED')),
    joined_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    offer_expires_at TIMESTAMPTZ,
    registration_id BIGINT UNIQUE REFERENCES registrations(id),
    CHECK (status <> 'OFFERED' OR offer_expires_at IS NOT NULL),
    CHECK ((status = 'ACCEPTED') = (registration_id IS NOT NULL))
);

CREATE UNIQUE INDEX idx_waitlist_active_student ON workshop_waitlist_entries (workshop_id, user_id)
    WHERE status IN ('WAITING', 'OFFERED');
CREATE INDEX idx_waitlist_queue ON workshop_waitlist_entries (workshop_id, joined_at, id)
    WHERE status = 'WAITING';
CREATE INDEX idx_waitlist_expiry ON workshop_waitlist_entries (workshop_id, offer_expires_at)
    WHERE status = 'OFFERED';
CREATE INDEX idx_waitlist_student ON workshop_waitlist_entries (user_id, id DESC);
ALTER TABLE workshop_waitlist_entries ENABLE ROW LEVEL SECURITY;
