package org.dromara.ai.service.model;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;

public record GuidedCallPolicy(boolean protect, int maxQuestions, boolean handoffOnLimit,
                               boolean autoEnd, Mode consultation, Mode query, Mode ticket,
                               int waitSeconds, int retries, boolean interruptible,
                               String question, String farewell, String mediaId, String guidance) {
    public enum Mode { ASK, DIRECT, SMART, OFF }

    public static final GuidedCallPolicy DEFAULT = new GuidedCallPolicy(true, 2, false,
        false, Mode.ASK, Mode.ASK, Mode.ASK, 5, 0, true,
        "请问还有其他需要帮助的吗？", "感谢您的来电，再见！", null, "");

    public static GuidedCallPolicy read(String json) {
        return json == null || json.isBlank() ? DEFAULT : JsonUtils.parseObject(json, GuidedCallPolicy.class);
    }

    public void validate() {
        if (maxQuestions < 1 || maxQuestions > 5 || waitSeconds < 2 || waitSeconds > 30 || retries < 0 || retries > 2
            || consultation == null || query == null || ticket == null) throw new ServiceException("采集次数或通话结束策略配置不正确");
        if (question == null || question.isBlank() || question.length() > 150
            || farewell == null || farewell.isBlank() || farewell.length() > 200) {
            throw new ServiceException("请检查结束询问和结束语");
        }
        if (mediaId != null && !mediaId.matches("[1-9][0-9]{0,18}")) throw new ServiceException("结束媒体编号无效");
        if (mediaId != null) {
            try {
                Long.parseLong(mediaId);
            } catch (NumberFormatException e) {
                throw new ServiceException("结束媒体编号无效");
            }
        }
    }

    public String instructions() {
        String text = protect ? "\n采集追问时在 askingField 填本轮要询问的模板字段编码，非追问不填。已知字段不要再问，允许明确更正或补充更细信息。每个字段最多询问" + maxQuestions + "次。" : "";
        if (!autoEnd) return text;
        return text + "\n当前具体咨询已答复且没有待办理事项时用 CHECK_MORE 替代 CHAT，保留完整答复，ticketKind 填 simple，不自行追加结束询问或告别。标题和摘要由挂机后的工单分析生成。"
            + "仅客户明确不再办理或告别时用 END_CALL，confirmationQuote 必须原样复制客户本轮整句。仅确认、感谢、含新需求或业务未完成不得结束。"
            + "智能结束模式下本轮答复后明确无需继续时可在 CHECK_MORE 中标记 finishAfterReply=true。"
            + (guidance == null ? "" : "\n结束判断口径：" + guidance);
    }
}
