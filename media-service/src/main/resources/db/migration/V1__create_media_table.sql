-- Metadata for files stored in SeaweedFS. The file bytes live in the bucket under object_key.
CREATE TABLE media (
    id           UUID          PRIMARY KEY,
    file_name    VARCHAR(255)  NOT NULL,
    object_key   VARCHAR(1024) NOT NULL UNIQUE,
    content_type VARCHAR(255)  NOT NULL,
    file_size    BIGINT        NOT NULL CHECK (file_size >= 0),
    uploaded_by  UUID          NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);
