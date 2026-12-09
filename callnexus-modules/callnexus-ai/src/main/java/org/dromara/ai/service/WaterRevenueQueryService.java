package org.dromara.ai.service;

import org.dromara.ai.service.model.WaterBillResult;
import org.dromara.ai.service.model.WaterPayResult;
import org.dromara.ai.service.model.WaterUsageResult;
import org.dromara.ai.service.model.WaterUserInfoResult;

/**
 * 营收对接只读查询：供内部 AI / 业务子流程调用。
 * 鉴权与路径由供水对接配置（平台一）统一管理，调用方只传户号。
 * <p>
 * 返回值为 AI 侧查询 DTO（{@link org.dromara.ai.service.model}），
 * 不是 customer 模块的对接实体 / WaterDtos。
 */
public interface WaterRevenueQueryService {

    /** 用户基础信息 · GET /userInfo */
    WaterUserInfoResult queryUserInfo(String accountNo);

    /** 欠费信息 · GET /bill */
    WaterBillResult queryBill(String accountNo);

    /** 缴费记录 · GET /pay */
    WaterPayResult queryPay(String accountNo);

    /** 用水信息 · GET /waterBill */
    WaterUsageResult queryWaterUsage(String accountNo);
}
