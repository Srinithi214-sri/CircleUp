-- Each user's own UPI QR image, for others in their groups to pay them. At most one per user: a new
-- upload replaces it. The bytes live in the bucket under object_key (upi-qr/<UUID>.<ext>).
-- Kept apart from the media table on purpose, so QR codes never appear in photo lists, albums or favorites.
CREATE TABLE upi_qr_codes (
    owner_id     UUID          PRIMARY KEY,
    object_key   VARCHAR(1024) NOT NULL UNIQUE,
    content_type VARCHAR(255)  NOT NULL,
    file_size    BIGINT        NOT NULL CHECK (file_size >= 0),
    version      BIGINT        NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);
