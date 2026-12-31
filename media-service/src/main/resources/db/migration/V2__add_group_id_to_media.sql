-- Images can belong to a group. NULL means a personal upload.
ALTER TABLE media ADD COLUMN group_id UUID;
