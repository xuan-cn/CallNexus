-- 客户主表增加供水户号（仅结构；历史回填请按需手工执行）
ALTER TABLE cc_customer
    ADD COLUMN account_no VARCHAR(64) NULL COMMENT '供水户号' AFTER customer_name;

ALTER TABLE cc_customer
    ADD KEY idx_cc_customer_account_no (tenant_id, account_no);
