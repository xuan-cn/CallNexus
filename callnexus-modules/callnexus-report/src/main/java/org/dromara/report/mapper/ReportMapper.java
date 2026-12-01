package org.dromara.report.mapper;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.report.domain.response.AgentReportResponse;
import org.dromara.report.domain.response.AgentPresenceLogResponse;
import org.dromara.report.domain.response.CallDetailResponse;
import org.dromara.report.domain.response.CallAgentStatisticResponse;
import org.dromara.report.domain.response.CallDistributionResponse;
import org.dromara.report.domain.response.OverviewKpiResponse;
import org.dromara.report.domain.response.OutboundAttemptDetailResponse;
import org.dromara.report.domain.response.OutboundReportSummaryResponse;
import org.dromara.report.domain.response.OutboundTaskReportResponse;
import org.dromara.report.domain.response.OutboundTrendPointResponse;
import org.dromara.report.domain.response.QueueReportResponse;
import org.dromara.report.domain.response.ReportAgentOptionResponse;
import org.dromara.report.domain.response.ReportQueueOptionResponse;
import org.dromara.report.domain.response.ReportSkillGroupOptionResponse;
import org.dromara.report.domain.response.ReportTrendPointResponse;
import org.dromara.report.domain.response.SatisfactionDetailResponse;
import org.dromara.report.domain.response.SatisfactionRankingResponse;
import org.dromara.report.domain.response.SatisfactionScoreDistributionResponse;
import org.dromara.report.domain.response.SatisfactionSummaryResponse;
import org.dromara.report.domain.response.SatisfactionTrendPointResponse;

import java.time.LocalDateTime;
import java.util.List;

public interface ReportMapper {

    @Select("""
        SELECT a.id, a.agent_code AS agentCode, a.agent_name AS agentName,
               MIN(sip.extension) AS extension, a.enabled
        FROM cc_agent a
        LEFT JOIN cc_agent_extension ext ON ext.tenant_id = a.tenant_id
            AND ext.agent_id = a.id AND ext.deleted = 0
        LEFT JOIN cc_sip_account sip ON sip.tenant_id = a.tenant_id
            AND sip.id = ext.sip_account_id AND sip.deleted = 0
        WHERE a.tenant_id = #{tenantId} AND a.deleted = 0
        GROUP BY a.id, a.agent_code, a.agent_name, a.enabled
        ORDER BY a.enabled DESC, a.agent_code ASC
        """)
    List<ReportAgentOptionResponse> selectAgentOptions(@Param("tenantId") String tenantId);

    @Select("""
        SELECT id, queue_code AS queueCode, queue_name AS queueName, enabled
        FROM cc_call_queue
        WHERE tenant_id = #{tenantId} AND deleted = 0
        ORDER BY enabled DESC, queue_code ASC
        """)
    List<ReportQueueOptionResponse> selectQueueOptions(@Param("tenantId") String tenantId);

    @Select("""
        SELECT id, group_code AS groupCode, group_name AS groupName, enabled
        FROM cc_skill_group
        WHERE tenant_id = #{tenantId} AND deleted = 0
        ORDER BY enabled DESC, group_code ASC
        """)
    List<ReportSkillGroupOptionResponse> selectSkillGroupOptions(@Param("tenantId") String tenantId);

    @Select("""
        <script>
        SELECT COUNT(*) AS invitationCount,
               COALESCE(SUM(sat.status = 'SUBMITTED'), 0) AS submittedCount,
               COALESCE(SUM(sat.status = 'NO_INPUT'), 0) AS noInputCount,
               COALESCE(ROUND(AVG(CASE WHEN sat.status = 'SUBMITTED' THEN sat.score END), 2), 0) AS averageScore,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED') * 100.0 / NULLIF(COUNT(*), 0), 2), 0) AS participationRate,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED' AND sat.score IN (4, 5)) * 100.0
                    / NULLIF(SUM(sat.status = 'SUBMITTED'), 0), 2), 0) AS satisfactionRate,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED' AND sat.score IN (1, 2)) * 100.0
                    / NULLIF(SUM(sat.status = 'SUBMITTED'), 0), 2), 0) AS dissatisfactionRate,
               COALESCE(ROUND(SUM(sat.status = 'NO_INPUT') * 100.0 / NULLIF(COUNT(*), 0), 2), 0) AS noInputRate
        FROM cc_call_satisfaction sat
        LEFT JOIN cc_call_session session ON session.tenant_id = sat.tenant_id AND session.id = sat.session_id
        LEFT JOIN cc_call_queue queue ON queue.tenant_id = sat.tenant_id AND queue.id = sat.queue_id AND queue.deleted = 0
        WHERE sat.tenant_id = #{tenantId} AND sat.create_time &gt;= #{startAt} AND sat.create_time &lt; #{endAt}
        <if test="queueId != null">AND sat.queue_id = #{queueId}</if>
        <if test="agentId != null">AND COALESCE(session.owner_agent_id, session.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">AND queue.skill_group_id = #{skillGroupId}</if>
        <if test="status != null and status != ''">AND sat.status = #{status}</if>
        <if test="score != null">AND sat.score = #{score}</if>
        </script>
        """)
    SatisfactionSummaryResponse selectSatisfactionSummary(@Param("tenantId") String tenantId,
                                                            @Param("startAt") LocalDateTime startAt,
                                                            @Param("endAt") LocalDateTime endAt,
                                                            @Param("queueId") Long queueId,
                                                            @Param("agentId") Long agentId,
                                                            @Param("skillGroupId") Long skillGroupId,
                                                            @Param("status") String status,
                                                            @Param("score") Integer score);

    @Select("""
        <script>
        SELECT CASE WHEN #{granularity} = 'HOUR' THEN DATE_FORMAT(sat.create_time, '%Y-%m-%d %H:00')
                    WHEN #{granularity} = 'MONTH' THEN DATE_FORMAT(sat.create_time, '%Y-%m')
                    ELSE DATE_FORMAT(sat.create_time, '%Y-%m-%d') END AS bucket,
               COUNT(*) AS invitationCount,
               COALESCE(SUM(sat.status = 'SUBMITTED'), 0) AS submittedCount,
               COALESCE(SUM(sat.status = 'SUBMITTED' AND sat.score IN (4, 5)), 0) AS satisfiedCount,
               COALESCE(ROUND(AVG(CASE WHEN sat.status = 'SUBMITTED' THEN sat.score END), 2), 0) AS averageScore,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED') * 100.0 / NULLIF(COUNT(*), 0), 2), 0) AS participationRate,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED' AND sat.score IN (4, 5)) * 100.0
                    / NULLIF(SUM(sat.status = 'SUBMITTED'), 0), 2), 0) AS satisfactionRate
        FROM cc_call_satisfaction sat
        LEFT JOIN cc_call_session session ON session.tenant_id = sat.tenant_id AND session.id = sat.session_id
        LEFT JOIN cc_call_queue queue ON queue.tenant_id = sat.tenant_id AND queue.id = sat.queue_id AND queue.deleted = 0
        WHERE sat.tenant_id = #{tenantId} AND sat.create_time &gt;= #{startAt} AND sat.create_time &lt; #{endAt}
        <if test="queueId != null">AND sat.queue_id = #{queueId}</if>
        <if test="agentId != null">AND COALESCE(session.owner_agent_id, session.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">AND queue.skill_group_id = #{skillGroupId}</if>
        <if test="status != null and status != ''">AND sat.status = #{status}</if>
        <if test="score != null">AND sat.score = #{score}</if>
        GROUP BY bucket ORDER BY bucket
        </script>
        """)
    List<SatisfactionTrendPointResponse> selectSatisfactionTrend(@Param("tenantId") String tenantId,
                                                                  @Param("startAt") LocalDateTime startAt,
                                                                  @Param("endAt") LocalDateTime endAt,
                                                                  @Param("granularity") String granularity,
                                                                  @Param("queueId") Long queueId,
                                                                  @Param("agentId") Long agentId,
                                                                  @Param("skillGroupId") Long skillGroupId,
                                                                  @Param("status") String status,
                                                                  @Param("score") Integer score);

