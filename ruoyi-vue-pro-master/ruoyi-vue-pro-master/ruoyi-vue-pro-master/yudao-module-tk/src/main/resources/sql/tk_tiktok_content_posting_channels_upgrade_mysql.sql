-- Apply before deploying the application. Defaults preserve all legacy grants and tasks.
SET @schema_name = DATABASE();
SET @sql = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=@schema_name AND table_name='tk_tiktok_account' AND column_name='channel_id'), 'SELECT 1',
  'ALTER TABLE tk_tiktok_account ADD channel_id CHAR(1) NOT NULL DEFAULT ''A'', ADD union_id VARCHAR(128) NULL, DROP INDEX uk_tk_tiktok_account_active_open_id, ADD UNIQUE KEY uk_tk_tiktok_account_active_channel_open_id (tenant_id, channel_id, active_open_id), ADD KEY idx_tk_tiktok_account_union (tenant_id, union_id)');
PREPARE channel_ddl FROM @sql; EXECUTE channel_ddl; DEALLOCATE PREPARE channel_ddl;

SET @sql = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=@schema_name AND table_name='tk_tiktok_auth_session' AND column_name='channel_id'), 'SELECT 1',
  'ALTER TABLE tk_tiktok_auth_session ADD channel_id CHAR(1) NOT NULL DEFAULT ''A'', ADD reauthorize_account_id BIGINT NULL');
PREPARE channel_ddl FROM @sql; EXECUTE channel_ddl; DEALLOCATE PREPARE channel_ddl;

SET @sql = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=@schema_name AND table_name='tk_tiktok_publish_detail' AND column_name='channel_id'), 'SELECT 1',
  'ALTER TABLE tk_tiktok_publish_detail ADD channel_id CHAR(1) NOT NULL DEFAULT ''A'', ADD KEY idx_tk_tiktok_detail_channel_publish (channel_id, publish_id)');
PREPARE channel_ddl FROM @sql; EXECUTE channel_ddl; DEALLOCATE PREPARE channel_ddl;

SET @sql = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=@schema_name AND table_name='tk_open_tiktok_auth_session' AND column_name='channel_id'), 'SELECT 1',
  'ALTER TABLE tk_open_tiktok_auth_session ADD channel_id CHAR(1) NOT NULL DEFAULT ''A''');
PREPARE channel_ddl FROM @sql; EXECUTE channel_ddl; DEALLOCATE PREPARE channel_ddl;

SET @sql = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=@schema_name AND table_name='tk_open_tiktok_connection' AND column_name='channel_id'), 'SELECT 1',
  'ALTER TABLE tk_open_tiktok_connection ADD channel_id CHAR(1) NOT NULL DEFAULT ''A''');
PREPARE channel_ddl FROM @sql; EXECUTE channel_ddl; DEALLOCATE PREPARE channel_ddl;

SET @sql = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=@schema_name AND table_name='tk_open_tiktok_publish_detail' AND column_name='channel_id'), 'SELECT 1',
  'ALTER TABLE tk_open_tiktok_publish_detail ADD channel_id CHAR(1) NOT NULL DEFAULT ''A'', ADD KEY idx_tk_open_detail_channel_publish (channel_id, publish_id)');
PREPARE channel_ddl FROM @sql; EXECUTE channel_ddl; DEALLOCATE PREPARE channel_ddl;

SET @sql = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=@schema_name AND table_name='tk_tiktok_webhook_event' AND column_name='channel_id'), 'SELECT 1',
  'ALTER TABLE tk_tiktok_webhook_event ADD channel_id CHAR(1) NOT NULL DEFAULT ''A''');
PREPARE channel_ddl FROM @sql; EXECUTE channel_ddl; DEALLOCATE PREPARE channel_ddl;
