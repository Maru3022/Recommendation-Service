CREATE TABLE IF NOT EXISTS media_upload_receipts (
    receipt_id VARCHAR(128) PRIMARY KEY,
    owner_hash VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    object_key VARCHAR(512) NOT NULL,
    visibility VARCHAR(16) NOT NULL,
    content_type VARCHAR(128) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_media_upload_owner_key UNIQUE (owner_hash, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_media_upload_receipt_object_key
    ON media_upload_receipts (object_key);
