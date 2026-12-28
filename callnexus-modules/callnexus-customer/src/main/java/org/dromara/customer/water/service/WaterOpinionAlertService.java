package org.dromara.customer.water.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.water.domain.WaterOpinionAlert;
import org.dromara.customer.water.domain.WaterOpinionRule;
import org.dromara.customer.water.domain.dto.WaterOpinionDtos;
import org.dromara.customer.water.mapper.WaterOpinionAlertMapper;
import org.dromara.customer.water.mapper.WaterOpinionRuleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class WaterOpinionAlertService {
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final Set<String> METRICS = Set.of(
        "COMPLAIN_BURST", "REPAIR_BURST", "OUTAGE_BURST", "CONSULT_BURST",
        "TOPIC_HOT", "UNSAT_COUNT", "RESEND_COUNT", "COMPLAIN_DAY_RISE"
    );
    private static final Set<String> WINDOWS = Set.of("H2", "DAY");
    private static final Set<String> GROUPS = Set.of("DISTRICT", "TOPIC", "ALL");
    private static final Set<String> HANDLE_STATUS = Set.of("ACKNOWLEDGED", "TRANSFERRED", "CLOSED");
    private static final Map<String, String> BIZ_LABELS = Map.ofEntries(
        Map.entry("pipelineFault", "管道故障"),
        Map.entry("noWaterOrLowPressure", "无水、水压小"),
        Map.entry("waterShutoffAssistance", "协助停水"),
        Map.entry("waterFeeQuery", "水费咨询"),
        Map.entry("outageQuery", "停水咨询"),
        Map.entry("consult", "业务咨询"),
        Map.entry("feedback", "信息反馈"),
        Map.entry("repair", "业务报修"),
        Map.entry("complaint", "业务投诉")
    );

    private final WaterOpinionRuleMapper ruleMapper;
    private final WaterOpinionAlertMapper alertMapper;
    private final TicketMapper ticketMapper;
    private final WaterDistrictCatalog districtCatalog;

    public Map<String, Object> overview() {
        ensureDefaultRules();
        List<WaterOpinionAlert> open = alertMapper.selectList(Wrappers.<WaterOpinionAlert>lambdaQuery()
            .ne(WaterOpinionAlert::getStatus, "CLOSED")
            .orderByDesc(WaterOpinionAlert::getTriggeredAt)
            .last("LIMIT 20"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("watchCount", countOpen("WATCH"));
        result.put("warnCount", countOpen("WARN"));
        result.put("urgentCount", countOpen("URGENT"));
        result.put("openCount", alertMapper.selectCount(Wrappers.<WaterOpinionAlert>lambdaQuery()
            .ne(WaterOpinionAlert::getStatus, "CLOSED")));
        result.put("latest", open);
        result.put("briefing", briefing(LocalDate.now()));
        return result;
    }

    public List<WaterOpinionRule> rules() {
        ensureDefaultRules();
        return ruleMapper.selectList(Wrappers.<WaterOpinionRule>lambdaQuery()
            .orderByDesc(WaterOpinionRule::getEnabled)
            .orderByAsc(WaterOpinionRule::getId));
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOpinionRule saveRule(WaterOpinionDtos.RuleSaveRequest request) {
        if (request == null || !StringUtils.hasText(request.getRuleName())) {
            throw new ServiceException("请填写规则名称");
        }
        String metric = upper(request.getMetricCode());
        String window = upper(request.getWindowType());
        String groupBy = upper(request.getGroupBy());
        if (!METRICS.contains(metric)) {
            throw new ServiceException("不支持的预警指标");
        }
        if (!WINDOWS.contains(window)) {
            throw new ServiceException("不支持的扫描窗口");
        }
        if (!GROUPS.contains(groupBy)) {
            throw new ServiceException("不支持的统计维度");
        }
        WaterOpinionRule rule = request.getId() == null ? new WaterOpinionRule() : requireRule(request.getId());
        rule.setRuleName(request.getRuleName().trim());
        rule.setMetricCode(metric);
        rule.setWindowType(window);
        rule.setGroupBy(groupBy);
        rule.setWatchThreshold(nvl(request.getWatchThreshold()));
        rule.setWarnThreshold(nvl(request.getWarnThreshold()));
        rule.setUrgentThreshold(nvl(request.getUrgentThreshold()));
        rule.setRiseRate(request.getRiseRate());
        rule.setMinBaseline(request.getMinBaseline());
        rule.setEnabled(request.getEnabled() == null || request.getEnabled());
        rule.setRemark(blankToNull(request.getRemark()));
        if (rule.getId() == null) {
            ruleMapper.insert(rule);
        } else if (ruleMapper.updateById(rule) != 1) {
            throw new ServiceException("规则已被其他人修改，请刷新后重试");
        }
        return rule;
    }

    public TableDataInfo<WaterOpinionAlert> alerts(WaterOpinionDtos.AlertQuery query, PageQuery pageQuery) {
        WaterOpinionDtos.AlertQuery safe = query == null ? new WaterOpinionDtos.AlertQuery() : query;
        Page<WaterOpinionAlert> page = alertMapper.selectPage(pageQuery.build(), Wrappers.<WaterOpinionAlert>lambdaQuery()
            .eq(StringUtils.hasText(safe.getStatus()), WaterOpinionAlert::getStatus, safe.getStatus())
            .eq(StringUtils.hasText(safe.getAlertLevel()), WaterOpinionAlert::getAlertLevel, safe.getAlertLevel())
            .eq(StringUtils.hasText(safe.getMetricCode()), WaterOpinionAlert::getMetricCode, safe.getMetricCode())
            .and(StringUtils.hasText(safe.getKeyword()), w -> w
                .like(WaterOpinionAlert::getRuleName, safe.getKeyword())
                .or()
                .like(WaterOpinionAlert::getDistrict, safe.getKeyword())
                .or()
                .like(WaterOpinionAlert::getBizTopic, safe.getKeyword())
                .or()
                .like(WaterOpinionAlert::getSummary, safe.getKeyword()))
            .orderByDesc(WaterOpinionAlert::getTriggeredAt));
        return new TableDataInfo<>(page.getRecords(), page.getTotal());
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> scan() {
        ensureDefaultRules();
        LocalDateTime now = LocalDateTime.now();
        List<Ticket> tickets = listRecentTickets(now.minusDays(8), now);
        List<WaterOpinionRule> rules = ruleMapper.selectList(Wrappers.<WaterOpinionRule>lambdaQuery()
            .eq(WaterOpinionRule::getEnabled, true));
        int created = 0;
        int updated = 0;
        for (WaterOpinionRule rule : rules) {
            ScanWindow window = windowOf(rule, now);
            List<Bucket> buckets = bucketsOf(rule, tickets, window);
            for (Bucket bucket : buckets) {
                String level = levelOf(rule, bucket);
                if (level == null) {
                    continue;
                }
                boolean inserted = upsertAlert(rule, window, bucket, level, now);
                if (inserted) {
                    created++;
                } else {
                    updated++;
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scannedAt", now.toString());
        result.put("created", created);
        result.put("updated", updated);
        result.put("openCount", alertMapper.selectCount(Wrappers.<WaterOpinionAlert>lambdaQuery()
            .ne(WaterOpinionAlert::getStatus, "CLOSED")));
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOpinionAlert handle(Long id, WaterOpinionDtos.HandleRequest request) {
        WaterOpinionAlert alert = requireAlert(id);
        if ("CLOSED".equals(alert.getStatus())) {
            throw new ServiceException("已关闭的预警不能再处置");
        }
        String status = upper(request == null ? null : request.getStatus());
        if (!HANDLE_STATUS.contains(status)) {
            throw new ServiceException("不支持的处置状态");
        }
        String remark = request == null ? "" : blankTo(request.getRemark(), "");
        if (("TRANSFERRED".equals(status) || "CLOSED".equals(status)) && !StringUtils.hasText(remark)) {
            throw new ServiceException("转办或关闭请填写说明");
        }
        LocalDateTime now = LocalDateTime.now();
        String operator = operatorName();
        Long userId = LoginHelper.getUserId();
        if ("ACKNOWLEDGED".equals(status) || "TRANSFERRED".equals(status)) {
            alert.setAcknowledgedBy(userId);
            alert.setAcknowledgedName(operator);
            alert.setAcknowledgedAt(now);
        }
        if ("TRANSFERRED".equals(status)) {
            String target = request == null ? "" : blankTo(request.getTransferredTo(), "");
            if (!StringUtils.hasText(target)) {
                throw new ServiceException("请填写转办对象");
            }
            alert.setTransferredTo(target.trim());
            alert.setTransferredAt(now);
        }
        if ("CLOSED".equals(status)) {
            alert.setClosedBy(userId);
            alert.setClosedName(operator);
            alert.setClosedAt(now);
        }
        alert.setStatus(status);
        if (StringUtils.hasText(remark)) {
            alert.setHandleRemark(remark.trim());
        }
        if (alertMapper.updateById(alert) != 1) {
            throw new ServiceException("预警已被其他人处理，请刷新后重试");
        }
        return alert;
    }

    public Map<String, Object> briefing(LocalDate day) {
        LocalDate target = day == null ? LocalDate.now() : day;
        LocalDateTime begin = target.atStartOfDay();
        LocalDateTime end = target.plusDays(1).atStartOfDay();
        List<WaterOpinionAlert> rows = alertMapper.selectList(Wrappers.<WaterOpinionAlert>lambdaQuery()
            .ge(WaterOpinionAlert::getTriggeredAt, begin)
            .lt(WaterOpinionAlert::getTriggeredAt, end)
            .orderByDesc(WaterOpinionAlert::getAlertLevel)
            .orderByDesc(WaterOpinionAlert::getTriggeredAt));
        long watch = rows.stream().filter(r -> "WATCH".equals(r.getAlertLevel())).count();
        long warn = rows.stream().filter(r -> "WARN".equals(r.getAlertLevel())).count();
        long urgent = rows.stream().filter(r -> "URGENT".equals(r.getAlertLevel())).count();
        long open = rows.stream().filter(r -> !"CLOSED".equals(r.getStatus())).count();
        StringBuilder text = new StringBuilder();
        text.append(target).append(" 舆情前置预警简报：共 ").append(rows.size())
            .append(" 条，关注 ").append(watch)
            .append("、预警 ").append(warn)
            .append("、紧急 ").append(urgent)
            .append("，未关闭 ").append(open).append(" 条。");
        rows.stream().limit(8).forEach(row -> text.append(" ")
            .append(levelLabel(row.getAlertLevel())).append("：")
            .append(blankTo(row.getSummary(), row.getRuleName())).append("。"));
        if (rows.isEmpty()) {
            text.append(" 当日尚未形成需盯防的异常聚集。");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("day", target.toString());
        result.put("total", rows.size());
        result.put("watchCount", watch);
        result.put("warnCount", warn);
        result.put("urgentCount", urgent);
        result.put("openCount", open);
        result.put("text", text.toString());
        result.put("items", rows);
        return result;
    }

    private void ensureDefaultRules() {
        Long count = ruleMapper.selectCount(Wrappers.<WaterOpinionRule>lambdaQuery());
        if (count != null && count > 0) {
            return;
        }
        insertRule("片区投诉近2小时聚集", "COMPLAIN_BURST", "H2", "DISTRICT", 2, 3, 5, null, "同片区短时投诉升高");
        insertRule("片区报修近2小时聚集", "REPAIR_BURST", "H2", "DISTRICT", 4, 6, 10, null, "同片区短时报修升高");
        insertRule("片区停水咨询近2小时聚集", "OUTAGE_BURST", "H2", "DISTRICT", 3, 5, 8, null, "同片区短时停水咨询升高");
        insertRule("片区咨询近2小时聚集", "CONSULT_BURST", "H2", "DISTRICT", 8, 12, 20, null, "咨询类单独统计，避免冲淡投诉");
        insertRule("主题当日热点", "TOPIC_HOT", "DAY", "TOPIC", 6, 10, 15, null, "同一主题当日连续居前");
        insertRule("当日不满意上升", "UNSAT_COUNT", "DAY", "ALL", 2, 4, 6, null, "办理满意度恶化");
        insertRule("当日二次流转上升", "RESEND_COUNT", "DAY", "ALL", 2, 4, 6, null, "重发或二次流转上升");
        insertRule("当日投诉高于近7日", "COMPLAIN_DAY_RISE", "DAY", "DISTRICT", 3, 5, 8, bd(50), "当日投诉相对近7日同时段升高");
    }

    private void insertRule(String name, String metric, String window, String groupBy,
                            int watch, int warn, int urgent, BigDecimal riseRate, String remark) {
        WaterOpinionRule rule = new WaterOpinionRule();
        rule.setRuleName(name);
        rule.setMetricCode(metric);
        rule.setWindowType(window);
        rule.setGroupBy(groupBy);
        rule.setWatchThreshold(BigDecimal.valueOf(watch));
        rule.setWarnThreshold(BigDecimal.valueOf(warn));
        rule.setUrgentThreshold(BigDecimal.valueOf(urgent));
        rule.setRiseRate(riseRate);
        rule.setMinBaseline(riseRate == null ? null : BigDecimal.valueOf(2));
        rule.setEnabled(true);
        rule.setRemark(remark);
        ruleMapper.insert(rule);
    }

    private List<Ticket> listRecentTickets(LocalDateTime begin, LocalDateTime end) {
        Date beginDate = Date.from(begin.atZone(ZONE).toInstant());
        Date endDate = Date.from(end.atZone(ZONE).toInstant());
        return ticketMapper.selectList(Wrappers.<Ticket>lambdaQuery()
            .select(
                Ticket::getId,
                Ticket::getTicketNo,
                Ticket::getBizCategory,
                Ticket::getBizTopic,
                Ticket::getDistrict,
                Ticket::getCallReason,
                Ticket::getOutageHit,
                Ticket::getCloseSatisfaction,
                Ticket::getResentFlag,
                Ticket::getCreateTime
            )
            .ge(Ticket::getCreateTime, beginDate)
            .le(Ticket::getCreateTime, endDate));
    }

    private ScanWindow windowOf(WaterOpinionRule rule, LocalDateTime now) {
        if ("H2".equals(rule.getWindowType())) {
            return new ScanWindow(now.minusHours(2), now, now.minusHours(4), now.minusHours(2), now.minusDays(7), now);
        }
        LocalDateTime dayBegin = now.toLocalDate().atStartOfDay();
        return new ScanWindow(dayBegin, now, dayBegin.minusDays(1), dayBegin, dayBegin.minusDays(7), dayBegin);
    }

    private List<Bucket> bucketsOf(WaterOpinionRule rule, List<Ticket> tickets, ScanWindow window) {
        Map<String, Bucket> map = new LinkedHashMap<>();
        for (Ticket ticket : tickets) {
            if (!matchesMetric(rule.getMetricCode(), ticket) || ticket.getCreateTime() == null) {
                continue;
            }
            LocalDateTime created = LocalDateTime.ofInstant(ticket.getCreateTime().toInstant(), ZONE);
            String district = districtCatalog.normalize(ticket.getDistrict());
            String category = labelOf(ticket.getBizCategory(), "未分类");
            String topic = labelOf(ticket.getBizTopic(), category);
            String dimKey = dimKey(rule.getGroupBy(), district, category, topic);
            Bucket bucket = map.computeIfAbsent(dimKey, key -> new Bucket(key, district, category, topic));
            if (!created.isBefore(window.currentBegin()) && !created.isAfter(window.currentEnd())) {
                bucket.current.add(ticket);
            }
            if (!created.isBefore(window.baselineBegin()) && created.isBefore(window.baselineEnd())) {
                bucket.baseline++;
            }
            if (!created.isBefore(window.avgBegin()) && created.isBefore(window.avgEnd())) {
                bucket.weekCount++;
            }
        }
        return new ArrayList<>(map.values());
    }

    private String levelOf(WaterOpinionRule rule, Bucket bucket) {
        BigDecimal current = BigDecimal.valueOf(bucket.current.size());
        if (current.compareTo(nvl(rule.getWatchThreshold())) < 0) {
            return null;
        }
        if (rule.getRiseRate() != null) {
            BigDecimal baseline = baselineOf(rule, bucket);
            if (baseline.compareTo(nvl(rule.getMinBaseline())) < 0) {
                // 小样本只看绝对件数
            } else {
                BigDecimal rise = current.subtract(baseline)
                    .multiply(BigDecimal.valueOf(100))
                    .divide(baseline.max(BigDecimal.ONE), 2, RoundingMode.HALF_UP);
                if (rise.compareTo(rule.getRiseRate()) < 0) {
                    return null;
                }
            }
        }
        if (current.compareTo(nvl(rule.getUrgentThreshold())) >= 0) {
            return "URGENT";
        }
        if (current.compareTo(nvl(rule.getWarnThreshold())) >= 0) {
            return "WARN";
        }
        return "WATCH";
    }

    private BigDecimal baselineOf(WaterOpinionRule rule, Bucket bucket) {
        if ("DAY".equals(rule.getWindowType())) {
            return BigDecimal.valueOf(bucket.weekCount)
                .divide(BigDecimal.valueOf(7), 2, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(bucket.baseline);
    }

    private boolean upsertAlert(WaterOpinionRule rule, ScanWindow window, Bucket bucket, String level, LocalDateTime now) {
        WaterOpinionAlert existing = alertMapper.selectOne(Wrappers.<WaterOpinionAlert>lambdaQuery()
            .eq(WaterOpinionAlert::getRuleId, rule.getId())
            .eq(WaterOpinionAlert::getDimKey, bucket.dimKey)
            .ne(WaterOpinionAlert::getStatus, "CLOSED")
            .last("LIMIT 1"));
        BigDecimal current = BigDecimal.valueOf(bucket.current.size());
        BigDecimal baseline = baselineOf(rule, bucket);
        BigDecimal changeRate = baseline.compareTo(BigDecimal.ZERO) <= 0
            ? null
            : current.subtract(baseline).multiply(BigDecimal.valueOf(100)).divide(baseline, 2, RoundingMode.HALF_UP);
        String summary = summaryOf(rule, bucket, current, baseline, level);
        if (existing == null) {
            WaterOpinionAlert alert = new WaterOpinionAlert();
            fillAlert(alert, rule, window, bucket, current, baseline, changeRate, level, summary, now);
            alert.setStatus("OPEN");
            alertMapper.insert(alert);
            return true;
        }
        fillAlert(existing, rule, window, bucket, current, baseline, changeRate, level, summary, now);
        alertMapper.updateById(existing);
        return false;
    }

    private void fillAlert(WaterOpinionAlert alert, WaterOpinionRule rule, ScanWindow window, Bucket bucket,
                           BigDecimal current, BigDecimal baseline, BigDecimal changeRate,
                           String level, String summary, LocalDateTime now) {
        alert.setRuleId(rule.getId());
        alert.setRuleName(rule.getRuleName());
        alert.setMetricCode(rule.getMetricCode());
        alert.setWindowType(rule.getWindowType());
        alert.setWindowStart(window.currentBegin());
        alert.setWindowEnd(window.currentEnd());
        alert.setDimKey(bucket.dimKey);
        alert.setDistrict("ALL".equals(rule.getGroupBy()) ? "全市" : bucket.district);
        alert.setBizCategory("TOPIC".equals(rule.getGroupBy()) ? null : bucket.category);
        alert.setBizTopic("TOPIC".equals(rule.getGroupBy()) ? bucket.topic : null);
        alert.setCurrentValue(current);
        alert.setBaselineValue(baseline);
        alert.setChangeRate(changeRate);
        alert.setAlertLevel(level);
        alert.setTicketCount(bucket.current.size());
        alert.setTicketIds(joinIds(bucket.current));
        alert.setTicketNos(joinNos(bucket.current));
        alert.setSummary(summary);
        if (alert.getTriggeredAt() == null) {
            alert.setTriggeredAt(now);
        }
    }

    private boolean matchesMetric(String metric, Ticket ticket) {
        String category = labelOf(ticket.getBizCategory(), "");
        return switch (metric) {
            case "COMPLAIN_BURST", "COMPLAIN_DAY_RISE" -> "业务投诉".equals(category);
            case "REPAIR_BURST" -> "业务报修".equals(category);
            case "CONSULT_BURST" -> "业务咨询".equals(category);
            case "OUTAGE_BURST" -> isOutage(ticket);
            case "TOPIC_HOT" -> true;
            case "UNSAT_COUNT" -> "不满意".equals(blankTo(ticket.getCloseSatisfaction(), ""));
            case "RESEND_COUNT" -> "是".equals(blankTo(ticket.getResentFlag(), ""));
            default -> false;
        };
    }

    private boolean isOutage(Ticket ticket) {
        if (Boolean.TRUE.equals(ticket.getOutageHit())) {
            return true;
        }
        String text = (blankTo(ticket.getBizCategory(), "") + " " + blankTo(ticket.getBizTopic(), "")
            + " " + blankTo(ticket.getCallReason(), "")).toLowerCase(Locale.ROOT);
        return text.contains("停水") || text.contains("outage");
    }

    private String dimKey(String groupBy, String district, String category, String topic) {
        if ("TOPIC".equals(groupBy)) {
            return "TOPIC|" + topic;
        }
        if ("ALL".equals(groupBy)) {
            return "ALL";
        }
        return "DISTRICT|" + district + "|" + category;
    }

    private String summaryOf(WaterOpinionRule rule, Bucket bucket, BigDecimal current, BigDecimal baseline, String level) {
        String where = "TOPIC".equals(rule.getGroupBy())
            ? "主题「" + bucket.topic + "」"
            : ("ALL".equals(rule.getGroupBy()) ? "全市" : bucket.district + " / " + bucket.category);
        String window = "H2".equals(rule.getWindowType()) ? "近2小时" : "当日";
        String rise = baseline.compareTo(BigDecimal.ZERO) > 0
            ? "，对比量 " + baseline.stripTrailingZeros().toPlainString()
            : "";
        return levelLabel(level) + "：" + where + window + " " + current.stripTrailingZeros().toPlainString()
            + " 件" + rise;
    }

    private long countOpen(String level) {
        Long count = alertMapper.selectCount(Wrappers.<WaterOpinionAlert>lambdaQuery()
            .eq(WaterOpinionAlert::getAlertLevel, level)
            .ne(WaterOpinionAlert::getStatus, "CLOSED"));
        return count == null ? 0L : count;
    }

    private WaterOpinionRule requireRule(Long id) {
        WaterOpinionRule rule = ruleMapper.selectById(id);
        if (rule == null) {
            throw new ServiceException("预警规则不存在");
        }
        return rule;
    }

    private WaterOpinionAlert requireAlert(Long id) {
        WaterOpinionAlert alert = alertMapper.selectById(id);
        if (alert == null) {
            throw new ServiceException("预警记录不存在");
        }
        return alert;
    }

    private String joinIds(List<Ticket> tickets) {
        return tickets.stream().limit(30).map(t -> String.valueOf(t.getId())).reduce((a, b) -> a + "," + b).orElse("");
    }

    private String joinNos(List<Ticket> tickets) {
        return tickets.stream().limit(30).map(t -> blankTo(t.getTicketNo(), String.valueOf(t.getId())))
            .reduce((a, b) -> a + "," + b).orElse("");
    }

    private String labelOf(String raw, String fallback) {
        if (!StringUtils.hasText(raw)) {
            return fallback;
        }
        String text = raw.trim();
        return BIZ_LABELS.getOrDefault(text, text);
    }

    private String operatorName() {
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getNickname())) {
                return user.getNickname().trim();
            }
        } catch (Exception ignored) {
            // fall through
        }
        String username = LoginHelper.getUsername();
        return StringUtils.hasText(username) ? username : "坐席";
    }

    private static String levelLabel(String level) {
        return switch (blankTo(level, "")) {
            case "URGENT" -> "紧急";
            case "WARN" -> "预警";
            default -> "关注";
        };
    }

    private static BigDecimal nvl(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal bd(int value) {
        return BigDecimal.valueOf(value);
    }

    private static String upper(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankTo(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private record ScanWindow(LocalDateTime currentBegin, LocalDateTime currentEnd,
                              LocalDateTime baselineBegin, LocalDateTime baselineEnd,
                              LocalDateTime avgBegin, LocalDateTime avgEnd) {
    }

    private static final class Bucket {
        private final String dimKey;
        private final String district;
        private final String category;
        private final String topic;
        private final List<Ticket> current = new ArrayList<>();
        private int baseline;
        private int weekCount;

        private Bucket(String dimKey, String district, String category, String topic) {
            this.dimKey = dimKey;
            this.district = district;
            this.category = category;
            this.topic = topic;
        }
    }
}
