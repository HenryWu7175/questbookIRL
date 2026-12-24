-- Runtime may edit account-owned graphs. Sandbox quests and schema changes stay restricted.
GRANT SELECT (revision) ON pages TO questbook_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON owned_pages TO questbook_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON page_library TO questbook_runtime;
GRANT SELECT ON page_access TO questbook_runtime;
GRANT SELECT, INSERT, DELETE ON quest_completions TO questbook_runtime;
GRANT SELECT, INSERT ON page_activity TO questbook_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON page_links, page_invites TO questbook_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON accounts, factors, login_codes, account_sessions TO questbook_runtime;
GRANT SELECT, INSERT, UPDATE (inverse) ON page_operations TO questbook_runtime;
GRANT SELECT, INSERT, DELETE ON page_comments TO questbook_runtime;
GRANT SELECT, INSERT ON comment_reads TO questbook_runtime;
