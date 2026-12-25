CREATE TABLE IF NOT EXISTS tk_youtube_comment_action (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  company_id BIGINT NOT NULL,
  creator VARCHAR(64) NOT NULL,
  detail_id BIGINT NOT NULL,
  request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  action_type VARCHAR(16) NOT NULL,
  outcome VARCHAR(24) NOT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_yt_comment_request (tenant_id,company_id,creator,detail_id,request_id),
  KEY idx_yt_comment_detail (tenant_id,company_id,creator,detail_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='YouTube comment action receipts without comment content';
