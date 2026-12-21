-- Capabilities belong to the granting owner. Transfers explicitly cancel them.
CREATE TABLE page_invites (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    page_id uuid NOT NULL,
    email varchar(254) NOT NULL,
    role text NOT NULL CHECK(role IN ('EDITOR','COMMENTER','VIEWER')),
    expires_at timestamptz NOT NULL DEFAULT now() + interval '14 days',
    UNIQUE(owner_id,page_id,email),
    FOREIGN KEY(owner_id,page_id) REFERENCES owned_pages ON DELETE CASCADE
);
CREATE INDEX invite_inbox ON page_invites(email,expires_at);

CREATE TABLE page_links (
    owner_id uuid NOT NULL,
    page_id uuid NOT NULL,
    digest text UNIQUE NOT NULL,
    role text NOT NULL CHECK(role IN ('EDITOR','COMMENTER','VIEWER')),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY(owner_id,page_id),
    FOREIGN KEY(owner_id,page_id) REFERENCES owned_pages ON DELETE CASCADE
);
