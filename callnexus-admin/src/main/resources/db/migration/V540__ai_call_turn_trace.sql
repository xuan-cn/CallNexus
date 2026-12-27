ALTER TABLE cc_ai_realtime_call_turn
    ADD COLUMN handling_trace JSON NULL COMMENT '本轮业务分类及实际执行轨迹';
