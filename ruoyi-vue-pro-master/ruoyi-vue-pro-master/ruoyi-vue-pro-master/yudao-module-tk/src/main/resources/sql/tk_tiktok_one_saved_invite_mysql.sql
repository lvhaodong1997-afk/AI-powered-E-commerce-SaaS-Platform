CREATE TABLE IF NOT EXISTS tk_tiktok_one_saved_invite (
  id char(36) NOT NULL,
  tenant_id bigint NOT NULL,
  company_id bigint NOT NULL,
  user_id bigint NOT NULL,
  invite_link varchar(1024) NOT NULL,
  link_hash char(64) NOT NULL,
  remark varchar(200) NOT NULL DEFAULT '',
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_tk_one_saved_invite (tenant_id, company_id, user_id, link_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
