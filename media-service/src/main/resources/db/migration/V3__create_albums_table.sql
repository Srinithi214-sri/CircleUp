-- Shared albums: named collections of images inside a group.
CREATE TABLE albums (
    id         UUID         PRIMARY KEY,
    name       VARCHAR(100) NOT NULL CHECK (length(btrim(name)) > 0),
    group_id   UUID         NOT NULL,
    created_by UUID         NOT NULL,
    created_at TIMESTAMP    NOT NULL DEFAULT now()
);

-- Lists a group's albums, newest first
CREATE INDEX idx_albums_group_id_created_at ON albums (group_id, created_at DESC);
