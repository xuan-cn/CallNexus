package org.dromara.customer.water.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.water.domain.WaterIntegrationConfig;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.dromara.customer.water.mapper.WaterIntegrationConfigMapper;
import org.dromara.customer.water.mapper.WaterTicketDispatchMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 二级工单进度补偿：对未办结/未终止的推送记录主动 queryStatus，
 * 降低仅依赖客户回调时进度卡住的概率。MOCK 下保留本地态（不自动推进）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WaterDispatchStatusSyncService {

    private final WaterTicketDispatchMapper dispatchMapper;
    private final WaterIntegrationConfigMapper configMapper;
    private final WaterIntegrationService waterIntegrationService;

    @Scheduled(fixedDelay = 60000, initialDelay = 20000)
    public void scheduledSync() {
        try {
            TenantHelper.ignore(() -> {
                List<WaterIntegrationConfig> configs = configMapper.selectList(
                    new LambdaQueryWrapper<WaterIntegrationConfig>().last("LIMIT 20"));
                for (WaterIntegrationConfig config : configs) {
                    if (config.getTenantId() == null || config.getTenantId().isBlank()) {
                        continue;
                    }
                    TenantHelper.dynamic(config.getTenantId(), this::syncOpenDispatches);
                }
                return null;
            });
        } catch (Exception ex) {
            log.warn("供水二级进度补偿调度失败: {}", ex.getMessage());
        }
    }

    /** @return 成功同步条数 */
    public int syncOpenDispatches() {
        List<WaterTicketDispatch> open = dispatchMapper.selectList(new LambdaQueryWrapper<WaterTicketDispatch>()
            .notIn(WaterTicketDispatch::getDispatchStatus, List.of("办结", "已办结", "终止", "已终止"))
            .isNotNull(WaterTicketDispatch::getTicketNo)
            .orderByAsc(WaterTicketDispatch::getUpdateTime)
            .last("LIMIT 50"));
        AtomicInteger ok = new AtomicInteger();
        for (WaterTicketDispatch item : open) {
            if (!StringUtils.hasText(item.getTicketNo())) {
                continue;
            }
            try {
                waterIntegrationService.queryStatus(item.getTicketNo(), item.getExternalTicketNo());
                ok.incrementAndGet();
            } catch (Exception ex) {
                log.debug("同步二级进度失败 ticketNo={}: {}", item.getTicketNo(), ex.getMessage());
            }
        }
        if (ok.get() > 0) {
            log.info("供水二级进度补偿完成 {}/{}", ok.get(), open.size());
        }
        return ok.get();
    }
}
