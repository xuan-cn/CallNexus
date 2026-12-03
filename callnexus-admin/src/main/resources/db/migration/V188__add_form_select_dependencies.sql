ALTER TABLE cc_form_field
    ADD COLUMN parent_field_code VARCHAR(32) NULL COMMENT 'Source field code for a linked single select';

ALTER TABLE cc_form_field_option
    ADD COLUMN parent_option_values_json JSON NULL COMMENT 'Allowed source option values for this option';
