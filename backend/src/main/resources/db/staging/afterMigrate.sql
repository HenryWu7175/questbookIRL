-- Runtime may edit account-owned graphs. Sandbox quests and schema changes stay restricted.
GRANT SELECT (revision) ON pages TO questbook_runtime;
GRANT SELECT, INSERT, UPDATE ON owned_pages TO questbook_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON accounts, factors, login_codes, account_sessions TO questbook_runtime;
