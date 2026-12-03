CREATE TABLE IF NOT EXISTS tk_business_video_upload (
    id VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    client_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    connection_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    upload_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    file_size BIGINT NOT NULL,
    media_id VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NULL,
    expires_at DATETIME NOT NULL,
    UNIQUE KEY uk_business_video_upload_owner (client_id, connection_id, upload_key),
    KEY idx_business_video_upload_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
