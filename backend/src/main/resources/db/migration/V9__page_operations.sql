-- Keep small retry receipts for the page lifetime. Only recent edits keep inverse payloads.
CREATE TABLE page_operations (
    owner_id uuid NOT NULL,
    page_id uuid NOT NULL,
    revision bigint NOT NULL,
    operation_id uuid NOT NULL,
    actor_id uuid REFERENCES accounts(id) ON DELETE SET NULL,
    request_digest text NOT NULL,
    action text NOT NULL,
    inverse_of uuid,
    inverse jsonb,
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(owner_id, page_id, revision),
    UNIQUE(owner_id, page_id, operation_id),
    UNIQUE(owner_id, page_id, inverse_of),
    FOREIGN KEY(owner_id, page_id) REFERENCES owned_pages ON UPDATE CASCADE ON DELETE CASCADE
);
