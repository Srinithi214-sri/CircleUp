-- Key of the JPEG thumbnail in SeaweedFS. NULL when no thumbnail could be made
-- (WebP, over 40 megapixels, unreadable, failed upload) and for images uploaded before V5.
ALTER TABLE media ADD COLUMN thumbnail_key VARCHAR(1024) UNIQUE;
