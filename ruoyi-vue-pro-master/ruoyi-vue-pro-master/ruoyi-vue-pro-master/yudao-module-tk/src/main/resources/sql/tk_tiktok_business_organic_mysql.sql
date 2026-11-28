-- TikTok API for Business (Organic) authorization stores and credential slots.
-- Repo script only. Do not run against production or any live database from this change set.
-- Does not modify existing TIKTOK Content Posting keys (client-key, client-secret, redirect-uri,
-- default-scopes, verified-pull-domain, token-secret).
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS tk_tiktok_business_account (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_id bigint NOT NULL DEFAULT 0,
  company_id bigint NOT NULL,
  open_id varchar(128) NOT NULL,
  display_name varchar(128) DEFAULT NULL,
  username varchar(128) DEFAULT NULL,
  avatar_url varchar(512) DEFAULT NULL,
  scopes varchar(1024) DEFAULT NULL,
  access_token_cipher varchar(3000) DEFAULT NULL,
  refresh_token_cipher varchar(3000) DEFAULT NULL,
  access_token_expire_time datetime DEFAULT NULL,
  refresh_token_expire_time datetime DEFAULT NULL,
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
  active_open_id varchar(128) GENERATED ALWAYS AS (IF(`deleted` = b'0', `open_id`, NULL)) STORED,
  PRIMARY KEY (id),
  UNIQUE KEY uk_tk_tiktok_biz_account_open_id (tenant_id, active_open_id),
  KEY idx_tk_tiktok_biz_account_company (tenant_id, company_id),
  KEY idx_tk_tiktok_biz_account_token (tenant_id, auth_status, token_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='TikTok API for Business Organic accounts';

CREATE TABLE IF NOT EXISTS tk_tiktok_business_auth_session (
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
  UNIQUE KEY uk_tk_tiktok_biz_auth_state (tenant_id, state, deleted),
  KEY idx_tk_tiktok_biz_auth_company (tenant_id, company_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='TikTok API for Business Organic auth sessions';

-- Empty credential slots for TikTok API for Business (Organic). Fill in admin later.
-- ON DUPLICATE KEY does not overwrite existing config_value.
INSERT INTO tk_api_key_config (tenant_id, provider, config_key, config_value, remark, status)
VALUES
  (1, 'TIKTOK_BUSINESS', 'client-id', '', 'TikTok API for Business (Organic) App ID / client_id。来自商务开发者后台，勿与 Content Posting 的 TIKTOK/client-key 混用', 0),
  (1, 'TIKTOK_BUSINESS', 'client-secret', '', 'TikTok API for Business (Organic) App Secret。留空待填写，勿覆盖 TIKTOK/client-secret', 0),
  (1, 'TIKTOK_BUSINESS', 'redirect-uri', '', '商务发布授权回调地址，必须与商务开发者后台当前激活的 TikTok account holder redirect URL 完全一致，例如 https://{host}/admin-api/tk/tiktok-business-auth/callback', 0),
  (1, 'TIKTOK_BUSINESS', 'authorize-url', '', '商务开发者后台 My Apps > App Detail > Basic Information 中的 TikTok account holder authorization URL。必须粘贴官方生成地址，禁止用 Content Posting 的 www.tiktok.com/v2/auth/authorize/ 代替', 0),
  (1, 'TIKTOK_BUSINESS', 'default-scopes', 'user.info.basic,user.info.username,user.info.profile,user.info.stats,video.publish,video.upload', '商务 Organic 期望权限说明；实际授权范围以官方授权页与换票响应为准', 0),
  (1, 'TIKTOK_BUSINESS', 'url-property-domain', 'https://tkpublish.fnn.net.cn', 'Business URL property 待验证的发布域名（bucket tk-video-create）。与 Content Posting 的 TIKTOK/verified-pull-domain 分开配置，不要互相覆盖', 0),
  (1, 'TIKTOK_BUSINESS', 'url-property-oss-origin', 'tk-video-create.oss-cn-beijing.aliyuncs.com', '同时被识别的 OSS 源站，仅作 URL property 说明，不替代 Content Posting verified-pull-domain', 0),
  (1, 'TIKTOK_BUSINESS', 'token-secret', '', '商务 Organic Token AES-GCM 密钥，与 TIKTOK/token-secret 分开。生产环境必须单独填写', 0),
  (1, 'TIKTOK_TTO_TCM', 'tto-tcm-account-id', '', '品牌侧 TikTok One Creator Marketplace 账户 ID。用于调用 /tto/tcm/campaign/ 拉取官方邀请链接，不是 Organic 达人 open_id', 0),
  (1, 'TIKTOK_TTO_TCM', 'access-token', '', '可选：TTO Creator Marketplace 账户授权得到的 Access-Token（见 /tto/oauth2/tcm/）。与 Organic tt_user token 以及广告 Marketing token 都不是同一类。留空也可在比对接口临时传入或粘贴 API 响应', 0)
ON DUPLICATE KEY UPDATE
  remark = VALUES(remark);
