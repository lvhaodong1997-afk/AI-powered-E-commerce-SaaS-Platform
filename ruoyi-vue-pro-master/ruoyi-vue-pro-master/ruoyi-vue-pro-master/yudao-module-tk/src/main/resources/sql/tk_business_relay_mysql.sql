-- Relay rows reuse the existing account stores with negative internal IDs derived
-- from the immutable API client PK; no customer tenant or workspace is provisioned.
CREATE TABLE IF NOT EXISTS tk_business_relay_brand (
    connection_id VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    client_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    partition_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    UNIQUE KEY uk_business_relay_brand (client_id,partition_id,account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS tk_business_relay_auth_result (
    session_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    connection_id VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
