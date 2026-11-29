CREATE TABLE saved_workshops (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    workshop_id BIGINT NOT NULL REFERENCES workshops(id) ON DELETE CASCADE,
    saved_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, workshop_id)
);

CREATE INDEX idx_saved_workshops_user_order ON saved_workshops (user_id, saved_at DESC, id DESC);
CREATE INDEX idx_saved_workshops_workshop ON saved_workshops (workshop_id);
ALTER TABLE saved_workshops ENABLE ROW LEVEL SECURITY;
