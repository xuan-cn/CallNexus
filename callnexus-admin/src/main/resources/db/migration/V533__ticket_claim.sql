-- ticket claim: first agent into process page occupies write access
ALTER TABLE cc_ticket
  ADD COLUMN claim_user_id BIGINT NULL COMMENT 'claim user id' AFTER overdue_reminded_at,
  ADD COLUMN claim_user_name VARCHAR(64) NULL COMMENT 'claim user name' AFTER claim_user_id,
  ADD COLUMN claim_at DATETIME NULL COMMENT 'claim time' AFTER claim_user_name;

CREATE INDEX idx_cc_ticket_claim_user ON cc_ticket (claim_user_id);
