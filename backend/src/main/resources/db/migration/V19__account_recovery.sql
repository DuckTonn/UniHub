ALTER TABLE users ADD COLUMN refresh_version BIGINT NOT NULL DEFAULT 0;
CREATE INDEX idx_users_email_lower ON users (lower(email));

CREATE TABLE password_reset_requests (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash CHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    delivery_status VARCHAR(20) NOT NULL DEFAULT 'QUEUED'
        CHECK (delivery_status IN ('QUEUED','SENDING','SUBMITTED','FAILED','DELIVERY_UNKNOWN','EXPIRED')),
    delivery_at TIMESTAMPTZ,
    failure_code VARCHAR(40)
);
CREATE INDEX idx_password_reset_delivery ON password_reset_requests (created_at) WHERE delivery_status = 'QUEUED';
CREATE INDEX idx_password_reset_user ON password_reset_requests (user_id) WHERE used_at IS NULL;
ALTER TABLE password_reset_requests ENABLE ROW LEVEL SECURITY;

CREATE TABLE notification_preferences (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    reminder_email BOOLEAN NOT NULL,
    reminder_telegram BOOLEAN NOT NULL
);
ALTER TABLE notification_preferences ENABLE ROW LEVEL SECURITY;
