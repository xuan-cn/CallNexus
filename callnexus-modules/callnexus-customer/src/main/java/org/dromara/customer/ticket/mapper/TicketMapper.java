package org.dromara.customer.ticket.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.annotation.DataColumn;
import org.dromara.common.mybatis.annotation.DataPermission;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.customer.ticket.domain.Ticket;

import java.util.List;

public interface TicketMapper extends BaseMapperPlus<Ticket, Ticket> {

    @Select("""
        <script>
        SELECT t.id AS ticketId, d.dept_name AS departmentName
        FROM cc_ticket t
        JOIN cc_ticket_routing_result r ON r.tenant_id = t.tenant_id AND r.ticket_id = t.id
        JOIN cc_ticket_routing_department rd ON rd.tenant_id = r.tenant_id
          AND rd.department_code = COALESCE(r.confirmed_code, r.recommended_code)
        JOIN sys_dept d ON d.tenant_id = rd.tenant_id AND d.dept_id = rd.system_dept_id
        WHERE t.deleted = 0 AND rd.enabled = 1 AND d.status = '0' AND d.del_flag = '0'
          AND t.id IN
          <foreach collection="ticketIds" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<RoutingSuggestion> selectRoutingSuggestions(@Param("ticketIds") List<Long> ticketIds);

    record RoutingSuggestion(Long ticketId, String departmentName) { }

    @Select("""
        SELECT r.confirmed_code AS confirmedCode, d.dept_name AS departmentName,
               CASE WHEN d.dept_id IS NOT NULL THEN rd.external_department_code ELSE NULL END AS externalCode
        FROM cc_ticket_routing_result r
        LEFT JOIN cc_ticket_routing_department rd ON rd.tenant_id = r.tenant_id
          AND rd.department_code = COALESCE(r.confirmed_code, r.recommended_code) AND rd.enabled = 1
        LEFT JOIN sys_dept d ON d.tenant_id = r.tenant_id AND d.dept_id = rd.system_dept_id
          AND d.status = '0' AND d.del_flag = '0'
        WHERE r.tenant_id = #{tenantId} AND r.ticket_id = #{ticketId}
          AND COALESCE(r.confirmed_code, r.recommended_code) IS NOT NULL
        """)
    DispatchDepartment selectDispatchDepartment(@Param("tenantId") String tenantId, @Param("ticketId") Long ticketId);

    record DispatchDepartment(String confirmedCode, String departmentName, String externalCode) { }

    @Select("""
        SELECT category_field AS categoryField, topic_field AS topicField, region_field AS regionField,
               reason_field AS reasonField, account_field AS accountField, phone_field AS phoneField
        FROM cc_ticket_routing_policy WHERE template_id = #{templateId} AND tenant_id = #{tenantId}
        """)
    TicketBusinessFields selectTicketBusinessFields(@Param("tenantId") String tenantId, @Param("templateId") Long templateId);

    /** 模板表单 fieldCode → 工单基础信息列；未配置的字段留空字符串 */
    record TicketBusinessFields(String categoryField, String topicField, String regionField,
                                String reasonField, String accountField, String phoneField) { }

    @Select("""
        <script>
        SELECT t.id AS ticketId, f.field_code AS fieldCode, o.option_value AS optionValue,
               o.option_label AS optionLabel, p.category_field AS categoryField, p.topic_field AS topicField
        FROM cc_ticket t
        LEFT JOIN cc_ticket_routing_policy p ON p.tenant_id = t.tenant_id AND p.template_id = t.template_id
        JOIN cc_form_field f ON f.tenant_id = t.tenant_id AND f.template_id = t.template_id AND f.deleted = 0
        JOIN cc_form_field_option o ON o.tenant_id = f.tenant_id AND o.field_id = f.id AND o.deleted = 0
        WHERE t.deleted = 0 AND t.id IN
          <foreach collection="ticketIds" item="id" open="(" separator="," close=")">#{id}</foreach>
          AND (o.option_value = t.biz_category OR o.option_value = t.biz_topic)
          AND (f.field_code = p.category_field OR f.field_code = p.topic_field
              OR f.field_code IN ('bizCategory', 'level1', 'bizTopic', 'level2'))
        </script>
        """)
    List<TicketBusinessOption> selectTicketBusinessOptions(@Param("ticketIds") List<Long> ticketIds);

    record TicketBusinessOption(Long ticketId, String fieldCode, String optionValue, String optionLabel,
                                String categoryField, String topicField) { }

    @DataPermission({
        @DataColumn(key = "deptName", value = "create_dept"),
        @DataColumn(key = "userName", value = "create_by")
    })
    default Page<Ticket> selectDataScopePage(Page<Ticket> page, Wrapper<Ticket> wrapper) {
        return selectPage(page, wrapper);
    }

    /** 工单列表默认排序分页（ORDER BY 在 TicketMapper.xml） */
    @DataPermission({
        @DataColumn(key = "deptName", value = "create_dept"),
        @DataColumn(key = "userName", value = "create_by")
    })
    Page<Ticket> selectDataScopePageOrdered(@Param("page") Page<Ticket> page,
                                            @Param(Constants.WRAPPER) Wrapper<Ticket> queryWrapper);

    /** 未登录场景：带默认排序的分页 */
    Page<Ticket> selectPageOrdered(@Param("page") Page<Ticket> page,
                                   @Param(Constants.WRAPPER) Wrapper<Ticket> queryWrapper);

    /**
     * 带二级「当前节点」条件的分页。
     * filterMode：READY_CLOSE_VISIT | NOT_PUSHED | EXACT；节点文案由 Java 常量传入，XML 不写死中文。
     */
    @DataPermission({
        @DataColumn(key = "deptName", value = "create_dept"),
        @DataColumn(key = "userName", value = "create_by")
    })
    Page<Ticket> selectDataScopePageByDispatch(@Param("page") Page<Ticket> page,
                                               @Param(Constants.WRAPPER) Wrapper<Ticket> queryWrapper,
                                               @Param("filterMode") String filterMode,
                                               @Param("exactStatus") String exactStatus,
                                               @Param("readyStatuses") List<String> readyStatuses);

    @DataPermission({
        @DataColumn(key = "deptName", value = "create_dept"),
        @DataColumn(key = "userName", value = "create_by")
    })
    default Ticket selectDataScopeById(Long id) {
        return selectOne(new LambdaQueryWrapper<Ticket>().eq(Ticket::getId, id));
    }
}
