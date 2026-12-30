-- Favorites (bookmarks): a user's own saved media. Only a reference is stored, never a copy of the file.
-- Deleting the media removes its favorites. Not tied to images, so videos need no change here.
CREATE TABLE media_favorites (
    user_id    UUID        NOT NULL,
    media_id   UUID        NOT NULL REFERENCES media (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, media_id)
);

-- Lists a user's favorites, newest first
CREATE INDEX idx_media_favorites_user_id_created_at ON media_favorites (user_id, created_at DESC);

-- Deleting a media row looks up its favorites for the cascade
CREATE INDEX idx_media_favorites_media_id ON media_favorites (media_id);
