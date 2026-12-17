-- A provider subject is stable across changes to the verified email address.
CREATE TABLE accounts (
    id UUID PRIMARY KEY,
    issuer TEXT NOT NULL,
    subject VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (issuer, subject)
);
