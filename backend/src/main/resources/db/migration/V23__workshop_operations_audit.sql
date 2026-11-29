CREATE TABLE workshop_audit_events (
    id BIGSERIAL PRIMARY KEY,
    workshop_id BIGINT NOT NULL,
    actor_id BIGINT,
    action VARCHAR(40) NOT NULL,
    target_id VARCHAR(64) NOT NULL,
    detail VARCHAR(500) NOT NULL DEFAULT '',
    request_id VARCHAR(32) CHECK (request_id ~ '^[a-f0-9]{32}$'),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_workshop_audit_recent ON workshop_audit_events (workshop_id, id DESC);
ALTER TABLE workshop_audit_events ENABLE ROW LEVEL SECURITY;
