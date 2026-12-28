package org.dromara.customer.water.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 停水结束后仍可能未通水，复水由人工确认，不再按预计恢复时间自动复水。 */
@Slf4j
@Component
public class WaterOutageAutoRestoreJob {
}
