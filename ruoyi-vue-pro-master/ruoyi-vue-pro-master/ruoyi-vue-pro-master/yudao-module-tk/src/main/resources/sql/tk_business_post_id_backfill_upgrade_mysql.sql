SET @column_exists := (
    SELECT COUNT(1) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'tk_business_submission' AND column_name = 'post_id_poll_attempts'
);
SET @sql := IF(@column_exists = 0,
    'ALTER TABLE `tk_business_submission` ADD COLUMN `post_id_poll_attempts` TINYINT UNSIGNED NOT NULL DEFAULT 0',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
