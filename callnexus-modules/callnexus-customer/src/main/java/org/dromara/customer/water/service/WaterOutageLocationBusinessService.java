package org.dromara.customer.water.service;

import lombok.RequiredArgsConstructor;
import org.dromara.ai.workflow.AiWorkflowBusinessService;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.water.mapper.WaterOutageNoticeMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

@Component
@RequiredArgsConstructor
public class WaterOutageLocationBusinessService implements AiWorkflowBusinessService {
    private static final Descriptor DESCRIPTOR = new Descriptor("query_outage_notice_by_location", "按地点查询本地停水公告",
        Map.of("location", "小区、街道或带片区的完整地点名称"), Map.of("announcement", "公开公告正文"));
    private final WaterOutageNoticeMapper notices;

    @Override
    public Descriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    @Transactional(readOnly = true)
    public Result query(Map<String, String> inputs) {
        String location = inputs.getOrDefault("location", "").strip();
        if (location.isEmpty() || location.codePointCount(0, location.length()) > 160) {
            return new Result(Status.NEEDS_INPUT);
        }
        String tenantId = TenantHelper.getTenantId();
        if (tenantId == null || tenantId.isBlank()) return new Result(Status.TEMP_FAILURE);

        var keys = notices.findPublicLocationKeys(tenantId, location);
        if (keys.isEmpty()) return new Result(Status.NOT_FOUND);
        if (keys.size() > 1) return new Result(Status.NEEDS_INPUT);
        String announcement = notices.findPublicAnnouncementForLocation(tenantId, location, keys.get(0));
        if (announcement == null || announcement.isBlank()) {
            return new Result(Status.NOT_FOUND);
        }
        return new Result(Status.SUCCESS, Map.of("announcement", announcement.strip()));
    }
}
