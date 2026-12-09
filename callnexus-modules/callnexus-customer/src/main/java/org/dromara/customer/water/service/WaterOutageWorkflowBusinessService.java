package org.dromara.customer.water.service;

import lombok.RequiredArgsConstructor;
import org.dromara.ai.workflow.AiWorkflowBusinessService;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.water.mapper.WaterOutageNoticeMapper;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
@RequiredArgsConstructor
public class WaterOutageWorkflowBusinessService implements AiWorkflowBusinessService {
    private static final Descriptor DESCRIPTOR = new Descriptor("query_outage_notice", "按户号查询本地停水公告",
        Map.of("accountNo", "户号"), Map.of("announcement", "公开公告正文"));
    private final WaterOutageNoticeMapper notices;

    @Override
    public Descriptor descriptor() { return DESCRIPTOR; }

    @Override
    public Result query(Map<String, String> inputs) {
        String accountNo = inputs.get("accountNo");
        if (accountNo == null || !accountNo.matches("[0-9]{1,64}")) return new Result(Status.NEEDS_INPUT);
        String tenantId = TenantHelper.getTenantId();
        if (tenantId == null || tenantId.isBlank()) return new Result(Status.TEMP_FAILURE);
        String body = notices.findPublicAnnouncementForAccount(tenantId, accountNo);
        if (body == null || body.isBlank()) return new Result(Status.NOT_FOUND);
        return new Result(Status.SUCCESS, Map.of("announcement", body.strip()));
    }
}