    @Select("""
        <script>
        SELECT sat.score, COUNT(*) AS count
        FROM cc_call_satisfaction sat
        LEFT JOIN cc_call_session session ON session.tenant_id = sat.tenant_id AND session.id = sat.session_id
        LEFT JOIN cc_call_queue queue ON queue.tenant_id = sat.tenant_id AND queue.id = sat.queue_id AND queue.deleted = 0
        WHERE sat.tenant_id = #{tenantId} AND sat.create_time &gt;= #{startAt} AND sat.create_time &lt; #{endAt}
          AND sat.status = 'SUBMITTED' AND sat.score BETWEEN 1 AND 5
        <if test="queueId != null">AND sat.queue_id = #{queueId}</if>
        <if test="agentId != null">AND COALESCE(session.owner_agent_id, session.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">AND queue.skill_group_id = #{skillGroupId}</if>
        <if test="status != null and status != ''">AND sat.status = #{status}</if>
        <if test="score != null">AND sat.score = #{score}</if>
        GROUP BY sat.score ORDER BY sat.score
        </script>
        """)
    List<SatisfactionScoreDistributionResponse> selectSatisfactionDistribution(@Param("tenantId") String tenantId,
                                                                                 @Param("startAt") LocalDateTime startAt,
                                                                                 @Param("endAt") LocalDateTime endAt,
                                                                                 @Param("queueId") Long queueId,
                                                                                 @Param("agentId") Long agentId,
                                                                                 @Param("skillGroupId") Long skillGroupId,
                                                                                 @Param("status") String status,
                                                                                 @Param("score") Integer score);

    @Select("""
        <script>
        SELECT sat.queue_id AS dimensionId, COALESCE(queue.queue_name, CONCAT('队列#', sat.queue_id)) AS dimensionName,
               COUNT(*) AS invitationCount, COALESCE(SUM(sat.status = 'SUBMITTED'), 0) AS submittedCount,
               COALESCE(ROUND(AVG(CASE WHEN sat.status = 'SUBMITTED' THEN sat.score END), 2), 0) AS averageScore,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED') * 100.0 / NULLIF(COUNT(*), 0), 2), 0) AS participationRate,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED' AND sat.score IN (4, 5)) * 100.0
                    / NULLIF(SUM(sat.status = 'SUBMITTED'), 0), 2), 0) AS satisfactionRate
        FROM cc_call_satisfaction sat
        LEFT JOIN cc_call_session session ON session.tenant_id = sat.tenant_id AND session.id = sat.session_id
        LEFT JOIN cc_call_queue queue ON queue.tenant_id = sat.tenant_id AND queue.id = sat.queue_id AND queue.deleted = 0
        WHERE sat.tenant_id = #{tenantId} AND sat.create_time &gt;= #{startAt} AND sat.create_time &lt; #{endAt}
        <if test="queueId != null">AND sat.queue_id = #{queueId}</if>
        <if test="agentId != null">AND COALESCE(session.owner_agent_id, session.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">AND queue.skill_group_id = #{skillGroupId}</if>
        <if test="status != null and status != ''">AND sat.status = #{status}</if>
        <if test="score != null">AND sat.score = #{score}</if>
        GROUP BY sat.queue_id, queue.queue_name ORDER BY averageScore DESC, submittedCount DESC LIMIT 20
        </script>
        """)
    List<SatisfactionRankingResponse> selectSatisfactionQueueRanking(@Param("tenantId") String tenantId,
                                                                      @Param("startAt") LocalDateTime startAt,
                                                                      @Param("endAt") LocalDateTime endAt,
                                                                      @Param("queueId") Long queueId,
                                                                      @Param("agentId") Long agentId,
                                                                      @Param("skillGroupId") Long skillGroupId,
                                                                      @Param("status") String status,
                                                                      @Param("score") Integer score);

    @Select("""
        <script>
        SELECT COALESCE(session.owner_agent_id, session.agent_id) AS dimensionId,
               COALESCE(agent.agent_name, COALESCE(session.owner_agent_extension, session.agent_extension), '未识别坐席') AS dimensionName,
               COUNT(*) AS invitationCount, COALESCE(SUM(sat.status = 'SUBMITTED'), 0) AS submittedCount,
               COALESCE(ROUND(AVG(CASE WHEN sat.status = 'SUBMITTED' THEN sat.score END), 2), 0) AS averageScore,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED') * 100.0 / NULLIF(COUNT(*), 0), 2), 0) AS participationRate,
               COALESCE(ROUND(SUM(sat.status = 'SUBMITTED' AND sat.score IN (4, 5)) * 100.0
                    / NULLIF(SUM(sat.status = 'SUBMITTED'), 0), 2), 0) AS satisfactionRate
        FROM cc_call_satisfaction sat
        LEFT JOIN cc_call_session session ON session.tenant_id = sat.tenant_id AND session.id = sat.session_id
        LEFT JOIN cc_agent agent ON agent.tenant_id = sat.tenant_id
             AND agent.id = COALESCE(session.owner_agent_id, session.agent_id) AND agent.deleted = 0
        LEFT JOIN cc_call_queue queue ON queue.tenant_id = sat.tenant_id AND queue.id = sat.queue_id AND queue.deleted = 0
        WHERE sat.tenant_id = #{tenantId} AND sat.create_time &gt;= #{startAt} AND sat.create_time &lt; #{endAt}
        <if test="queueId != null">AND sat.queue_id = #{queueId}</if>
        <if test="agentId != null">AND COALESCE(session.owner_agent_id, session.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">AND queue.skill_group_id = #{skillGroupId}</if>
        <if test="status != null and status != ''">AND sat.status = #{status}</if>
        <if test="score != null">AND sat.score = #{score}</if>
        GROUP BY COALESCE(session.owner_agent_id, session.agent_id), agent.agent_name,
                 session.owner_agent_extension, session.agent_extension
        ORDER BY averageScore DESC, submittedCount DESC LIMIT 20
        </script>
        """)
    List<SatisfactionRankingResponse> selectSatisfactionAgentRanking(@Param("tenantId") String tenantId,
                                                                      @Param("startAt") LocalDateTime startAt,
                                                                      @Param("endAt") LocalDateTime endAt,
                                                                      @Param("queueId") Long queueId,
                                                                      @Param("agentId") Long agentId,
                                                                      @Param("skillGroupId") Long skillGroupId,
                                                                      @Param("status") String status,
                                                                      @Param("score") Integer score);

    @Select("""
        <script>
        SELECT sat.id, sat.session_id AS sessionId, sat.business_call_id AS businessCallId,
               COALESCE(sat.submitted_at, sat.create_time) AS evaluatedAt, session.started_at AS callStartedAt,
               sat.queue_id AS queueId, COALESCE(queue.queue_name, session.handling_queue_name) AS queueName,
               skill_group.group_name AS skillGroupName,
               COALESCE(session.owner_agent_id, session.agent_id) AS agentId, agent.agent_name AS agentName,
               COALESCE(session.owner_agent_extension, session.agent_extension) AS agentExtension,
               CASE WHEN CHAR_LENGTH(CASE WHEN session.direction = 'INBOUND' THEN session.caller_number ELSE session.called_number END) &gt;= 7
                    THEN CONCAT(LEFT(CASE WHEN session.direction = 'INBOUND' THEN session.caller_number ELSE session.called_number END, 3),
                                '****', RIGHT(CASE WHEN session.direction = 'INBOUND' THEN session.caller_number ELSE session.called_number END, 4))
                    ELSE CASE WHEN session.direction = 'INBOUND' THEN session.caller_number ELSE session.called_number END END AS customerNumber,
               sat.score, sat.digit, sat.status,
               CASE WHEN session.answered_at IS NULL THEN 0 ELSE COALESCE(NULLIF(session.billable_seconds, 0),
                    GREATEST(0, TIMESTAMPDIFF(SECOND, session.answered_at, COALESCE(session.ended_at, session.answered_at)))) END AS talkSeconds
        FROM cc_call_satisfaction sat
        LEFT JOIN cc_call_session session ON session.tenant_id = sat.tenant_id AND session.id = sat.session_id
        LEFT JOIN cc_agent agent ON agent.tenant_id = sat.tenant_id
             AND agent.id = COALESCE(session.owner_agent_id, session.agent_id) AND agent.deleted = 0
        LEFT JOIN cc_call_queue queue ON queue.tenant_id = sat.tenant_id AND queue.id = sat.queue_id AND queue.deleted = 0
        LEFT JOIN cc_skill_group skill_group ON skill_group.tenant_id = queue.tenant_id
             AND skill_group.id = queue.skill_group_id AND skill_group.deleted = 0
        WHERE sat.tenant_id = #{tenantId} AND sat.create_time &gt;= #{startAt} AND sat.create_time &lt; #{endAt}
        <if test="queueId != null">AND sat.queue_id = #{queueId}</if>
        <if test="agentId != null">AND COALESCE(session.owner_agent_id, session.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">AND queue.skill_group_id = #{skillGroupId}</if>
        <if test="status != null and status != ''">AND sat.status = #{status}</if>
        <if test="score != null">AND sat.score = #{score}</if>
        ORDER BY sat.create_time DESC, sat.id DESC
        </script>
        """)
    Page<SatisfactionDetailResponse> selectSatisfactionDetails(Page<SatisfactionDetailResponse> page,
                                                                @Param("tenantId") String tenantId,
                                                                @Param("startAt") LocalDateTime startAt,
                                                                @Param("endAt") LocalDateTime endAt,
                                                                @Param("queueId") Long queueId,
                                                                @Param("agentId") Long agentId,
                                                                @Param("skillGroupId") Long skillGroupId,
                                                                @Param("status") String status,
                                                                @Param("score") Integer score);

