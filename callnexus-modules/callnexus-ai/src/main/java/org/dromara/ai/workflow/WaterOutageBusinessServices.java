package org.dromara.ai.workflow;

import org.dromara.ai.service.WaterOutageQueryService;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Descriptor;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Result;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Status;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class WaterOutageBusinessServices {

    @Bean
    AiWorkflowBusinessService waterOutageQuery(ObjectProvider<WaterOutageQueryService> outage) {
        return new OutageCapability(
            new Descriptor(
                "query_water_outage",
                "查询停水信息",
                Map.of("accountNo", "户号"),
                Map.of("summary", "允许播报的查询摘要")
            ),
            outage::getIfAvailable
        );
    }

    record OutageCapability(Descriptor descriptor,
                            java.util.function.Supplier<WaterOutageQueryService> outage)
        implements AiWorkflowBusinessService {
        @Override
        public Result query(Map<String, String> inputs) {
            String account = inputs.getOrDefault("accountNo", "").strip();
            if (!account.matches("[0-9]{1,64}")) {
                return new Result(Status.NEEDS_INPUT);
            }
            String tenant = TenantHelper.getTenantId();
            if (tenant == null || tenant.isBlank()) {
                return new Result(Status.TEMP_FAILURE);
            }
            WaterOutageQueryService service = outage.get();
            if (service == null) {
                return new Result(Status.TEMP_FAILURE);
            }
            var result = service.queryOutage(account);
            if (result == null || !result.ok()) {
                return new Result(Status.TEMP_FAILURE);
            }
            if (result.restored()) {
                return new Result(Status.SUCCESS, Map.of(
                    "summary", result.speakableSummary() == null
                        ? "该户停水已恢复。"
                        : result.speakableSummary()
                ));
            }
            if (!result.hasOutage()) {
                return new Result(Status.NOT_FOUND, Map.of(
                    "summary", result.speakableSummary() == null
                        ? "未查到生效中的停水信息。"
                        : result.speakableSummary()
                ));
            }
            return new Result(Status.SUCCESS, Map.of(
                "summary", result.speakableSummary() == null
                    ? "查到该户有停水信息。"
                    : result.speakableSummary()
            ));
        }
    }
}
