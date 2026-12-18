CREATE TABLE IF NOT EXISTS sms_records (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    bank_name VARCHAR(64) NOT NULL,
    account_tail VARCHAR(16) NOT NULL,
    account_no VARCHAR(64) NOT NULL DEFAULT '',
    bank_id VARCHAR(64) NOT NULL DEFAULT '',
    sub_id VARCHAR(64) NOT NULL DEFAULT '',
    direction VARCHAR(8) NOT NULL,
    amount DECIMAL(18, 2) NOT NULL,
    balance DECIMAL(18, 2) NOT NULL,
    tx_date DATE NOT NULL,
    description VARCHAR(255) NOT NULL DEFAULT '',
    source VARCHAR(32) NOT NULL DEFAULT 'sms',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (direction IN ('in', 'out'))
);
CREATE INDEX idx_tx_date ON sms_records (tx_date);
CREATE INDEX idx_account_tail ON sms_records (account_tail);
CREATE INDEX idx_sub_id ON sms_records (sub_id);
CREATE INDEX idx_bank_id ON sms_records (bank_id);
CREATE INDEX idx_sms_bank_date_id ON sms_records (bank_name, tx_date, id);
CREATE INDEX idx_sms_tail_date_id ON sms_records (account_tail, tx_date, id);
CREATE INDEX idx_sms_bankid_date_id ON sms_records (bank_id, tx_date, id);
CREATE INDEX idx_sms_tail_id ON sms_records (account_tail, id);
CREATE INDEX idx_sms_direction_date ON sms_records (direction, tx_date);
CREATE UNIQUE INDEX uq_sms_dedup ON sms_records (account_tail, tx_date, direction, amount, balance);

