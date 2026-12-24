-- Account XP is independent of local profiles and survives membership or page removal.
ALTER TABLE accounts ADD COLUMN cloud_xp bigint NOT NULL DEFAULT 0 CHECK (cloud_xp >= 0);

CREATE TABLE quest_completions (
    owner_id uuid NOT NULL,
    page_id uuid NOT NULL,
    quest_id uuid NOT NULL,
    actor_id uuid REFERENCES accounts(id) ON DELETE SET NULL,
    PRIMARY KEY(owner_id,page_id,quest_id),
    FOREIGN KEY(owner_id,page_id) REFERENCES owned_pages ON UPDATE CASCADE ON DELETE CASCADE
);

CREATE TABLE page_activity (
    event_id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    page_id uuid NOT NULL,
    revision bigint NOT NULL CHECK(revision > 0),
    actor_id uuid REFERENCES accounts(id) ON DELETE SET NULL,
    action text NOT NULL CHECK(action IN ('COMPLETE','REOPEN','CHECK','UNCHECK','CLAIM','ASSIGN','UNASSIGN')),
    quest_id uuid NOT NULL,
    target_id uuid,
    xp integer NOT NULL CHECK(xp >= 0),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(owner_id,page_id) REFERENCES owned_pages ON UPDATE CASCADE ON DELETE CASCADE
);
CREATE INDEX recent_activity ON page_activity(owner_id,page_id,revision DESC,occurred_at DESC);
CREATE UNIQUE INDEX one_claim_per_reward ON page_activity(owner_id,page_id,target_id)
    WHERE action='CLAIM';
