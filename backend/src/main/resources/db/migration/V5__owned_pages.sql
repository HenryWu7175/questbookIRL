-- Private copies use stable source UUIDs scoped to the authenticated owner.
-- The graph and its entity versions commit together, including ordered edges and assignments.
CREATE TABLE owned_pages (
    owner_id uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    page_id uuid NOT NULL,
    revision bigint NOT NULL CHECK (revision > 0),
    graph jsonb NOT NULL CHECK (jsonb_typeof(graph) = 'object' AND graph->>'id' = page_id::text),
    entity_revisions jsonb NOT NULL CHECK (jsonb_typeof(entity_revisions) = 'object'),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_id, page_id)
);
