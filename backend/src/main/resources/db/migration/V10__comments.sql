-- Page and quest discussions do not advance the graph revision or enter shared undo.
CREATE TABLE page_comments (
    id uuid PRIMARY KEY,
    ordinal bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    owner_id uuid NOT NULL,
    page_id uuid NOT NULL,
    quest_id uuid,
    author_id uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    body text NOT NULL CHECK (char_length(body) BETWEEN 1 AND 2000),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (owner_id, page_id) REFERENCES owned_pages ON UPDATE CASCADE ON DELETE CASCADE
);
CREATE INDEX comments_by_page ON page_comments(owner_id, page_id, ordinal DESC);
CREATE INDEX comments_by_author ON page_comments(author_id);

-- Reading a quest thread must not dismiss unread comments on other quests.
CREATE TABLE comment_reads (
    account_id uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    comment_id uuid NOT NULL REFERENCES page_comments(id) ON DELETE CASCADE,
    PRIMARY KEY (account_id, comment_id)
);
CREATE INDEX reads_by_comment ON comment_reads(comment_id);

CREATE FUNCTION unread_comments(page_owner uuid, page_key uuid, reader uuid)
RETURNS integer LANGUAGE sql STABLE AS $$
    SELECT count(*)::integer FROM page_comments c
    WHERE c.owner_id=page_owner AND c.page_id=page_key AND c.author_id<>reader
      AND NOT EXISTS (SELECT 1 FROM comment_reads r WHERE r.account_id=reader AND r.comment_id=c.id)
$$;
