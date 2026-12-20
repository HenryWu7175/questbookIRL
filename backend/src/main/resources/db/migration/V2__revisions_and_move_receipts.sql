-- Existing pages and quests begin at revision zero without changing their IDs.
ALTER TABLE pages ADD COLUMN revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0);
ALTER TABLE quests ADD COLUMN revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0);

-- Retain enough of the original command to distinguish a retry from a conflicting reuse.
CREATE TABLE move_receipts (
    quest_id uuid NOT NULL REFERENCES quests(id) ON DELETE CASCADE,
    operation_id uuid NOT NULL,
    expected_version bigint NOT NULL CHECK (expected_version >= 0),
    x double precision NOT NULL,
    y double precision NOT NULL,
    PRIMARY KEY (quest_id, operation_id)
);
