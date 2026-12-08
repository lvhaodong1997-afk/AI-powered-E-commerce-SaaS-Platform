CREATE TABLE IF NOT EXISTS tk_business_submission (
    id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    owner_key VARCHAR(190) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tenant_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    kind VARCHAR(24) NOT NULL,
    state VARCHAR(24) NOT NULL,
    share_id VARCHAR(256) NULL,
    join_status VARCHAR(24) NULL,
    publish_status VARCHAR(48) NULL,
    post_ids VARCHAR(2000) NULL,
    error_message VARCHAR(256) NULL,
    last_poll DATETIME NULL,
    post_id_poll_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
    tto_invite_hash CHAR(64) NULL,
    tto_campaign_id VARCHAR(32) NULL,
    tto_association_status VARCHAR(24) NULL,
    tto_anchor_status VARCHAR(24) NULL,
    tto_verified_at DATETIME NULL,
    tto_verify_due DATETIME NULL,
    tto_verify_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_business_submission_request (owner_key, request_key),
    KEY idx_business_submission_account (tenant_id, company_id, account_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS tk_business_open_connection (
    connection_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    client_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tenant_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    UNIQUE KEY uk_business_open_connection (client_id, workspace_id, account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS tk_business_open_media (
    media_id VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    connection_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    media_url VARCHAR(2048) NOT NULL,
    media_type VARCHAR(8) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_business_open_media_connection (connection_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS tk_business_open_action (
    connection_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    operation VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (connection_id, request_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS tk_business_open_brand (
    connection_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    tcm_account_id BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS tk_business_open_ready_video (
    connection_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    generation_id BIGINT NOT NULL,
    PRIMARY KEY (connection_id, generation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @tk_business_workspace_bootstrap = NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema=DATABASE() AND table_name='tk_business_open_workspace'
);
CREATE TABLE IF NOT EXISTS tk_business_open_workspace (
    client_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tenant_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    operator_id BIGINT NOT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    PRIMARY KEY (client_id, workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Preserve previously bound connections only when a workspace had one owner.
-- Operator 0 preserves existing access without enabling external OAuth.
INSERT IGNORE INTO tk_business_open_workspace (client_id, workspace_id, tenant_id, company_id, operator_id, enabled)
SELECT client_id, workspace_id, MIN(tenant_id), MIN(company_id), 0, 1
FROM tk_business_open_connection
WHERE @tk_business_workspace_bootstrap = 1 AND enabled=1
GROUP BY client_id, workspace_id
HAVING MIN(tenant_id)=MAX(tenant_id) AND MIN(company_id)=MAX(company_id);

CREATE TABLE IF NOT EXISTS tk_business_open_auth_session (
    session_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    client_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tenant_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    provider_state CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_business_open_auth_state (kind, provider_state),
    KEY idx_business_open_auth_workspace (client_id, workspace_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
