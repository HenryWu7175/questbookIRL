CREATE TABLE pages (
    id uuid PRIMARY KEY,
    name varchar(150) NOT NULL CHECK (btrim(name) <> ''),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE quests (
    id uuid PRIMARY KEY,
    page_id uuid NOT NULL REFERENCES pages(id) ON DELETE CASCADE,
    name varchar(150) NOT NULL CHECK (btrim(name) <> ''),
    description varchar(10000) NOT NULL DEFAULT '',
    x double precision NOT NULL CHECK (x > '-Infinity' AND x < 'Infinity'),
    y double precision NOT NULL CHECK (y > '-Infinity' AND y < 'Infinity'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX quests_by_page ON quests(page_id, created_at, id);
