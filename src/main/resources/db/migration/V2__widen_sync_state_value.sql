-- 付款优先级规则、同步游标等状态以 JSON 文本存储，原 VARCHAR(255) 可能截断。
ALTER TABLE sync_state MODIFY COLUMN state_value TEXT NOT NULL;
