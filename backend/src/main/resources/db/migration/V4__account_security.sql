ALTER TABLE accounts ADD COLUMN display_name varchar(150), ADD COLUMN avatar varchar(20) NOT NULL DEFAULT 'USER';

-- Provisioning is separate so an unconfirmed login cannot create an application account.
CREATE TABLE factors (
    issuer text NOT NULL,
    subject text NOT NULL,
    ciphertext bytea,
    pending bytea,
    pending_login text,
    pending_until timestamptz,
    last_step bigint NOT NULL DEFAULT -1,
    failures int NOT NULL DEFAULT 0,
    retry_at timestamptz,
    activated_at timestamptz,
    PRIMARY KEY (issuer, subject)
);
CREATE TABLE login_codes (
    digest text PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES accounts ON DELETE CASCADE,
    challenge text NOT NULL,
    email text NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT now() + interval '60 seconds'
);
CREATE TABLE account_sessions (
    id uuid PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES accounts ON DELETE CASCADE,
    digest text NOT NULL UNIQUE,
    email text NOT NULL,
    device varchar(64) NOT NULL,
    intent text,
    intent_digest text,
    intent_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL DEFAULT now() + interval '8 hours'
);
CREATE INDEX active_sessions ON account_sessions(account_id,expires_at);
