SET @columns = (
    SELECT GROUP_CONCAT(CONCAT('ADD COLUMN ', col, ' ', declaration) ORDER BY ordinal SEPARATOR ', ')
    FROM (
        SELECT 1 ordinal, 'tto_invite_hash' col, 'CHAR(64) NULL' declaration
        UNION ALL SELECT 2, 'tto_campaign_id', 'VARCHAR(32) NULL'
        UNION ALL SELECT 3, 'tto_association_status', 'VARCHAR(24) NULL'
        UNION ALL SELECT 4, 'tto_anchor_status', 'VARCHAR(24) NULL'
        UNION ALL SELECT 5, 'tto_verified_at', 'DATETIME NULL'
        UNION ALL SELECT 6, 'tto_verify_due', 'DATETIME NULL'
        UNION ALL SELECT 7, 'tto_verify_attempts', 'TINYINT UNSIGNED NOT NULL DEFAULT 0'
    ) required_columns
    WHERE NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'tk_business_submission' AND column_name = col
    )
);
SET @sql = IF(@columns IS NULL, 'SELECT 1', CONCAT('ALTER TABLE tk_business_submission ', @columns));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
