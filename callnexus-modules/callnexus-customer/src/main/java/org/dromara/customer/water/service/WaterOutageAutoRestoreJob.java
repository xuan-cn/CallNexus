package org.dromara.customer.water.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.water.domain.WaterOutageNotice;
import org.dromara.customer.water.mapper.WaterOutageNoticeMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;

/** 计划/临时停水在预计恢复满 48 小时后自动复水，并生成复水通知。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WaterOutageAutoRestoreJob {

    private final WaterOutageNoticeMapper noticeMapper;
    private final WaterOutageService waterOutageService;

    @Scheduled(fixedDelay = 60000, initialDelay = 25000)
    public void scan() {
        Date deadline = new Date(System.currentTimeMillis() - 48L * 60 * 60 * 1000);
        List<WaterOutageNotice> due = TenantHelper.ignore(() -> noticeMapper.selectList(Wrappers.<WaterOutageNotice>lambdaQuery()
            .eq(WaterOutageNotice::getStatus, "ACTIVE")
            .in(WaterOutageNotice::getTemplateCode, List.of("PLANNED", "TEMPORARY"))
            .and(w -> w.le(WaterOutageNotice::getEndTime, deadline)
                .or(noEnd -> noEnd.isNull(WaterOutageNotice::getEndTime)
                    .isNotNull(WaterOutageNotice::getStartTime)
                    .le(WaterOutageNotice::getStartTime, deadline)))
            .last("LIMIT 50")));
        for (WaterOutageNotice notice : due) {
            if (notice.getId() == null || notice.getTenantId() == null) {
                continue;
            }
            try {
                TenantHelper.dynamic(notice.getTenantId(), () -> waterOutageService.restore(notice.getId(), "AUTO"));
            } catch (Exception exception) {
                log.warn("auto restore outage failed, noticeId={}, tenantId={}", notice.getId(), notice.getTenantId(), exception);
            }
        }
    }
}
