CREATE TABLE workshop_feedback (
    registration_id BIGINT PRIMARY KEY REFERENCES registrations(id),
    question_version INTEGER NOT NULL,
    satisfaction SMALLINT NOT NULL CHECK (satisfaction BETWEEN 1 AND 5),
    content_rating SMALLINT NOT NULL CHECK (content_rating BETWEEN 1 AND 5),
    comment VARCHAR(1000) NOT NULL DEFAULT '',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE certificate_issue_jobs (
    id BIGSERIAL PRIMARY KEY,
    workshop_id BIGINT NOT NULL REFERENCES workshops(id),
    requested_by BIGINT NOT NULL REFERENCES users(id),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    status VARCHAR(12) NOT NULL CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    issued_count INTEGER NOT NULL DEFAULT 0,
    completed_at TIMESTAMPTZ
);

CREATE UNIQUE INDEX idx_certificate_one_pending_job ON certificate_issue_jobs (workshop_id) WHERE status = 'PENDING';
CREATE INDEX idx_certificate_jobs_workshop ON certificate_issue_jobs (workshop_id, id DESC);
CREATE INDEX idx_certificate_pending_job ON certificate_issue_jobs (id) WHERE status = 'PENDING';

CREATE TABLE workshop_certificates (
    registration_id BIGINT PRIMARY KEY REFERENCES registrations(id),
    workshop_id BIGINT NOT NULL REFERENCES workshops(id),
    issue_job_id BIGINT NOT NULL REFERENCES certificate_issue_jobs(id),
    verification_code UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    workshop_title VARCHAR(255) NOT NULL,
    recipient_name VARCHAR(100) NOT NULL,
    issuer VARCHAR(100) NOT NULL,
    template_version INTEGER NOT NULL,
    issued_on DATE NOT NULL,
    revoked_at TIMESTAMPTZ,
    revoked_by BIGINT REFERENCES users(id),
    revocation_reason VARCHAR(300),
    CHECK ((revoked_at IS NULL AND revoked_by IS NULL AND revocation_reason IS NULL)
        OR (revoked_at IS NOT NULL AND revoked_by IS NOT NULL AND revocation_reason IS NOT NULL))
);

CREATE INDEX idx_workshop_certificates_workshop ON workshop_certificates (workshop_id, registration_id);
ALTER TABLE workshop_feedback ENABLE ROW LEVEL SECURITY;
ALTER TABLE certificate_issue_jobs ENABLE ROW LEVEL SECURITY;
ALTER TABLE workshop_certificates ENABLE ROW LEVEL SECURITY;
