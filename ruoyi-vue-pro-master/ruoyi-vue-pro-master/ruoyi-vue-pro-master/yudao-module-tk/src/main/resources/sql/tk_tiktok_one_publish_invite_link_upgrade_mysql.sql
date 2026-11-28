-- Additive, repeat-safe columns for official TikTok One invite links on existing tk_tiktok_one_publish tables.
-- Repo script only. Do not run against production or any live database from this change set.
SET NAMES utf8mb4;

SET @tto_sql=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tk_tiktok_one_publish' AND column_name='official_invite_link')=0, 'ALTER TABLE tk_tiktok_one_publish ADD COLUMN official_invite_link varchar(2048) DEFAULT NULL', 'SELECT 1');
PREPARE tto_stmt FROM @tto_sql;
EXECUTE tto_stmt;
DEALLOCATE PREPARE tto_stmt;

SET @tto_sql=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tk_tiktok_one_publish' AND column_name='campaign_id')=0, 'ALTER TABLE tk_tiktok_one_publish ADD COLUMN campaign_id varchar(64) DEFAULT NULL', 'SELECT 1');
PREPARE tto_stmt FROM @tto_sql;
EXECUTE tto_stmt;
DEALLOCATE PREPARE tto_stmt;

SET @tto_sql=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tk_tiktok_one_publish' AND column_name='partner_campaign_id')=0, 'ALTER TABLE tk_tiktok_one_publish ADD COLUMN partner_campaign_id varchar(64) DEFAULT NULL', 'SELECT 1');
PREPARE tto_stmt FROM @tto_sql;
EXECUTE tto_stmt;
DEALLOCATE PREPARE tto_stmt;

SET @tto_sql=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tk_tiktok_one_publish' AND column_name='invite_link_source')=0, 'ALTER TABLE tk_tiktok_one_publish ADD COLUMN invite_link_source varchar(32) DEFAULT NULL', 'SELECT 1');
PREPARE tto_stmt FROM @tto_sql;
EXECUTE tto_stmt;
DEALLOCATE PREPARE tto_stmt;
