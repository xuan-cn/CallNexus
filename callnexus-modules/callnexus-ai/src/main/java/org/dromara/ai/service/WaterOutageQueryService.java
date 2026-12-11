package org.dromara.ai.service;

import org.dromara.ai.service.model.WaterOutageQueryResult;

/**
 * 停水信息查询：供 AI 业务子流程调用。
 * 优先查本地生效停水台账（含欠费停水导入户号），再回落供水对接 outage。
 */
public interface WaterOutageQueryService {

    /** 停水信息 · GET /api/v1/water/outage */
    WaterOutageQueryResult queryOutage(String accountNo);
}
