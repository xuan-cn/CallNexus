ALTER TABLE cc_ai_agent
    ADD COLUMN guided_business_prompt TEXT NULL COMMENT 'Assistant intake guidance',
    ADD COLUMN guided_confirmation_phrases VARCHAR(1000) NULL COMMENT 'Additional whole-utterance confirmations';

ALTER TABLE cc_ticket_routing_policy
    ADD COLUMN category_field VARCHAR(64) NOT NULL DEFAULT '' COMMENT 'Form field used for routing eligibility',
    ADD COLUMN category_values_json JSON NULL COMMENT 'Selected category values eligible for recommendation';