CREATE TABLE IF NOT EXISTS accounts (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    company_full VARCHAR(128) NOT NULL,
    company_short VARCHAR(64) NOT NULL,
    bank_name VARCHAR(64) NOT NULL,
    tail VARCHAR(16) DEFAULT NULL,
    remark VARCHAR(32) DEFAULT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_company_short ON accounts (company_short);
CREATE INDEX idx_bank_name ON accounts (bank_name);
CREATE INDEX idx_tail ON accounts (tail);
CREATE INDEX idx_accounts_bank_tail ON accounts (bank_name, tail);
CREATE INDEX idx_accounts_company_bank_tail ON accounts (company_short, bank_name, tail);
CREATE UNIQUE INDEX uq_accounts ON accounts (company_full, company_short, bank_name, tail);

CREATE TABLE IF NOT EXISTS sms_monitor_events (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    status VARCHAR(32) NOT NULL,
    message VARCHAR(255) NOT NULL DEFAULT '',
    preview VARCHAR(255) NOT NULL DEFAULT '',
    original_sms LONGTEXT,
    sender VARCHAR(64) NOT NULL DEFAULT '',
    bank VARCHAR(64) NOT NULL DEFAULT '',
    tail VARCHAR(16) NOT NULL DEFAULT '',
    direction VARCHAR(8) NOT NULL DEFAULT '',
    amount DECIMAL(18, 2) NULL,
    balance DECIMAL(18, 2) NULL,
    tx_date DATE NULL,
    rule VARCHAR(255) NOT NULL DEFAULT '',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    cleared_at DATETIME NULL DEFAULT NULL
);
CREATE INDEX idx_sms_monitor_events_status_created ON sms_monitor_events (status, created_at);
CREATE INDEX idx_sms_monitor_events_cleared_created ON sms_monitor_events (cleared_at, created_at);

CREATE TABLE IF NOT EXISTS sms_template_rule (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    sender_keyword VARCHAR(64) NOT NULL DEFAULT '',
    pattern_text TEXT NOT NULL,
    groups_json JSON NOT NULL,
    is_enabled TINYINT(1) NOT NULL DEFAULT 1,
    sort_order INT NOT NULL DEFAULT 100,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX uq_sms_template_rule_name ON sms_template_rule (name);
CREATE INDEX idx_sms_template_rule_enabled_sort ON sms_template_rule (is_enabled, sort_order, id);

CREATE TABLE IF NOT EXISTS contract (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    legacy_source_db VARCHAR(128) NULL,
    legacy_source_id BIGINT NULL,
    title VARCHAR(255) NOT NULL,
    file_path VARCHAR(255) NOT NULL DEFAULT '',
    origin_text LONGTEXT,
    project_name VARCHAR(255) NOT NULL DEFAULT '',
    party_a VARCHAR(255) NOT NULL DEFAULT '',
    party_b VARCHAR(255) NOT NULL DEFAULT '',
    customer_name VARCHAR(255) NOT NULL DEFAULT '',
    part_b_account VARCHAR(64) NOT NULL DEFAULT '',
    category VARCHAR(64) NOT NULL DEFAULT '未分类',
    lifecycle_status VARCHAR(32) NOT NULL DEFAULT 'active',
    start_date DATE NULL,
    end_date DATE NULL,
    is_deleted TINYINT(1) NOT NULL DEFAULT 0,
    deleted_at DATETIME NULL,
    parsed_payload JSON NULL,
    description VARCHAR(255) NOT NULL DEFAULT '',
    modifier VARCHAR(64) NOT NULL DEFAULT 'system',
    create_datetime DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_datetime DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
CREATE INDEX idx_contract_legacy ON contract (legacy_source_db, legacy_source_id);
CREATE INDEX idx_contract_deleted ON contract (is_deleted);
CREATE INDEX idx_contract_category ON contract (category);
CREATE INDEX idx_contract_customer ON contract (customer_name);
CREATE INDEX idx_contract_lifecycle ON contract (lifecycle_status);
CREATE INDEX idx_contract_created ON contract (create_datetime);

CREATE TABLE IF NOT EXISTS amount (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    legacy_source_db VARCHAR(128) NULL,
    legacy_source_id BIGINT NULL,
    contract_id BIGINT NOT NULL,
    amount DECIMAL(18, 2) NOT NULL,
    remark VARCHAR(255) NOT NULL DEFAULT '',
    bill_type VARCHAR(16) NOT NULL DEFAULT 'payable',
    due_date DATE NULL,
    lifecycle_status VARCHAR(32) NOT NULL DEFAULT 'pending',
    is_finished TINYINT(1) NOT NULL DEFAULT 0,
    finish_time DATETIME NULL,
    is_deleted TINYINT(1) NOT NULL DEFAULT 0,
    deleted_at DATETIME NULL,
    description VARCHAR(255) NOT NULL DEFAULT '',
    modifier VARCHAR(64) NOT NULL DEFAULT 'system',
    create_datetime DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_datetime DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_amount_contract FOREIGN KEY (contract_id) REFERENCES contract(id)
);
CREATE INDEX idx_amount_legacy ON amount (legacy_source_db, legacy_source_id);
CREATE INDEX idx_amount_contract ON amount (contract_id);
CREATE INDEX idx_amount_deleted ON amount (is_deleted);
CREATE INDEX idx_amount_type ON amount (bill_type);
CREATE INDEX idx_amount_due_date ON amount (due_date);
CREATE INDEX idx_amount_lifecycle ON amount (lifecycle_status);

CREATE TABLE IF NOT EXISTS message_relation (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    legacy_source_db VARCHAR(128) NULL,
    legacy_source_id BIGINT NULL,
    contract_id BIGINT NOT NULL,
    bill_id BIGINT NOT NULL,
    message_id BIGINT NOT NULL,
    direction TINYINT NULL,
    status TINYINT NOT NULL DEFAULT 1,
    description VARCHAR(255) NOT NULL DEFAULT '',
    modifier VARCHAR(64) NOT NULL DEFAULT 'system',
    create_datetime DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_datetime DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
CREATE INDEX idx_mr_contract ON message_relation (contract_id);
CREATE INDEX idx_mr_bill ON message_relation (bill_id);
CREATE INDEX idx_mr_message ON message_relation (message_id);
CREATE INDEX idx_mr_status ON message_relation (status);

CREATE TABLE IF NOT EXISTS sync_state (
    state_key VARCHAR(64) PRIMARY KEY,
    state_value VARCHAR(255) NOT NULL,
    update_datetime DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);


CREATE TABLE IF NOT EXISTS sync_run_history (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    job_key VARCHAR(64) NOT NULL,
    run_started_at DATETIME NOT NULL,
    run_finished_at DATETIME NOT NULL,
    cursor_start_time VARCHAR(32) NOT NULL DEFAULT '',
    cursor_start_id BIGINT NOT NULL DEFAULT 0,
    cursor_end_time VARCHAR(32) NOT NULL DEFAULT '',
    cursor_end_id BIGINT NOT NULL DEFAULT 0,
    source_max_id BIGINT NOT NULL DEFAULT 0,
    fetched INT NOT NULL DEFAULT 0,
    mapped INT NOT NULL DEFAULT 0,
    inserted INT NOT NULL DEFAULT 0,
    batches INT NOT NULL DEFAULT 0,
    is_dry_run TINYINT(1) NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ok',
    error_message VARCHAR(255) NOT NULL DEFAULT '',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_sync_history_job_finished ON sync_run_history (job_key, run_finished_at);
CREATE INDEX idx_sync_history_job_started ON sync_run_history (job_key, run_started_at);
