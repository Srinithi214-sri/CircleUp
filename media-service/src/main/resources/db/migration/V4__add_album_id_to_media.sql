-- An image can be in one album. Deleting an album keeps its images: they stay in the group.
ALTER TABLE media ADD COLUMN album_id UUID REFERENCES albums (id) ON DELETE SET NULL;

CREATE INDEX idx_media_album_id ON media (album_id);
