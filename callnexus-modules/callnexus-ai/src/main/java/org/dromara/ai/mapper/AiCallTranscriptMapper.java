package org.dromara.ai.mapper;

import org.dromara.ai.domain.AiCallTranscript;
import org.dromara.ai.domain.response.AiCallTurnResponse;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;

public interface AiCallTranscriptMapper extends BaseMapperPlus<AiCallTranscript, AiCallTranscript> {
    @Select("""
        SELECT t.id, t.sequence_no, t.recognized_at, t.user_text, t.assistant_text,
               t.turn_state, t.answer_source, t.handling_trace
        FROM cc_ai_realtime_call_session s
        JOIN cc_ai_realtime_call_turn t ON t.realtime_session_id = s.id AND t.tenant_id = s.tenant_id
        WHERE s.tenant_id = #{tenantId} AND s.business_call_id = #{businessCallId}
        ORDER BY s.id, t.sequence_no, t.id
        """)
    @Results(@Result(column = "handling_trace", property = "handlingTrace", typeHandler = JacksonTypeHandler.class))
    List<AiCallTurnResponse> selectCallTurns(@Param("tenantId") String tenantId, @Param("businessCallId") String businessCallId);
}