    @Select("""
        <script>
        SELECT COUNT(*) AS totalCalls,
               SUM(s.direction = 'INBOUND') AS inboundCalls,
               SUM(s.direction = 'OUTBOUND') AS outboundCalls,
               SUM(s.answered_at IS NOT NULL) AS answeredCalls,
               SUM(s.answered_at IS NULL) AS unansweredCalls,
               COALESCE(ROUND(SUM(s.answered_at IS NOT NULL) * 100.0 / NULLIF(COUNT(*), 0), 2), 0) AS answerRate,
               COALESCE(SUM(CASE WHEN s.answered_at IS NOT NULL THEN COALESCE(NULLIF(s.billable_seconds, 0),
                    GREATEST(0, TIMESTAMPDIFF(SECOND, s.answered_at, COALESCE(s.ended_at, #{nowAt})))) ELSE 0 END), 0) AS totalTalkSeconds,
               COALESCE(ROUND(AVG(CASE WHEN s.answered_at IS NOT NULL THEN COALESCE(NULLIF(s.billable_seconds, 0),
                    GREATEST(0, TIMESTAMPDIFF(SECOND, s.answered_at, COALESCE(s.ended_at, #{nowAt})))) END)), 0) AS averageTalkSeconds,
               (SELECT COUNT(DISTINCT agent_id) FROM cc_agent_presence_log WHERE tenant_id = #{tenantId}
                    AND ended_at IS NULL AND status != 'OFFLINE') AS onlineAgents,
               (SELECT COUNT(DISTINCT qin.session_id) FROM cc_call_event qin
                    JOIN cc_call_session qs ON qs.tenant_id = qin.tenant_id AND qs.id = qin.session_id
                    LEFT JOIN cc_call_event answer ON answer.tenant_id = qin.tenant_id AND answer.session_id = qin.session_id
                        AND answer.event_type = 'AGENT_ANSWER'
                    WHERE qin.tenant_id = #{tenantId} AND qin.event_type = 'QUEUE_IN'
                      AND answer.id IS NULL AND qs.call_status != 'ENDED') AS waitingCalls
        FROM cc_call_session s
        LEFT JOIN cc_agent a ON a.tenant_id = s.tenant_id
            AND a.id = COALESCE(s.owner_agent_id, s.agent_id) AND a.deleted = 0
        <if test="skillGroupId != null">
        LEFT JOIN cc_call_queue q ON q.tenant_id = s.tenant_id
            AND q.id = s.handling_queue_id AND q.deleted = 0
        LEFT JOIN cc_outbound_task outbound_task ON outbound_task.tenant_id = s.tenant_id
            AND outbound_task.id = s.outbound_task_id AND outbound_task.deleted = 0
        LEFT JOIN cc_customer_dial_attempt dial_attempt ON dial_attempt.tenant_id = s.tenant_id
            AND dial_attempt.business_call_id = s.business_call_id AND dial_attempt.deleted = 0
        LEFT JOIN cc_customer_assignment assignment ON assignment.tenant_id = s.tenant_id
            AND assignment.id = dial_attempt.assignment_id AND assignment.deleted = 0
        </if>
        WHERE s.tenant_id = #{tenantId} AND s.started_at &gt;= #{startAt} AND s.started_at &lt; #{endAt}
        <if test="direction != null and direction != ''">AND s.direction = #{direction}</if>
        <if test="agentId != null">AND COALESCE(s.owner_agent_id, s.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">
          AND ((s.direction = 'INBOUND' AND q.skill_group_id = #{skillGroupId})
            OR (s.direction = 'OUTBOUND' AND COALESCE(outbound_task.skill_group_id,
                 CASE WHEN outbound_task.target_type = 'SKILL_GROUP' THEN outbound_task.target_id END,
                 assignment.skill_group_id) = #{skillGroupId}))
        </if>
        <if test="keyword != null and keyword != ''">
          AND (s.caller_number LIKE CONCAT('%', #{keyword}, '%') OR s.called_number LIKE CONCAT('%', #{keyword}, '%')
               OR s.handling_queue_name LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        </script>
        """)
    OverviewKpiResponse selectOverview(@Param("tenantId") String tenantId,
                                        @Param("startAt") LocalDateTime startAt,
                                        @Param("endAt") LocalDateTime endAt,
                                        @Param("nowAt") LocalDateTime nowAt,
                                        @Param("direction") String direction,
                                        @Param("agentId") Long agentId,
                                        @Param("skillGroupId") Long skillGroupId,
                                        @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT CASE WHEN #{granularity} = 'HOUR' THEN DATE_FORMAT(s.started_at, '%Y-%m-%d %H:00')
                    WHEN #{granularity} = 'MONTH' THEN DATE_FORMAT(s.started_at, '%Y-%m')
                    ELSE DATE_FORMAT(s.started_at, '%Y-%m-%d') END AS bucket,
               COUNT(*) AS totalCalls,
               SUM(s.direction = 'INBOUND') AS inboundCalls,
               SUM(s.direction = 'OUTBOUND') AS outboundCalls,
               SUM(s.answered_at IS NOT NULL) AS answeredCalls
        FROM cc_call_session s
        <if test="skillGroupId != null">
        LEFT JOIN cc_call_queue q ON q.tenant_id = s.tenant_id
            AND q.id = s.handling_queue_id AND q.deleted = 0
        LEFT JOIN cc_outbound_task outbound_task ON outbound_task.tenant_id = s.tenant_id
            AND outbound_task.id = s.outbound_task_id AND outbound_task.deleted = 0
        LEFT JOIN cc_customer_dial_attempt dial_attempt ON dial_attempt.tenant_id = s.tenant_id
            AND dial_attempt.business_call_id = s.business_call_id AND dial_attempt.deleted = 0
        LEFT JOIN cc_customer_assignment assignment ON assignment.tenant_id = s.tenant_id
            AND assignment.id = dial_attempt.assignment_id AND assignment.deleted = 0
        </if>
        WHERE s.tenant_id = #{tenantId} AND s.started_at &gt;= #{startAt} AND s.started_at &lt; #{endAt}
        <if test="direction != null and direction != ''">AND s.direction = #{direction}</if>
        <if test="agentId != null">AND COALESCE(s.owner_agent_id, s.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">
          AND ((s.direction = 'INBOUND' AND q.skill_group_id = #{skillGroupId})
            OR (s.direction = 'OUTBOUND' AND COALESCE(outbound_task.skill_group_id,
                 CASE WHEN outbound_task.target_type = 'SKILL_GROUP' THEN outbound_task.target_id END,
                 assignment.skill_group_id) = #{skillGroupId}))
        </if>
        <if test="keyword != null and keyword != ''">
          AND (s.caller_number LIKE CONCAT('%', #{keyword}, '%') OR s.called_number LIKE CONCAT('%', #{keyword}, '%')
               OR s.handling_queue_name LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        GROUP BY CASE WHEN #{granularity} = 'HOUR' THEN DATE_FORMAT(s.started_at, '%Y-%m-%d %H:00')
                      WHEN #{granularity} = 'MONTH' THEN DATE_FORMAT(s.started_at, '%Y-%m')
                      ELSE DATE_FORMAT(s.started_at, '%Y-%m-%d') END
        ORDER BY bucket
        </script>
        """)
    List<ReportTrendPointResponse> selectTrend(@Param("tenantId") String tenantId,
                                                @Param("startAt") LocalDateTime startAt,
                                                @Param("endAt") LocalDateTime endAt,
                                                @Param("granularity") String granularity,
                                                @Param("direction") String direction,
                                                @Param("agentId") Long agentId,
                                                @Param("skillGroupId") Long skillGroupId,
                                                @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT CASE
                 WHEN s.answered_at IS NOT NULL THEN 'ANSWERED'
                 WHEN s.hangup_cause IN ('USER_BUSY') THEN 'BUSY'
                 WHEN s.hangup_cause IN ('CALL_REJECTED') THEN 'REJECTED'
                 WHEN s.hangup_cause IN ('NO_ANSWER', 'NO_USER_RESPONSE', 'ORIGINATOR_CANCEL') THEN 'NO_ANSWER'
                 ELSE 'FAILED'
               END AS category,
               COUNT(*) AS count
        FROM cc_call_session s
        <if test="skillGroupId != null">
        LEFT JOIN cc_call_queue q ON q.tenant_id = s.tenant_id
            AND q.id = s.handling_queue_id AND q.deleted = 0
        LEFT JOIN cc_outbound_task outbound_task ON outbound_task.tenant_id = s.tenant_id
            AND outbound_task.id = s.outbound_task_id AND outbound_task.deleted = 0
        LEFT JOIN cc_customer_dial_attempt dial_attempt ON dial_attempt.tenant_id = s.tenant_id
            AND dial_attempt.business_call_id = s.business_call_id AND dial_attempt.deleted = 0
        LEFT JOIN cc_customer_assignment assignment ON assignment.tenant_id = s.tenant_id
            AND assignment.id = dial_attempt.assignment_id AND assignment.deleted = 0
        </if>
        WHERE s.tenant_id = #{tenantId} AND s.started_at &gt;= #{startAt} AND s.started_at &lt; #{endAt}
        <if test="direction != null and direction != ''">AND s.direction = #{direction}</if>
        <if test="agentId != null">AND COALESCE(s.owner_agent_id, s.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">
          AND ((s.direction = 'INBOUND' AND q.skill_group_id = #{skillGroupId})
            OR (s.direction = 'OUTBOUND' AND COALESCE(outbound_task.skill_group_id,
                 CASE WHEN outbound_task.target_type = 'SKILL_GROUP' THEN outbound_task.target_id END,
                 assignment.skill_group_id) = #{skillGroupId}))
        </if>
        <if test="keyword != null and keyword != ''">
          AND (s.caller_number LIKE CONCAT('%', #{keyword}, '%') OR s.called_number LIKE CONCAT('%', #{keyword}, '%')
               OR s.handling_queue_name LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        GROUP BY category ORDER BY count DESC
        </script>
        """)
    List<CallDistributionResponse> selectDistribution(@Param("tenantId") String tenantId,
                                                       @Param("startAt") LocalDateTime startAt,
                                                       @Param("endAt") LocalDateTime endAt,
                                                       @Param("direction") String direction,
                                                       @Param("agentId") Long agentId,
                                                       @Param("skillGroupId") Long skillGroupId,
                                                       @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT s.id, s.business_call_id AS businessCallId, s.direction,
               CASE WHEN s.direction = 'INBOUND' THEN s.caller_number ELSE s.called_number END AS customerNumber,
               a.agent_name AS agentName, COALESCE(s.owner_agent_extension, s.agent_extension) AS agentExtension,
               s.handling_queue_name AS queueName, s.call_status AS callStatus,
               s.started_at AS startedAt, s.answered_at AS answeredAt, s.ended_at AS endedAt,
               CASE WHEN s.answered_at IS NULL THEN 0 ELSE GREATEST(0, TIMESTAMPDIFF(SECOND, s.started_at, s.answered_at)) END AS waitSeconds,
               CASE WHEN s.answered_at IS NULL THEN 0 ELSE COALESCE(NULLIF(s.billable_seconds, 0),
                    GREATEST(0, TIMESTAMPDIFF(SECOND, s.answered_at, COALESCE(s.ended_at, #{nowAt})))) END AS talkSeconds,
               s.hangup_cause AS hangupCause
        FROM cc_call_session s
        LEFT JOIN cc_agent a ON a.tenant_id = s.tenant_id AND a.id = COALESCE(s.owner_agent_id, s.agent_id) AND a.deleted = 0
        <if test="skillGroupId != null">
        LEFT JOIN cc_call_queue q ON q.tenant_id = s.tenant_id
            AND q.id = s.handling_queue_id AND q.deleted = 0
        LEFT JOIN cc_outbound_task outbound_task ON outbound_task.tenant_id = s.tenant_id
            AND outbound_task.id = s.outbound_task_id AND outbound_task.deleted = 0
        LEFT JOIN cc_customer_dial_attempt dial_attempt ON dial_attempt.tenant_id = s.tenant_id
            AND dial_attempt.business_call_id = s.business_call_id AND dial_attempt.deleted = 0
        LEFT JOIN cc_customer_assignment assignment ON assignment.tenant_id = s.tenant_id
            AND assignment.id = dial_attempt.assignment_id AND assignment.deleted = 0
        </if>
        WHERE s.tenant_id = #{tenantId} AND s.started_at &gt;= #{startAt} AND s.started_at &lt; #{endAt}
        <if test="direction != null and direction != ''">AND s.direction = #{direction}</if>
        <if test="answerResult == 'ANSWERED'">AND s.answered_at IS NOT NULL</if>
        <if test="answerResult == 'UNANSWERED'">AND s.answered_at IS NULL</if>
        <if test="agentId != null">AND COALESCE(s.owner_agent_id, s.agent_id) = #{agentId}</if>
        <if test="queueId != null">AND s.handling_queue_id = #{queueId}</if>
        <if test="skillGroupId != null">
          AND ((s.direction = 'INBOUND' AND q.skill_group_id = #{skillGroupId})
            OR (s.direction = 'OUTBOUND' AND COALESCE(outbound_task.skill_group_id,
                 CASE WHEN outbound_task.target_type = 'SKILL_GROUP' THEN outbound_task.target_id END,
                 assignment.skill_group_id) = #{skillGroupId}))
        </if>
        <if test="keyword != null and keyword != ''">
          AND (s.caller_number LIKE CONCAT('%', #{keyword}, '%') OR s.called_number LIKE CONCAT('%', #{keyword}, '%')
               OR a.agent_name LIKE CONCAT('%', #{keyword}, '%') OR s.handling_queue_name LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        ORDER BY s.started_at DESC, s.id DESC
        </script>
        """)
    Page<CallDetailResponse> selectCallDetails(Page<CallDetailResponse> page,
                                                @Param("tenantId") String tenantId,
                                                @Param("startAt") LocalDateTime startAt,
                                                @Param("endAt") LocalDateTime endAt,
                                                @Param("nowAt") LocalDateTime nowAt,
                                                @Param("direction") String direction,
                                                @Param("answerResult") String answerResult,
                                                @Param("agentId") Long agentId,
                                                @Param("queueId") Long queueId,
                                                @Param("skillGroupId") Long skillGroupId,
                                                @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT CASE WHEN #{granularity} = 'HOUR' THEN DATE_FORMAT(s.started_at, '%Y-%m-%d %H:00')
                    WHEN #{granularity} = 'MONTH' THEN DATE_FORMAT(s.started_at, '%Y-%m')
                    ELSE DATE_FORMAT(s.started_at, '%Y-%m-%d') END AS bucket,
               COALESCE(s.owner_agent_id, s.agent_id) AS agentId,
               COALESCE(a.agent_name, COALESCE(s.owner_agent_extension, s.agent_extension), '未知坐席') AS agentName,
               MAX(COALESCE(s.owner_agent_extension, s.agent_extension)) AS agentExtension,
               COUNT(*) AS totalCalls,
               COALESCE(SUM(s.answered_at IS NOT NULL), 0) AS answeredCalls,
               COALESCE(ROUND(SUM(s.answered_at IS NOT NULL) * 100.0 / NULLIF(COUNT(*), 0), 2), 0) AS answerRate,
               COALESCE(SUM(s.answered_at IS NOT NULL AND s.ended_at IS NOT NULL), 0) AS completedCalls,
               COALESCE(ROUND(SUM(s.answered_at IS NOT NULL AND s.ended_at IS NOT NULL) * 100.0
                    / NULLIF(SUM(s.answered_at IS NOT NULL), 0), 2), 0) AS successRate,
               COALESCE(SUM(s.direction = 'OUTBOUND'), 0) AS outboundCalls,
               COALESCE(SUM(s.direction = 'OUTBOUND' AND s.answered_at IS NOT NULL), 0) AS outboundAnsweredCalls,
               COALESCE(ROUND(SUM(s.direction = 'OUTBOUND' AND s.answered_at IS NOT NULL) * 100.0
                    / NULLIF(SUM(s.direction = 'OUTBOUND'), 0), 2), 0) AS outboundAnswerRate,
               COALESCE(SUM(CASE WHEN s.direction = 'OUTBOUND' AND s.answered_at IS NOT NULL
                    THEN COALESCE(NULLIF(s.billable_seconds, 0),
                         GREATEST(0, TIMESTAMPDIFF(SECOND, s.answered_at, COALESCE(s.ended_at, #{nowAt})))) ELSE 0 END), 0) AS outboundTalkSeconds,
               COALESCE(ROUND(AVG(CASE WHEN s.direction = 'OUTBOUND' AND s.answered_at IS NOT NULL
                    THEN COALESCE(NULLIF(s.billable_seconds, 0),
                         GREATEST(0, TIMESTAMPDIFF(SECOND, s.answered_at, COALESCE(s.ended_at, #{nowAt})))) END)), 0) AS outboundAverageTalkSeconds,
               COALESCE(SUM(s.direction = 'INBOUND'), 0) AS inboundCalls,
               COALESCE(SUM(s.direction = 'INBOUND' AND s.answered_at IS NOT NULL), 0) AS inboundAnsweredCalls,
               COALESCE(ROUND(SUM(s.direction = 'INBOUND' AND s.answered_at IS NOT NULL) * 100.0
                    / NULLIF(SUM(s.direction = 'INBOUND'), 0), 2), 0) AS inboundAnswerRate,
               COALESCE(SUM(CASE WHEN s.direction = 'INBOUND' AND s.answered_at IS NOT NULL
                    THEN COALESCE(NULLIF(s.billable_seconds, 0),
                         GREATEST(0, TIMESTAMPDIFF(SECOND, s.answered_at, COALESCE(s.ended_at, #{nowAt})))) ELSE 0 END), 0) AS inboundTalkSeconds,
               COALESCE(ROUND(AVG(CASE WHEN s.direction = 'INBOUND' AND s.answered_at IS NOT NULL
                    THEN COALESCE(NULLIF(s.billable_seconds, 0),
                         GREATEST(0, TIMESTAMPDIFF(SECOND, s.answered_at, COALESCE(s.ended_at, #{nowAt})))) END)), 0) AS inboundAverageTalkSeconds
        FROM cc_call_session s
        LEFT JOIN cc_agent a ON a.tenant_id = s.tenant_id
            AND a.id = COALESCE(s.owner_agent_id, s.agent_id) AND a.deleted = 0
        <if test="skillGroupId != null">
        LEFT JOIN cc_call_queue q ON q.tenant_id = s.tenant_id
            AND q.id = s.handling_queue_id AND q.deleted = 0
        LEFT JOIN cc_outbound_task outbound_task ON outbound_task.tenant_id = s.tenant_id
            AND outbound_task.id = s.outbound_task_id AND outbound_task.deleted = 0
        LEFT JOIN cc_customer_dial_attempt dial_attempt ON dial_attempt.tenant_id = s.tenant_id
            AND dial_attempt.business_call_id = s.business_call_id AND dial_attempt.deleted = 0
        LEFT JOIN cc_customer_assignment assignment ON assignment.tenant_id = s.tenant_id
            AND assignment.id = dial_attempt.assignment_id AND assignment.deleted = 0
        </if>
        WHERE s.tenant_id = #{tenantId} AND s.started_at &gt;= #{startAt} AND s.started_at &lt; #{endAt}
          AND COALESCE(s.owner_agent_id, s.agent_id) IS NOT NULL
        <if test="direction != null and direction != ''">AND s.direction = #{direction}</if>
        <if test="agentId != null">AND COALESCE(s.owner_agent_id, s.agent_id) = #{agentId}</if>
        <if test="skillGroupId != null">
          AND ((s.direction = 'INBOUND' AND q.skill_group_id = #{skillGroupId})
            OR (s.direction = 'OUTBOUND' AND COALESCE(outbound_task.skill_group_id,
                 CASE WHEN outbound_task.target_type = 'SKILL_GROUP' THEN outbound_task.target_id END,
                 assignment.skill_group_id) = #{skillGroupId}))
        </if>
        <if test="keyword != null and keyword != ''">
          AND (s.caller_number LIKE CONCAT('%', #{keyword}, '%') OR s.called_number LIKE CONCAT('%', #{keyword}, '%')
               OR a.agent_name LIKE CONCAT('%', #{keyword}, '%') OR s.handling_queue_name LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        GROUP BY bucket, COALESCE(s.owner_agent_id, s.agent_id),
                 COALESCE(a.agent_name, COALESCE(s.owner_agent_extension, s.agent_extension), '未知坐席')
        ORDER BY bucket DESC, agentName ASC
        </script>
        """)
    Page<CallAgentStatisticResponse> selectCallAgentStatistics(Page<CallAgentStatisticResponse> page,
                                                                @Param("tenantId") String tenantId,
                                                                @Param("startAt") LocalDateTime startAt,
                                                                @Param("endAt") LocalDateTime endAt,
                                                                @Param("nowAt") LocalDateTime nowAt,
                                                                @Param("granularity") String granularity,
                                                                @Param("direction") String direction,
                                                                @Param("agentId") Long agentId,
                                                                @Param("skillGroupId") Long skillGroupId,
                                                                @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT a.id AS agentId, a.agent_code AS agentCode, a.agent_name AS agentName,
               sip.extension,
               GROUP_CONCAT(DISTINCT sg.group_name ORDER BY sg.group_name SEPARATOR '、') AS skillGroupNames,
               COALESCE(cs.handled_count, 0) AS handledCount,
               COALESCE(cs.inbound_answered_count, 0) AS inboundAnsweredCount,
               COALESCE(cs.outbound_answered_count, 0) AS outboundAnsweredCount,
               COALESCE(cs.completed_count, 0) AS completedCount,
               COALESCE(ROUND(cs.completed_count * 100.0 / NULLIF(cs.handled_count, 0), 2), 0) AS successRate,
               COALESCE(cs.missed_count, 0) AS missedCount,
               COALESCE(cs.total_talk_seconds, 0) AS totalTalkSeconds,
               COALESCE(cs.average_talk_seconds, 0) AS averageTalkSeconds,
               COALESCE(cs.average_response_seconds, 0) AS averageResponseSeconds,
               COALESCE(ps.online_seconds, 0) AS onlineSeconds,
               COALESCE(ps.not_ready_seconds, 0) AS notReadySeconds,
               COALESCE(ps.after_call_seconds, 0) AS afterCallSeconds,
               COALESCE(ROUND(cs.total_talk_seconds * 100.0 / NULLIF(ps.online_seconds, 0), 2), 0) AS utilizationRate
        FROM cc_agent a
        LEFT JOIN cc_agent_extension ext ON ext.tenant_id = a.tenant_id AND ext.agent_id = a.id AND ext.deleted = 0
        LEFT JOIN cc_sip_account sip ON sip.tenant_id = a.tenant_id AND sip.id = ext.sip_account_id AND sip.deleted = 0
        LEFT JOIN cc_skill_group_member member ON member.tenant_id = a.tenant_id AND member.agent_id = a.id AND member.deleted = 0
        LEFT JOIN cc_skill_group sg ON sg.tenant_id = a.tenant_id AND sg.id = member.skill_group_id AND sg.deleted = 0
        LEFT JOIN (
          SELECT leg.agent_id,
                 COUNT(DISTINCT CASE WHEN leg.answered_at IS NOT NULL THEN leg.leg_uuid END) AS handled_count,
                 COUNT(DISTINCT CASE WHEN leg.answered_at IS NOT NULL AND session.direction = 'INBOUND' THEN leg.leg_uuid END) AS inbound_answered_count,
                 COUNT(DISTINCT CASE WHEN leg.answered_at IS NOT NULL AND session.direction = 'OUTBOUND' THEN leg.leg_uuid END) AS outbound_answered_count,
                 COUNT(DISTINCT CASE WHEN leg.answered_at IS NOT NULL AND leg.ended_at IS NOT NULL THEN leg.leg_uuid END) AS completed_count,
                 COUNT(DISTINCT CASE WHEN leg.ringing_at IS NOT NULL AND leg.answered_at IS NULL AND leg.active = 0
                    AND COALESCE(leg.hangup_cause, '') NOT IN ('LOSE_RACE','ORIGINATOR_CANCEL') THEN leg.leg_uuid END) AS missed_count,
                 COALESCE(SUM(CASE WHEN leg.answered_at IS NOT NULL THEN GREATEST(0, TIMESTAMPDIFF(SECOND, leg.answered_at, COALESCE(leg.ended_at, #{nowAt}))) ELSE 0 END), 0) AS total_talk_seconds,
                 COALESCE(ROUND(AVG(CASE WHEN leg.answered_at IS NOT NULL THEN GREATEST(0, TIMESTAMPDIFF(SECOND, leg.answered_at, COALESCE(leg.ended_at, #{nowAt}))) END)), 0) AS average_talk_seconds,
                 COALESCE(ROUND(AVG(CASE WHEN leg.answered_at IS NOT NULL AND leg.ringing_at IS NOT NULL THEN GREATEST(0, TIMESTAMPDIFF(SECOND, leg.ringing_at, leg.answered_at)) END)), 0) AS average_response_seconds
          FROM cc_call_leg leg
          LEFT JOIN cc_call_session session ON session.tenant_id = leg.tenant_id AND session.id = leg.session_id
          WHERE leg.tenant_id = #{tenantId} AND COALESCE(leg.ringing_at, leg.answered_at, leg.create_time) &gt;= #{startAt}
            AND COALESCE(leg.ringing_at, leg.answered_at, leg.create_time) &lt; #{endAt} AND leg.agent_id IS NOT NULL
          GROUP BY leg.agent_id
        ) cs ON cs.agent_id = a.id
        LEFT JOIN (
          SELECT agent_id,
                 SUM(CASE WHEN status != 'OFFLINE' THEN GREATEST(0, TIMESTAMPDIFF(SECOND, GREATEST(started_at, #{startAt}), LEAST(COALESCE(ended_at, #{nowAt}), #{endAt}))) ELSE 0 END) AS online_seconds,
                 SUM(CASE WHEN status = 'NOT_READY' THEN GREATEST(0, TIMESTAMPDIFF(SECOND, GREATEST(started_at, #{startAt}), LEAST(COALESCE(ended_at, #{nowAt}), #{endAt}))) ELSE 0 END) AS not_ready_seconds,
                 SUM(CASE WHEN status = 'AFTER_CALL' THEN GREATEST(0, TIMESTAMPDIFF(SECOND, GREATEST(started_at, #{startAt}), LEAST(COALESCE(ended_at, #{nowAt}), #{endAt}))) ELSE 0 END) AS after_call_seconds
          FROM cc_agent_presence_log
          WHERE tenant_id = #{tenantId} AND started_at &lt; #{endAt} AND COALESCE(ended_at, #{nowAt}) &gt; #{startAt}
          GROUP BY agent_id
        ) ps ON ps.agent_id = a.id
        WHERE a.tenant_id = #{tenantId} AND a.deleted = 0
        <if test="agentId != null">AND a.id = #{agentId}</if>
        <if test="skillGroupId != null">AND EXISTS (SELECT 1 FROM cc_skill_group_member selected_member WHERE selected_member.tenant_id = a.tenant_id AND selected_member.agent_id = a.id AND selected_member.skill_group_id = #{skillGroupId} AND selected_member.deleted = 0)</if>
        <if test="keyword != null and keyword != ''">AND (a.agent_code LIKE CONCAT('%', #{keyword}, '%') OR a.agent_name LIKE CONCAT('%', #{keyword}, '%') OR sip.extension LIKE CONCAT('%', #{keyword}, '%'))</if>
        GROUP BY a.id, a.agent_code, a.agent_name, sip.extension, cs.handled_count, cs.inbound_answered_count,
                 cs.outbound_answered_count, cs.completed_count, cs.missed_count, cs.total_talk_seconds, cs.average_talk_seconds,
                 cs.average_response_seconds, ps.online_seconds, ps.not_ready_seconds, ps.after_call_seconds
        ORDER BY handledCount DESC, a.agent_code ASC
        </script>
        """)
    List<AgentReportResponse> selectAgents(@Param("tenantId") String tenantId,
                                           @Param("startAt") LocalDateTime startAt,
                                           @Param("endAt") LocalDateTime endAt,
                                           @Param("nowAt") LocalDateTime nowAt,
                                           @Param("agentId") Long agentId,
                                           @Param("skillGroupId") Long skillGroupId,
                                           @Param("keyword") String keyword);

    @Select("""
        SELECT id, previous_status AS previousStatus, status, source,
               business_call_id AS businessCallId, started_at AS startedAt, ended_at AS endedAt,
               GREATEST(0, TIMESTAMPDIFF(SECOND, GREATEST(started_at, #{startAt}),
                   LEAST(COALESCE(ended_at, #{nowAt}), #{endAt}))) AS durationSeconds
        FROM cc_agent_presence_log
        WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
          AND started_at < #{endAt} AND COALESCE(ended_at, #{nowAt}) > #{startAt}
        ORDER BY started_at DESC, id DESC
        """)
    Page<AgentPresenceLogResponse> selectAgentPresenceLogs(Page<AgentPresenceLogResponse> page,
                                                            @Param("tenantId") String tenantId,
                                                            @Param("agentId") Long agentId,
                                                            @Param("startAt") LocalDateTime startAt,
                                                            @Param("endAt") LocalDateTime endAt,
                                                            @Param("nowAt") LocalDateTime nowAt);

    @Select("""
        SELECT leg.id, leg.business_call_id AS businessCallId, session.direction,
               CASE WHEN session.direction = 'INBOUND' THEN session.caller_number ELSE session.called_number END AS customerNumber,
               agent.agent_name AS agentName,
               (SELECT sip.extension FROM cc_agent_extension extension
                JOIN cc_sip_account sip ON sip.tenant_id = extension.tenant_id
                     AND sip.id = extension.sip_account_id AND sip.deleted = 0
                WHERE extension.tenant_id = leg.tenant_id AND extension.agent_id = leg.agent_id
                  AND extension.deleted = 0 ORDER BY extension.id ASC LIMIT 1) AS agentExtension,
               session.handling_queue_name AS queueName, leg.leg_state AS callStatus,
               COALESCE(leg.ringing_at, leg.answered_at, leg.create_time) AS startedAt,
               leg.answered_at AS answeredAt, leg.ended_at AS endedAt,
               CASE WHEN leg.answered_at IS NULL OR leg.ringing_at IS NULL THEN 0
                    ELSE GREATEST(0, TIMESTAMPDIFF(SECOND, leg.ringing_at, leg.answered_at)) END AS waitSeconds,
               CASE WHEN leg.answered_at IS NULL THEN 0
                    ELSE GREATEST(0, TIMESTAMPDIFF(SECOND, leg.answered_at, COALESCE(leg.ended_at, #{nowAt}))) END AS talkSeconds,
               leg.hangup_cause AS hangupCause
        FROM cc_call_leg leg
        LEFT JOIN cc_call_session session ON session.tenant_id = leg.tenant_id AND session.id = leg.session_id
        LEFT JOIN cc_agent agent ON agent.tenant_id = leg.tenant_id AND agent.id = leg.agent_id AND agent.deleted = 0
        WHERE leg.tenant_id = #{tenantId} AND leg.agent_id = #{agentId}
          AND COALESCE(leg.ringing_at, leg.answered_at, leg.create_time) >= #{startAt}
          AND COALESCE(leg.ringing_at, leg.answered_at, leg.create_time) < #{endAt}
        ORDER BY COALESCE(leg.ringing_at, leg.answered_at, leg.create_time) DESC, leg.id DESC
        """)
    Page<CallDetailResponse> selectAgentCalls(Page<CallDetailResponse> page,
                                               @Param("tenantId") String tenantId,
                                               @Param("agentId") Long agentId,
                                               @Param("startAt") LocalDateTime startAt,
                                               @Param("endAt") LocalDateTime endAt,
                                               @Param("nowAt") LocalDateTime nowAt);

    @Select("""
        <script>
        SELECT q.id AS queueId, q.queue_code AS queueCode, q.queue_name AS queueName, sg.group_name AS skillGroupName,
               COUNT(fact.id) AS enteredCount,
               COALESCE(SUM(fact.outcome = 'ANSWERED'), 0) AS answeredCount,
               COALESCE(SUM(fact.outcome = 'ABANDONED'), 0) AS abandonedCount,
               COALESCE(SUM(fact.outcome = 'TIMEOUT'), 0) AS timeoutCount,
               COALESCE(ROUND(SUM(fact.outcome = 'ANSWERED') * 100.0 / NULLIF(COUNT(fact.id), 0), 2), 0) AS answerRate,
               COALESCE(ROUND(SUM(fact.outcome = 'ABANDONED') * 100.0 / NULLIF(COUNT(fact.id), 0), 2), 0) AS abandonRate,
               COALESCE(ROUND(AVG(CASE WHEN fact.outcome = 'ANSWERED' THEN fact.wait_seconds END)), 0) AS averageWaitSeconds,
               COALESCE(MAX(CASE WHEN fact.outcome = 'ANSWERED' THEN fact.wait_seconds END), 0) AS maximumWaitSeconds,
               COALESCE(ROUND(SUM(fact.outcome = 'ANSWERED' AND fact.wait_seconds &lt;= 20) * 100.0
                    / NULLIF(COUNT(fact.id), 0), 2), 0) AS serviceLevel
        FROM cc_call_queue q
        LEFT JOIN cc_skill_group sg ON sg.tenant_id = q.tenant_id AND sg.id = q.skill_group_id AND sg.deleted = 0
        LEFT JOIN cc_queue_entry_fact fact ON fact.tenant_id = q.tenant_id AND fact.queue_id = q.id
             AND fact.entered_at &gt;= #{startAt} AND fact.entered_at &lt; #{endAt}
        WHERE q.tenant_id = #{tenantId} AND q.deleted = 0
        <if test="queueId != null">AND q.id = #{queueId}</if>
        <if test="skillGroupId != null">AND q.skill_group_id = #{skillGroupId}</if>
        <if test="keyword != null and keyword != ''">AND (q.queue_code LIKE CONCAT('%', #{keyword}, '%') OR q.queue_name LIKE CONCAT('%', #{keyword}, '%'))</if>
        GROUP BY q.id, q.queue_code, q.queue_name, sg.group_name
        ORDER BY enteredCount DESC, q.queue_code ASC
        </script>
        """)
    List<QueueReportResponse> selectQueues(@Param("tenantId") String tenantId,
                                           @Param("startAt") LocalDateTime startAt,
                                           @Param("endAt") LocalDateTime endAt,
                                           @Param("queueId") Long queueId,
                                           @Param("skillGroupId") Long skillGroupId,
                                           @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT COUNT(DISTINCT member.id)
        FROM cc_outbound_member member
        JOIN cc_outbound_task task ON task.tenant_id = member.tenant_id AND task.id = member.task_id AND task.deleted = 0
        WHERE member.tenant_id = #{tenantId} AND member.deleted = 0
        <if test="taskId != null">AND task.id = #{taskId}</if>
        <if test="taskType != null and taskType != ''">AND task.task_type = #{taskType}</if>
        <if test="keyword != null and keyword != ''">
          AND (task.task_name LIKE CONCAT('%', #{keyword}, '%') OR task.task_code LIKE CONCAT('%', #{keyword}, '%')
               OR member.customer_name LIKE CONCAT('%', #{keyword}, '%') OR member.phone_number LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        </script>
        """)
    Long selectOutboundMemberCount(@Param("tenantId") String tenantId,
                                   @Param("taskId") Long taskId,
                                   @Param("taskType") String taskType,
                                   @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT COUNT(DISTINCT member.id)
        FROM cc_outbound_member member
        JOIN cc_outbound_task task ON task.tenant_id = member.tenant_id AND task.id = member.task_id AND task.deleted = 0
        WHERE member.tenant_id = #{tenantId} AND member.deleted = 0 AND COALESCE(member.attempt_count, 0) = 0
        <if test="taskId != null">AND task.id = #{taskId}</if>
        <if test="taskType != null and taskType != ''">AND task.task_type = #{taskType}</if>
        <if test="keyword != null and keyword != ''">
          AND (task.task_name LIKE CONCAT('%', #{keyword}, '%') OR task.task_code LIKE CONCAT('%', #{keyword}, '%')
               OR member.customer_name LIKE CONCAT('%', #{keyword}, '%') OR member.phone_number LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        </script>
        """)
    Long selectOutboundUndialedMemberCount(@Param("tenantId") String tenantId,
                                            @Param("taskId") Long taskId,
                                            @Param("taskType") String taskType,
                                            @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT COUNT(*) AS attemptCount,
               COUNT(DISTINCT attempt.member_id) AS dialedMemberCount,
               COALESCE(SUM(attempt.answered_at IS NOT NULL), 0) AS answeredCount,
               COUNT(DISTINCT CASE WHEN attempt.result_code IN ('INTERESTED', 'TRANSFERRED') THEN attempt.member_id END) AS businessSuccessCount,
               COALESCE(SUM(attempt.attempt_no &gt; 1), 0) AS retryAttemptCount,
               COALESCE(SUM(attempt.billable_seconds), 0) AS totalTalkSeconds,
               COALESCE(ROUND(COUNT(*) * 1.0 / NULLIF(COUNT(DISTINCT attempt.member_id), 0), 2), 0) AS averageAttempts,
               COALESCE(ROUND(SUM(attempt.answered_at IS NOT NULL) * 100.0 / NULLIF(COUNT(*), 0), 2), 0) AS answerRate,
               COALESCE(ROUND(COUNT(DISTINCT CASE WHEN attempt.result_code IN ('INTERESTED', 'TRANSFERRED') THEN attempt.member_id END) * 100.0
                    / NULLIF(COUNT(DISTINCT CASE WHEN attempt.answered_at IS NOT NULL THEN attempt.member_id END), 0), 2), 0) AS conversionRate
        FROM cc_outbound_attempt attempt
        JOIN cc_outbound_task task ON task.tenant_id = attempt.tenant_id AND task.id = attempt.task_id AND task.deleted = 0
        WHERE attempt.tenant_id = #{tenantId} AND attempt.deleted = 0
          AND attempt.started_at &gt;= #{startAt} AND attempt.started_at &lt; #{endAt}
        <if test="taskId != null">AND task.id = #{taskId}</if>
        <if test="taskType != null and taskType != ''">AND task.task_type = #{taskType}</if>
        <if test="resultCode != null and resultCode != ''">AND COALESCE(attempt.result_code, attempt.suggested_result_code) = #{resultCode}</if>
        <if test="keyword != null and keyword != ''">
          AND (task.task_name LIKE CONCAT('%', #{keyword}, '%') OR attempt.customer_name LIKE CONCAT('%', #{keyword}, '%')
               OR attempt.phone_number LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        </script>
        """)
    OutboundReportSummaryResponse selectOutboundSummary(@Param("tenantId") String tenantId,
                                                         @Param("startAt") LocalDateTime startAt,
                                                         @Param("endAt") LocalDateTime endAt,
                                                         @Param("taskId") Long taskId,
                                                         @Param("taskType") String taskType,
                                                         @Param("resultCode") String resultCode,
                                                         @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT CASE WHEN #{granularity} = 'HOUR' THEN DATE_FORMAT(attempt.started_at, '%Y-%m-%d %H:00')
                    WHEN #{granularity} = 'MONTH' THEN DATE_FORMAT(attempt.started_at, '%Y-%m')
                    ELSE DATE_FORMAT(attempt.started_at, '%Y-%m-%d') END AS bucket,
               COUNT(*) AS attemptCount,
               COALESCE(SUM(attempt.answered_at IS NOT NULL), 0) AS answeredCount,
               COUNT(DISTINCT CASE WHEN attempt.result_code IN ('INTERESTED', 'TRANSFERRED') THEN attempt.member_id END) AS businessSuccessCount
        FROM cc_outbound_attempt attempt
        JOIN cc_outbound_task task ON task.tenant_id = attempt.tenant_id AND task.id = attempt.task_id AND task.deleted = 0
        WHERE attempt.tenant_id = #{tenantId} AND attempt.deleted = 0
          AND attempt.started_at &gt;= #{startAt} AND attempt.started_at &lt; #{endAt}
        <if test="taskId != null">AND task.id = #{taskId}</if>
        <if test="taskType != null and taskType != ''">AND task.task_type = #{taskType}</if>
        <if test="resultCode != null and resultCode != ''">AND COALESCE(attempt.result_code, attempt.suggested_result_code) = #{resultCode}</if>
        <if test="keyword != null and keyword != ''">
          AND (task.task_name LIKE CONCAT('%', #{keyword}, '%') OR attempt.customer_name LIKE CONCAT('%', #{keyword}, '%')
               OR attempt.phone_number LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        GROUP BY CASE WHEN #{granularity} = 'HOUR' THEN DATE_FORMAT(attempt.started_at, '%Y-%m-%d %H:00')
                      WHEN #{granularity} = 'MONTH' THEN DATE_FORMAT(attempt.started_at, '%Y-%m')
                      ELSE DATE_FORMAT(attempt.started_at, '%Y-%m-%d') END
        ORDER BY bucket
        </script>
        """)
    List<OutboundTrendPointResponse> selectOutboundTrend(@Param("tenantId") String tenantId,
                                                          @Param("startAt") LocalDateTime startAt,
                                                          @Param("endAt") LocalDateTime endAt,
                                                          @Param("granularity") String granularity,
                                                          @Param("taskId") Long taskId,
                                                          @Param("taskType") String taskType,
                                                          @Param("resultCode") String resultCode,
                                                          @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT COALESCE(attempt.result_code, attempt.suggested_result_code,
                 CASE WHEN attempt.answered_at IS NOT NULL THEN 'CONNECTED'
                      WHEN attempt.hangup_cause = 'USER_BUSY' THEN 'BUSY'
                      WHEN attempt.hangup_cause IN ('NO_ANSWER', 'NO_USER_RESPONSE', 'ORIGINATOR_CANCEL') THEN 'NO_ANSWER'
                      WHEN attempt.hangup_cause IN ('UNALLOCATED_NUMBER', 'INVALID_NUMBER_FORMAT') THEN 'INVALID_NUMBER'
                      ELSE 'FAILED' END) AS category,
               COUNT(*) AS count
        FROM cc_outbound_attempt attempt
        JOIN cc_outbound_task task ON task.tenant_id = attempt.tenant_id AND task.id = attempt.task_id AND task.deleted = 0
        WHERE attempt.tenant_id = #{tenantId} AND attempt.deleted = 0
          AND attempt.started_at &gt;= #{startAt} AND attempt.started_at &lt; #{endAt}
        <if test="taskId != null">AND task.id = #{taskId}</if>
        <if test="taskType != null and taskType != ''">AND task.task_type = #{taskType}</if>
        <if test="resultCode != null and resultCode != ''">AND COALESCE(attempt.result_code, attempt.suggested_result_code) = #{resultCode}</if>
        <if test="keyword != null and keyword != ''">
          AND (task.task_name LIKE CONCAT('%', #{keyword}, '%') OR attempt.customer_name LIKE CONCAT('%', #{keyword}, '%')
               OR attempt.phone_number LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        GROUP BY category ORDER BY count DESC
        </script>
        """)
    List<CallDistributionResponse> selectOutboundDistribution(@Param("tenantId") String tenantId,
                                                               @Param("startAt") LocalDateTime startAt,
                                                               @Param("endAt") LocalDateTime endAt,
                                                               @Param("taskId") Long taskId,
                                                               @Param("taskType") String taskType,
                                                               @Param("resultCode") String resultCode,
                                                               @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT task.id AS taskId, task.task_name AS taskName, task.task_type AS taskType, task.status,
               COALESCE(member_stats.member_count, 0) AS memberCount,
               COALESCE(attempt_stats.dialed_member_count, 0) AS dialedMemberCount,
               COALESCE(attempt_stats.attempt_count, 0) AS attemptCount,
               COALESCE(attempt_stats.answered_count, 0) AS answeredCount,
               COALESCE(attempt_stats.business_success_count, 0) AS businessSuccessCount,
               COALESCE(ROUND(attempt_stats.answered_count * 100.0 / NULLIF(attempt_stats.attempt_count, 0), 2), 0) AS answerRate,
               COALESCE(ROUND(attempt_stats.business_success_count * 100.0 / NULLIF(attempt_stats.answered_member_count, 0), 2), 0) AS conversionRate
        FROM cc_outbound_task task
        LEFT JOIN (
          SELECT task_id, COUNT(*) AS member_count
          FROM cc_outbound_member WHERE tenant_id = #{tenantId} AND deleted = 0 GROUP BY task_id
        ) member_stats ON member_stats.task_id = task.id
        LEFT JOIN (
          SELECT task_id, COUNT(*) AS attempt_count, COUNT(DISTINCT member_id) AS dialed_member_count,
                 SUM(answered_at IS NOT NULL) AS answered_count,
                 COUNT(DISTINCT CASE WHEN result_code IN ('INTERESTED', 'TRANSFERRED') THEN member_id END) AS business_success_count,
                 COUNT(DISTINCT CASE WHEN answered_at IS NOT NULL THEN member_id END) AS answered_member_count
          FROM cc_outbound_attempt
          WHERE tenant_id = #{tenantId} AND deleted = 0 AND started_at &gt;= #{startAt} AND started_at &lt; #{endAt}
          GROUP BY task_id
        ) attempt_stats ON attempt_stats.task_id = task.id
        WHERE task.tenant_id = #{tenantId} AND task.deleted = 0
        <if test="taskId != null">AND task.id = #{taskId}</if>
        <if test="taskType != null and taskType != ''">AND task.task_type = #{taskType}</if>
        <if test="keyword != null and keyword != ''">
          AND (task.task_name LIKE CONCAT('%', #{keyword}, '%') OR task.task_code LIKE CONCAT('%', #{keyword}, '%')
               OR EXISTS (SELECT 1 FROM cc_outbound_member keyword_member
                    WHERE keyword_member.tenant_id = task.tenant_id AND keyword_member.task_id = task.id
                      AND keyword_member.deleted = 0 AND (keyword_member.customer_name LIKE CONCAT('%', #{keyword}, '%')
                           OR keyword_member.phone_number LIKE CONCAT('%', #{keyword}, '%'))))
        </if>
        ORDER BY attemptCount DESC, task.create_time DESC
        </script>
        """)
    List<OutboundTaskReportResponse> selectOutboundTasks(@Param("tenantId") String tenantId,
                                                          @Param("startAt") LocalDateTime startAt,
                                                          @Param("endAt") LocalDateTime endAt,
                                                          @Param("taskId") Long taskId,
                                                          @Param("taskType") String taskType,
                                                          @Param("keyword") String keyword);

    @Select("""
        <script>
        SELECT attempt.id, attempt.task_id AS taskId, task.task_name AS taskName, task.task_type AS taskType,
               attempt.customer_name AS customerName, attempt.phone_number AS phoneNumber,
               agent.agent_name AS agentName, attempt.attempt_no AS attemptNo, attempt.status,
               COALESCE(attempt.result_code, attempt.suggested_result_code) AS resultCode,
               attempt.started_at AS startedAt, attempt.answered_at AS answeredAt, attempt.ended_at AS endedAt,
               attempt.duration_seconds AS durationSeconds, attempt.billable_seconds AS billableSeconds,
               attempt.hangup_cause AS hangupCause, attempt.failure_category AS failureCategory
        FROM cc_outbound_attempt attempt
        JOIN cc_outbound_task task ON task.tenant_id = attempt.tenant_id AND task.id = attempt.task_id AND task.deleted = 0
        LEFT JOIN cc_agent agent ON agent.tenant_id = attempt.tenant_id AND agent.id = attempt.agent_id AND agent.deleted = 0
        WHERE attempt.tenant_id = #{tenantId} AND attempt.deleted = 0
          AND attempt.started_at &gt;= #{startAt} AND attempt.started_at &lt; #{endAt}
        <if test="taskId != null">AND task.id = #{taskId}</if>
        <if test="taskType != null and taskType != ''">AND task.task_type = #{taskType}</if>
        <if test="resultCode != null and resultCode != ''">AND COALESCE(attempt.result_code, attempt.suggested_result_code) = #{resultCode}</if>
        <if test="keyword != null and keyword != ''">
          AND (task.task_name LIKE CONCAT('%', #{keyword}, '%') OR attempt.customer_name LIKE CONCAT('%', #{keyword}, '%')
               OR attempt.phone_number LIKE CONCAT('%', #{keyword}, '%') OR agent.agent_name LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        ORDER BY attempt.started_at DESC, attempt.id DESC
        </script>
        """)
    Page<OutboundAttemptDetailResponse> selectOutboundAttempts(Page<OutboundAttemptDetailResponse> page,
                                                                @Param("tenantId") String tenantId,
                                                                @Param("startAt") LocalDateTime startAt,
                                                                @Param("endAt") LocalDateTime endAt,
                                                                @Param("taskId") Long taskId,
                                                                @Param("taskType") String taskType,
                                                                @Param("resultCode") String resultCode,
                                                                @Param("keyword") String keyword);
}
