-- Brand TCM authorization stores, official campaign attach-at-publish tasks,
-- and extra TIKTOK_TTO_TCM credential slots.
-- Repo script only. Do not run against production or any live database from this change set.
-- Does not modify existing TIKTOK Content Posting keys or TIKTOK_BUSINESS Organic keys.
-- Repeat-safe: CREATE TABLE IF NOT EXISTS, INSERT ... ON DUPLICATE KEY UPDATE remark only.
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS tk_tiktok_tto_tcm_account (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_id bigint NOT NULL DEFAULT 0,
  company_id bigint NOT NULL,
  tto_tcm_account_id varchar(128) NOT NULL,
  tto_tcm_account_ids varchar(2000) DEFAULT NULL,
  advertiser_ids varchar(2000) DEFAULT NULL,
  display_name varchar(128) DEFAULT NULL,
  scopes varchar(1024) DEFAULT NULL,
  access_token_cipher varchar(4000) DEFAULT NULL,
  token_status varchar(32) NOT NULL DEFAULT 'INVALID',
  auth_status varchar(32) NOT NULL DEFAULT 'UNAUTHORIZED',
  last_auth_time datetime DEFAULT NULL,
  fail_reason varchar(512) DEFAULT NULL,
  status tinyint NOT NULL DEFAULT 0,
  creator varchar(64) NOT NULL DEFAULT '',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater varchar(64) NOT NULL DEFAULT '',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted bit(1) NOT NULL DEFAULT b'0',
  active_tto_tcm_account_id varchar(128) GENERATED ALWAYS AS (IF(`deleted` = b'0', `tto_tcm_account_id`, NULL)) STORED,
  PRIMARY KEY (id),
  UNIQUE KEY uk_tk_tto_tcm_account_id (tenant_id, active_tto_tcm_account_id),
  KEY idx_tk_tto_tcm_account_company (tenant_id, company_id),
  KEY idx_tk_tto_tcm_account_auth (tenant_id, auth_status, token_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='TikTok One Creator Marketplace (brand TCM) accounts';

CREATE TABLE IF NOT EXISTS tk_tiktok_tto_tcm_auth_session (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_id bigint NOT NULL DEFAULT 0,
  company_id bigint NOT NULL,
  user_id bigint DEFAULT NULL,
  auth_type varchar(32) NOT NULL DEFAULT 'REDIRECT',
  state varchar(128) NOT NULL,
  authorize_url varchar(2000) DEFAULT NULL,
  status varchar(32) NOT NULL,
  fail_reason varchar(512) DEFAULT NULL,
  expire_time datetime NOT NULL,
  creator varchar(64) NOT NULL DEFAULT '',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater varchar(64) NOT NULL DEFAULT '',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (id),
  UNIQUE KEY uk_tk_tto_tcm_auth_state (tenant_id, state, deleted),
  KEY idx_tk_tto_tcm_auth_company (tenant_id, company_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Brand TCM authorization sessions';

CREATE TABLE IF NOT EXISTS tk_tiktok_one_campaign_join (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_id bigint NOT NULL DEFAULT 0,
  company_id bigint NOT NULL,
  business_account_id bigint NOT NULL,
  open_id varchar(128) NOT NULL,
  official_invite_link varchar(1024) NOT NULL,
  campaign_id varchar(64) DEFAULT NULL,
  join_status varchar(32) NOT NULL DEFAULT 'PENDING',
  tiktok_request_id varchar(128) DEFAULT NULL,
  fail_reason varchar(1024) DEFAULT NULL,
  joined_time datetime DEFAULT NULL,
  creator varchar(64) NOT NULL DEFAULT '',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater varchar(64) NOT NULL DEFAULT '',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (id),
  KEY idx_tk_one_join_account (tenant_id, business_account_id, join_status),
  KEY idx_tk_one_join_open (tenant_id, open_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Creator join records for TTO campaigns';

CREATE TABLE IF NOT EXISTS tk_tiktok_one_attach_publish (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_id bigint NOT NULL DEFAULT 0,
  company_id bigint NOT NULL,
  one_publish_id bigint DEFAULT NULL,
  business_account_id bigint NOT NULL,
  open_id varchar(128) NOT NULL,
  official_invite_link varchar(1024) NOT NULL,
  campaign_id varchar(64) DEFAULT NULL,
  video_url varchar(2048) NOT NULL,
  caption varchar(2048) DEFAULT NULL,
  privacy_level varchar(64) DEFAULT NULL,
  share_id varchar(128) DEFAULT NULL,
  post_ids varchar(1024) DEFAULT NULL,
  attach_status varchar(32) NOT NULL DEFAULT 'PENDING',
  join_status varchar(32) DEFAULT NULL,
  publish_status varchar(32) DEFAULT NULL,
  token_info_scopes varchar(1024) DEFAULT NULL,
  fail_reason varchar(1024) DEFAULT NULL,
  last_poll_time datetime DEFAULT NULL,
  published_time datetime DEFAULT NULL,
  watch_now_verified tinyint NOT NULL DEFAULT 0,
  creator varchar(64) NOT NULL DEFAULT '',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater varchar(64) NOT NULL DEFAULT '',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (id),
  KEY idx_tk_one_attach_company (tenant_id, company_id),
  KEY idx_tk_one_attach_account_time (tenant_id, business_account_id, create_time),
  KEY idx_tk_one_attach_one (tenant_id, one_publish_id),
  KEY idx_tk_one_attach_status (tenant_id, attach_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Business Organic attach-at-publish tasks';

-- Empty / documented credential slots. ON DUPLICATE KEY does not overwrite config_value.
INSERT INTO tk_api_key_config (tenant_id, provider, config_key, config_value, remark, status)
VALUES
  (1, 'TIKTOK_TTO_TCM', 'app-id', '', '品牌 TCM 授权用的开发者 App ID（oauth2/access_token 的 app_id）。与 TIKTOK/client-key、TIKTOK_BUSINESS/client-id 分开填写，审核通过后再填，禁止编造', 0),
  (1, 'TIKTOK_TTO_TCM', 'secret', '', '品牌 TCM 授权用的开发者 Secret。与 TIKTOK/client-secret、TIKTOK_BUSINESS/client-secret 分开填写，勿写入生产密钥到仓库', 0),
  (1, 'TIKTOK_TTO_TCM', 'redirect-uri', 'https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-tto-tcm-auth/callback', '已在商务开发者后台登记的 Advertiser redirect URL，必须完全一致：无末尾斜杠', 0),
  (1, 'TIKTOK_TTO_TCM', 'authorize-url', '', '商务开发者后台 My Apps > App Detail > Basic Information 中的 Advertiser authorization URL。必须粘贴官方生成地址，禁止用 Symphony v2.0 或 Content Posting authorize URL 代替', 0),
  (1, 'TIKTOK_TTO_TCM', 'token-secret', '', '品牌 TCM Access-Token 的 AES-GCM 密钥，禁止复用 TIKTOK/token-secret 或 TIKTOK_BUSINESS/token-secret', 0),
  (1, 'TIKTOK_TTO_TCM', 'tto-tcm-account-id', '', '品牌侧 TikTok One Creator Marketplace 账户 ID。授权成功后也可从 tk_tiktok_tto_tcm_account 读取。用于 /tto/tcm/campaign/ 与 /tto/oauth2/tcm/', 0),
  (1, 'TIKTOK_TTO_TCM', 'access-token', '', '可选手工粘贴的 TCM Access-Token（长期 token，来自 /oauth2/access_token/ + /tto/oauth2/tcm/）。正式路径请走品牌 TCM 授权并写入独立账号表，不要把 Organic tt_user token 填到这里', 0)
ON DUPLICATE KEY UPDATE
  remark = VALUES(remark);
