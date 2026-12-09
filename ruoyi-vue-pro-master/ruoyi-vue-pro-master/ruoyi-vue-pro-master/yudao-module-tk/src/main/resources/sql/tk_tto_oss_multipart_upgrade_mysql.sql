-- Apply before deploying the backend. Existing upload rows remain unchanged.
SET @tk_tto_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tk_upload_session' AND COLUMN_NAME = 'oss_multipart_id'), 'SELECT 1', 'ALTER TABLE `tk_upload_session` ADD COLUMN `oss_multipart_id` varchar(256) DEFAULT NULL');
PREPARE tk_tto_stmt FROM @tk_tto_ddl;
EXECUTE tk_tto_stmt;
DEALLOCATE PREPARE tk_tto_stmt;
