-- Keep the V5 owner and source UUID as the page key. Each account can address
-- at most one copy of a given source UUID. Independent private copies remain valid.
CREATE TABLE page_library (
    account_id uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    owner_id uuid NOT NULL,
    page_id uuid NOT NULL,
    member_role text NOT NULL CHECK (member_role IN ('EDITOR','COMMENTER','VIEWER')),
    pinned boolean NOT NULL DEFAULT false,
    position integer NOT NULL DEFAULT 0 CHECK (position >= 0),
    PRIMARY KEY (account_id, page_id),
    FOREIGN KEY (owner_id, page_id) REFERENCES owned_pages(owner_id, page_id)
        ON UPDATE CASCADE ON DELETE CASCADE
);
CREATE INDEX page_library_roster ON page_library(owner_id, page_id);

-- Ownership has one source of truth. The owner's member role is the fallback
-- used after transfer. Creating a page also creates its owner's library entry,
-- including inserts by an older application revision during a rollout.
INSERT INTO page_library(account_id,owner_id,page_id,member_role)
SELECT owner_id,owner_id,page_id,'EDITOR' FROM owned_pages;

CREATE FUNCTION add_owner_to_library() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO page_library(account_id,owner_id,page_id,member_role)
    VALUES (NEW.owner_id,NEW.owner_id,NEW.page_id,'EDITOR');
    RETURN NEW;
END;
$$;
CREATE TRIGGER page_created AFTER INSERT ON owned_pages
    FOR EACH ROW EXECUTE FUNCTION add_owner_to_library();

CREATE VIEW page_access AS
SELECT account_id,owner_id,page_id,pinned,position,
       CASE WHEN account_id=owner_id THEN 'OWNER' ELSE member_role END AS role
FROM page_library;

-- Revocation includes account deletion via cascade. Clear obsolete assignments and
-- invalidate outstanding drafts in the same transaction, even for an empty page.
CREATE FUNCTION remove_page_access() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    updated_graph jsonb;
    versions jsonb;
    quest record;
    next_revision bigint;
BEGIN
    IF OLD.account_id = OLD.owner_id THEN RETURN NULL; END IF;
    SELECT graph,entity_revisions,revision+1 INTO updated_graph,versions,next_revision
      FROM owned_pages WHERE owner_id=OLD.owner_id AND page_id=OLD.page_id FOR UPDATE;
    IF NOT FOUND THEN RETURN NULL; END IF;
    FOR quest IN SELECT node,ord FROM jsonb_array_elements(updated_graph->'quests')
          WITH ORDINALITY AS q(node,ord) WHERE node->>'assignedTo'=OLD.account_id::text
    LOOP
        updated_graph := jsonb_set(updated_graph, ARRAY['quests',(quest.ord-1)::text,'assignedTo'], 'null'::jsonb);
        versions := versions || jsonb_build_object(quest.node->>'id',next_revision);
    END LOOP;
    UPDATE owned_pages SET graph=updated_graph,revision=next_revision,updated_at=now(),
        entity_revisions=versions || jsonb_build_object(page_id::text,next_revision)
        WHERE owner_id=OLD.owner_id AND page_id=OLD.page_id;
    RETURN NULL;
END;
$$;
CREATE TRIGGER member_removed AFTER DELETE ON page_library
    FOR EACH ROW EXECUTE FUNCTION remove_page_access();
CREATE TRIGGER editor_demoted AFTER UPDATE OF member_role ON page_library
    FOR EACH ROW WHEN (OLD.member_role='EDITOR' AND NEW.member_role<>'EDITOR')
    EXECUTE FUNCTION remove_page_access();
