ALTER TABLE cc_ai_agent
    ADD COLUMN ticket_analysis_model_id BIGINT NULL COMMENT '工单分析模型，空时跟随实时决策模型',
    ADD COLUMN ticket_analysis_max_tokens INT NULL COMMENT '工单分析输出上限，空时跟随实时决策模型',
    ADD COLUMN ticket_analysis_fallback TINYINT(1) NOT NULL DEFAULT 0 COMMENT '分析模型调用失败时用实时决策模型重试一次';
