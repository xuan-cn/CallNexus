package org.dromara.ai.workflow;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class AiWorkflowTemplateResolverTest {
    private final AiWorkflowTemplateResolver resolver = new AiWorkflowTemplateResolver();

    @Test
    void shouldRenderOnlyTheRequestedCallbackFieldAndHandleMissingData() {
        Map<String, Object> fields = Map.of("callback.title", "设备故障", "callback.content", "设备未启动\n联系12345678");
        assertThat(resolver.resolve("关于{{callback.title}}，解决了吗？", fields)).isEqualTo("关于设备故障，解决了吗？");
        assertThat(resolver.resolve("{{callback.content}}", fields)).isEqualTo("设备未启动 联系（号码已隐藏）");
        assertThat(resolver.resolve("{{callback.content}}", Map.of("callback.title", "服务咨询"))).isEqualTo("服务咨询");
        assertThat(resolver.resolve("{{callback.title}}", Map.of())).isEqualTo("相关事项");
    }

    @Test
    void shouldGenerateCustomerSalutationFromNameAndGender() {
        Map<String, Object> variables = Map.of("customer.name", "张三", "customer.gender", "MALE");

        assertThat(resolver.resolve("您好{{customer.salutation}}", variables)).isEqualTo("您好张三先生");
        assertThat(resolver.resolve("性别：{{customer.gender}}", variables)).isEqualTo("性别：男");
    }
}
