package org.dromara.customer.water.service;

import cn.idev.excel.ExcelWriter;
import cn.idev.excel.FastExcel;
import cn.idev.excel.write.metadata.WriteSheet;
import cn.idev.excel.metadata.data.WriteCellData;
import cn.idev.excel.write.handler.CellWriteHandler;
import cn.idev.excel.write.handler.SheetWriteHandler;
import cn.idev.excel.write.handler.context.CellWriteHandlerContext;
import cn.idev.excel.write.metadata.holder.WriteSheetHolder;
import cn.idev.excel.write.metadata.holder.WriteWorkbookHolder;
import cn.idev.excel.write.metadata.style.WriteCellStyle;
import cn.idev.excel.write.style.column.LongestMatchColumnWidthStyleStrategy;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.dromara.agent.domain.response.CallQueueMonitorOverviewResponse;
import org.dromara.agent.service.CallQueueMonitorService;
import org.dromara.ai.domain.AiRealtimeCallSession;
import org.dromara.ai.mapper.AiRealtimeCallSessionMapper;
import org.dromara.call.domain.CallRecord;
import org.dromara.call.domain.VoiceMailMessage;
import org.dromara.call.domain.response.DispatchExtensionStatusResponse;
import org.dromara.call.mapper.CallRecordMapper;
import org.dromara.call.mapper.VoiceMailMessageMapper;
import org.dromara.call.service.DispatchCallMonitorService;
import org.dromara.common.core.utils.file.FileUtils;
import org.dromara.common.excel.utils.ExcelUtil;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.form.domain.FormFieldOption;
import org.dromara.customer.form.mapper.FormFieldOptionMapper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.support.InternalTicketStageSupport;
import org.dromara.customer.ticket.support.TicketHandlePaths;
import org.dromara.customer.water.domain.WaterQueryLog;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.dromara.customer.water.mapper.WaterQueryLogMapper;
import org.dromara.customer.water.mapper.WaterTicketDispatchMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** 供水热线报表 / 大屏统计 */
@Service
@RequiredArgsConstructor
public class WaterHotlineStatsService {
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final List<String> FLOW_STAGES = List.of("待签收", "已签收", "派工", "进场", "处理中", "上报", "办结");
    private static final Map<String, String> REPORT_TITLES;
    private static final String WORK_STATS = "workstats";
    /** 切换报表菜单时复用近期工单查询，避免每张表都重新扫全年 */
    private static final long TICKET_CACHE_TTL_MS = 45_000L;
    private static final long OPTION_LABEL_CACHE_TTL_MS = 60_000L;
    private static final ConcurrentHashMap<String, CacheEntry<List<Ticket>>> TICKET_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, CacheEntry<List<WaterTicketDispatch>>> DISPATCH_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, CacheEntry<Map<String, String>>> OPTION_LABEL_CACHE = new ConcurrentHashMap<>();

    /** 表单选项编码 → 中文（字典未命中时兜底，避免总结/热点露出 camelCase） */
    private static final Map<String, String> BIZ_CODE_LABELS = Map.ofEntries(
        Map.entry("pipelineFault", "管道故障"),
        Map.entry("noWaterOrLowPressure", "无水、水压小"),
        Map.entry("waterShutoffAssistance", "协助停水"),
        Map.entry("waterFeeQuery", "水费咨询"),
        Map.entry("outageQuery", "停水咨询"),
        Map.entry("consult", "业务咨询"),
        Map.entry("feedback", "信息反馈"),
        Map.entry("repair", "业务报修"),
        Map.entry("complaint", "业务投诉"),
        Map.entry("eastDistrict", "城东区"),
        Map.entry("westDistrict", "城西区"),
        Map.entry("northDistrict", "城北区"),
        Map.entry("southDistrict", "城南新区"),
        Map.entry("other", "其他")
    );

    static {
        Map<String, String> titles = new LinkedHashMap<>();
        titles.put("traffic", "话务量一览");
        titles.put("ops", "话务运营");
        titles.put("detail", "办理事项详单");
        titles.put("ticket", "交办事项一览");
        titles.put("sla", "处置时效与回访");
        titles.put("topic", "业务专题");
        titles.put("daily", "客服日报");
        titles.put("ai", "AI效能分析");
        titles.put("flow", "工单分类与流转");
        titles.put("agent", "坐席绩效");
        titles.put(WORK_STATS, "工单统计分析");
        REPORT_TITLES = Collections.unmodifiableMap(titles);
    }

    private final TicketMapper ticketMapper;
    private final WaterTicketDispatchMapper dispatchMapper;
    private final CallRecordMapper callRecordMapper;
    private final VoiceMailMessageMapper voiceMailMessageMapper;
    private final WaterQueryLogMapper queryLogMapper;
    private final AiRealtimeCallSessionMapper aiRealtimeCallSessionMapper;
    private final FormFieldOptionMapper formFieldOptionMapper;
    private final WaterDistrictCatalog districtCatalog;
    private final InternalTicketStageSupport stageSupport;
    private final CallQueueMonitorService callQueueMonitorService;
    private final DispatchCallMonitorService dispatchCallMonitorService;

    public Map<String, Object> dashboard(LocalDate day) {
        LocalDate target = day == null ? LocalDate.now() : day;
        LocalDateTime begin = target.atStartOfDay();
        LocalDateTime end = target.atTime(LocalTime.MAX);
        List<Ticket> tickets = listTickets(begin, end);
        List<WaterTicketDispatch> dispatches = WaterTicketStats.mergeDispatches(tickets, listDispatches(tickets));
        Map<Long, WaterTicketDispatch> dispatchByTicket = indexDispatch(dispatches);

        CallTraffic traffic = callTraffic(begin, end);
        long leaveMsg = countLeaveMsg(begin, end);
        long aiRecv = countAiSessions(begin, end);
        Map<String, Long> categoryCount = countByCategory(tickets);
        long consult = categoryCount.getOrDefault("业务咨询", 0L) + countConsultOnlyQueries(tickets, begin, end);
        long repair = categoryCount.getOrDefault("业务报修", 0L);
        long feedback = categoryCount.getOrDefault("信息反馈", 0L);
        long complain = categoryCount.getOrDefault("业务投诉", 0L);
        long assign = tickets.stream().filter(this::isFormal).count();
        long finished = dispatches.stream().filter(d -> "办结".equals(d.getDispatchStatus())).count();
        long simpleFinish = countSimple(tickets);
        long toAgent = countToAgent(tickets, begin, end, aiRecv);
        SatAgg sat = calcSat(dispatches);
        long trafficBase = Math.max(consult + repair + feedback + complain, 1);
        boolean today = target.equals(LocalDate.now());
        String inboundLabel = today ? "今日呼入" : "当日呼入";
        String ticketLabel = today ? "今日工单" : "当日工单";
        long ticketTotal = tickets.size();
        long ticketOpen = tickets.stream().filter(t -> t.getTicketStatus() == TicketStatus.OPEN
            || t.getTicketStatus() == TicketStatus.PROCESSING).count();
        long ticketDone = tickets.stream().filter(t -> t.getTicketStatus() == TicketStatus.RESOLVED
            || t.getTicketStatus() == TicketStatus.CLOSED).count();
        long overtime = dispatches.stream().filter(d -> "超时".equals(d.getOvertime())).count();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("day", target.toString());
        result.put("source", "live");
        result.put("topKpis", List.of(
            kpi("inbound", inboundLabel, String.valueOf(traffic.inbound()), "通", "cyan",
                "有效 " + traffic.valid() + " · 无效 " + traffic.invalid()),
            kpi("ai", "智能体接待", String.valueOf(aiRecv), "通", "ok",
                "自助办结 " + simpleFinish + " · 转人工 " + toAgent),
            kpi("ticket", ticketLabel, String.valueOf(ticketTotal), "件", "warn",
                "交办 " + assign + " · 办结 " + finished),
            kpi("open", "在办工单", String.valueOf(ticketOpen), "件", "warn", "超时 " + overtime),
            kpi("repair", "业务报修", String.valueOf(repair), "通", "cyan", shareText(repair, trafficBase)),
            kpi("sat", "满意率", formatRate(sat.rate), "%", "ok", "不满意 " + sat.unsat + " · 未做 " + sat.noSat)
        ));
        Map<String, Object> ticketSummary = new LinkedHashMap<>();
        ticketSummary.put("total", ticketTotal);
        ticketSummary.put("assign", assign);
        ticketSummary.put("open", ticketOpen);
        ticketSummary.put("finished", Math.max(finished, ticketDone));
        ticketSummary.put("overtime", overtime);
        result.put("ticketSummary", ticketSummary);
        result.put("bizCategoryMix", categoryMix(consult, repair, feedback, complain));
        Map<String, Object> dailyTraffic = new LinkedHashMap<>();
        dailyTraffic.put("inbound", traffic.inbound());
        dailyTraffic.put("outbound", traffic.outbound());
        dailyTraffic.put("leaveMsg", leaveMsg);
        dailyTraffic.put("valid", traffic.valid());
        dailyTraffic.put("invalid", traffic.invalid());
        dailyTraffic.put("pending", tickets.stream().filter(t -> t.getTicketStatus() == TicketStatus.OPEN).count());
        dailyTraffic.put("consult", consult);
        dailyTraffic.put("repair", repair);
        dailyTraffic.put("feedback", feedback);
        dailyTraffic.put("complain", complain);
        result.put("dailyTraffic", dailyTraffic);
        result.put("aiBrief", List.of(
            Map.of("label", "智能客服接待量", "value", String.valueOf(aiRecv), "unit", "通"),
            Map.of("label", "直接办结", "value", String.valueOf(simpleFinish), "unit", "通"),
            Map.of("label", "转人工", "value", String.valueOf(toAgent), "unit", "通"),
            Map.of("label", "自助解决率", "value", formatRate(rate(simpleFinish, aiRecv)), "unit", "%"),
            Map.of("label", "转人工率", "value", formatRate(rate(toAgent, aiRecv)), "unit", "%")
        ));
        result.put("aiSummary", buildAiSummary(tickets, assign, aiRecv, leaveMsg, traffic));
        result.put("intentRank", intentRank(tickets));
        result.put("districts", districtRows(tickets, dispatchByTicket));
        result.put("callStatus", callStatus());
        result.put("ticketFlow", ticketFlow(dispatches));
        result.put("ticketList", watchTickets(tickets, dispatchByTicket));
        result.put("deptAssign", deptAssign(tickets, dispatchByTicket));
        result.put("ticketException", ticketException(tickets, dispatchByTicket));
        result.put("govItems", govItems(tickets, dispatchByTicket));
        result.put("satSummary", Map.of("rate", sat.rate, "unsat", sat.unsat, "noSat", sat.noSat));
        result.put("queryLogCount", countQueryLogs(begin, end));
        return result;
    }

    /** 大屏话务状态：坐席在岗、排队与当日接通，供实时刷新 */
    public Map<String, Object> callStatus() {
        long total = 0;
        long online = 0;
        long idle = 0;
        long talking = 0;
        long wrap = 0;
        long away = 0;
        try {
            List<DispatchExtensionStatusResponse> extensions = dispatchCallMonitorService.listExtensionStatuses();
            if (extensions != null) {
                for (DispatchExtensionStatusResponse ext : extensions) {
                    if (ext == null || ext.getAgentId() == null) {
                        continue;
                    }
                    total++;
                    String status = ext.getAgentPresenceStatus() == null
                        ? ""
                        : ext.getAgentPresenceStatus().trim().toUpperCase(Locale.ROOT);
                    switch (status) {
                        case "IDLE" -> {
                            online++;
                            idle++;
                        }
                        case "BUSY" -> {
                            online++;
                            talking++;
                        }
                        case "AFTER_CALL" -> {
                            online++;
                            wrap++;
                        }
                        default -> away++;
                    }
                }
            }
        } catch (Exception ignored) {
            // 分机状态不可用时回退队列监控
        }

        long waiting = 0;
        long ringing = 0;
        long entered = 0;
        long answered = 0;
        long abandoned = 0;
        long timeout = 0;
        long answerRate = 0;
        long abandonRate = 0;
        long avgWait = 0;
        long longestWait = 0;
        try {
            CallQueueMonitorOverviewResponse overview = callQueueMonitorService.overview();
            if (overview != null) {
                waiting = nz(overview.getCurrentWaitingCount());
                ringing = nz(overview.getCurrentRingingCount());
                entered = nz(overview.getTodayEnteredCount());
                answered = nz(overview.getTodayAnsweredCount());
                abandoned = nz(overview.getTodayAbandonedCount());
                timeout = nz(overview.getTodayTimeoutCount());
                answerRate = nz(overview.getAnswerRate());
                abandonRate = nz(overview.getAbandonRate());
                avgWait = nz(overview.getAverageWaitSeconds());
                longestWait = nz(overview.getLongestWaitSeconds());
                if (total == 0) {
                    total = nz(overview.getTotalAgentCount());
                    online = nz(overview.getOnlineAgentCount());
                    idle = nz(overview.getIdleAgentCount());
                    talking = nz(overview.getBusyAgentCount());
                    away = Math.max(0, total - online);
                }
            }
        } catch (Exception ignored) {
            // 队列监控不可用时仍返回坐席与话务底数
        }

        LocalDate today = LocalDate.now();
        CallTraffic traffic = callTraffic(today.atStartOfDay(), today.atTime(LocalTime.MAX));
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("total", total);
        status.put("online", online);
        status.put("idle", idle);
        status.put("talking", talking);
        status.put("wrap", wrap);
        status.put("away", away);
        status.put("waiting", waiting);
        status.put("ringing", ringing);
        status.put("entered", entered);
        status.put("answered", answered);
        status.put("abandoned", abandoned);
        status.put("timeout", timeout);
        status.put("answerRate", answerRate);
        status.put("abandonRate", abandonRate);
        status.put("avgWaitSeconds", avgWait);
        status.put("longestWaitSeconds", longestWait);
        status.put("inbound", traffic.inbound());
        status.put("valid", traffic.valid());
        status.put("invalid", traffic.invalid());
        status.put("outbound", traffic.outbound());
        status.put("connectRate", Math.round(rate(traffic.valid(), traffic.inbound())));
        return status;
    }

    private long nz(Long value) {
        return value == null ? 0L : value;
    }

    public Map<String, Object> report(String reportId, LocalDate beginDate, LocalDate endDate) {
        return report(reportId, beginDate, endDate, false);
    }

    /**
     * @param lite true=只要 KPI/趋势/总结，跳过年累计明细表（前端先渲染上方，再拉全量）
     */
    public Map<String, Object> report(String reportId, LocalDate beginDate, LocalDate endDate, boolean lite) {
        LocalDate end = endDate == null ? LocalDate.now() : endDate;
        LocalDate begin = beginDate == null ? end.withDayOfMonth(1) : beginDate;
        LocalDateTime beginAt = begin.atStartOfDay();
        LocalDateTime endAt = end.atTime(LocalTime.MAX);
        String id = reportId == null ? "daily" : reportId.trim().toLowerCase(Locale.ROOT);
        if (WORK_STATS.equals(id)) {
            return workStatsReport(begin, end);
        }

        // lite 不拉年累计；全量才按报表需要加载 YTD
        ReportWindows windows = buildWindows(begin, end);
        boolean needYtd = !lite && needsYtd(id);
        List<Ticket> ytdTickets = needYtd ? listTickets(windows.ytdBegin(), windows.curEnd()) : List.of();
        List<Ticket> tickets = needYtd
            ? filterTickets(ytdTickets, beginAt, endAt)
            : listTickets(beginAt, endAt);
        List<Ticket> momTickets = listTickets(windows.momBegin(), windows.momEnd());
        List<Ticket> yoyTickets = listTickets(windows.yoyBegin(), windows.yoyEnd());

        // 交办类才拉 dispatch；lite 只拉本期/环比/同比，不拉全年
        boolean needDispatch = needsDispatch(id);
        Map<Long, WaterTicketDispatch> allDispatch = Map.of();
        if (needDispatch) {
            List<Ticket> dispatchTickets = mergeTickets(needYtd ? ytdTickets : tickets, momTickets, yoyTickets)
                .stream()
                .filter(this::isFormal)
                .toList();
            List<WaterTicketDispatch> loaded = listDispatches(dispatchTickets);
            if (Set.of("ticket", "sla", "daily", "agent").contains(id)) {
                // 内部办理工单没有二级记录，按工单自身的办理结果折算
                loaded = WaterTicketStats.mergeDispatches(dispatchTickets, loaded);
            }
            allDispatch = indexDispatch(loaded);
        }
        List<WaterTicketDispatch> dispatches = needDispatch ? filterDispatches(allDispatch, tickets) : List.of();
        List<WaterTicketDispatch> momDispatches = needDispatch ? filterDispatches(allDispatch, momTickets) : List.of();
        List<WaterTicketDispatch> yoyDispatches = needDispatch ? filterDispatches(allDispatch, yoyTickets) : List.of();

        boolean needCallSnap = needsCallSnapshot(id);
        PeriodSpan span = periodSpan(beginAt, endAt);
        CallSnapshot curCalls = needCallSnap ? snapshotCalls(beginAt, endAt) : CallSnapshot.EMPTY;
        CallSnapshot momCalls = needCallSnap ? snapshotCalls(span.momBegin(), span.momEnd()) : CallSnapshot.EMPTY;
        CallSnapshot yoyCalls = needCallSnap ? snapshotCalls(span.yoyBegin(), span.yoyEnd()) : CallSnapshot.EMPTY;

        MetricNeed curNeed = metricNeed(id, true);
        MetricNeed cmpNeed = metricNeed(id, false);
        PeriodBundle curBundle = periodBundle(tickets, dispatches, beginAt, endAt, curNeed, curCalls);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reportId", id);
        result.put("beginDate", begin.toString());
        result.put("endDate", end.toString());
        result.put("source", "live");
        result.put("lite", lite);
        result.put("kpis", reportKpis(id, curBundle, tickets, dispatches, momTickets, momDispatches,
            yoyTickets, yoyDispatches, beginAt, endAt, cmpNeed, curCalls, momCalls, yoyCalls));
        if (lite) {
            // 明细表稍后由全量请求补齐；轻量报表也可直接给本期表
            if (needsYtd(id)) {
                result.put("sheet", sheet(REPORT_TITLES.getOrDefault(id, id), List.of(), List.of(), "明细加载中"));
            } else {
                result.put("sheet", reportSheet(id, tickets, indexDispatch(dispatches), begin, end,
                    ytdTickets, momTickets, allDispatch, curBundle, curCalls));
            }
        } else {
            result.put("sheet", reportSheet(id, tickets, indexDispatch(dispatches), begin, end,
                ytdTickets, momTickets, allDispatch, curBundle, curCalls));
        }
        result.put("trend", reportTrend(id, begin, end, tickets, yoyTickets, momTickets, curCalls, yoyCalls, momCalls));
        CallTraffic summaryTraffic = curNeed.traffic() ? curBundle.traffic() : new CallTraffic(0, 0, 0, 0, 0);
        long summaryLeave = curNeed.leave() ? curBundle.leaveMsg() : 0L;
        long summaryAi = curNeed.ai() ? curBundle.aiRecv() : 0L;
        String aiSummary = buildReportAiSummary(begin, end, tickets, curBundle.assign(), summaryAi, summaryLeave, summaryTraffic);
        result.put("aiSummary", aiSummary);
        result.put("agentSummary", aiSummary);
        return result;
    }

    private List<WaterTicketStats.Fact> workFacts(LocalDateTime begin, LocalDateTime end) {
        List<Ticket> tickets = listTickets(begin, end);
        Map<String, String> labels = bizOptionLabels();
        Map<String, String> districts = new HashMap<>();
        Map<Long, WaterTicketDispatch> merged = indexDispatch(WaterTicketStats.mergeDispatches(
            tickets, listDispatches(tickets.stream().filter(this::isFormal).toList())));
        List<WaterTicketStats.Fact> facts = new ArrayList<>(tickets.size());
        for (Ticket t : tickets) {
            String category = StringUtils.hasText(t.getBizCategory()) ? resolveBizLabel(t.getBizCategory(), labels) : "";
            String topic = StringUtils.hasText(t.getBizTopic()) ? resolveBizLabel(t.getBizTopic(), labels) : "";
            String district = districts.computeIfAbsent(defaultText(t.getDistrict(), ""), districtCatalog::normalize);
            facts.add(WaterTicketStats.fact(t, merged.get(t.getId()), category, topic, district));
        }
        return facts;
    }

    private List<WaterTicketStats.Fact> formalFacts(List<Ticket> tickets, Map<Long, WaterTicketDispatch> merged) {
        Map<String, String> labels = bizOptionLabels();
        return tickets.stream().filter(this::isFormal)
            .map(t -> WaterTicketStats.fact(t, merged.get(t.getId()), resolveBizLabel(t.getBizCategory(), labels), "-", "-"))
            .toList();
    }

    private Map<String, Object> repairMetric(List<Ticket> cur, List<WaterTicketDispatch> curD, List<Ticket> yoy,
                                             List<WaterTicketDispatch> yoyD, List<Ticket> mom, List<WaterTicketDispatch> momD) {
        return metric("repairRate", "抢修率",
            WaterTicketStats.agg(formalFacts(cur, indexDispatch(curD)), f -> true).repairRate(), "%",
            WaterTicketStats.agg(formalFacts(yoy, indexDispatch(yoyD)), f -> true).repairRate(),
            WaterTicketStats.agg(formalFacts(mom, indexDispatch(momD)), f -> true).repairRate());
    }

    private Map<String, Object> workStatsReport(LocalDate begin, LocalDate end) {
        LocalDateTime beginAt = begin.atStartOfDay();
        LocalDateTime endAt = end.atTime(LocalTime.MAX);
        PeriodSpan span = periodSpan(beginAt, endAt);
        List<WaterTicketStats.Fact> cur = workFacts(beginAt, endAt);
        List<Map<String, Object>> kpis = new ArrayList<>();
        for (WaterTicketStats.Kpi k : WaterTicketStats.kpis(List.of(cur,
            workFacts(span.yoyBegin(), span.yoyEnd()), workFacts(span.momBegin(), span.momEnd())))) {
            long[] v = k.values();
            long[] b = k.bases();
            if (!k.isRate()) {
                kpis.add(metric(k.key(), k.name(), v[0], k.unit(), v[1], v[2]));
                continue;
            }
            Map<String, Object> m = metric(k.key(), k.name(), rate(v[0], b[0]), k.unit(), rate(v[1], b[1]), rate(v[2], b[2]));
            String[][] keys = {{"current", ""}, {"yoyValue", "yoyDelta"}, {"momValue", "momDelta"}};
            for (int i = 0; i < 3; i++) {
                if (b[i] == 0) m.put(keys[i][0], WaterTicketStats.NONE);
                if (i > 0 && (b[0] == 0 || b[i] == 0)) m.put(keys[i][1], WaterTicketStats.NONE);
            }
            kpis.add(m);
        }
        List<Map<String, Object>> sections = WaterTicketStats.sections(cur, districtCatalog.labels());
        String summary = WaterTicketStats.summary(begin.equals(end) ? begin.toString() : begin + " 至 " + end, cur);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reportId", WORK_STATS);
        result.put("beginDate", begin.toString());
        result.put("endDate", end.toString());
        result.put("source", "live");
        result.put("lite", false);
        result.put("kpis", kpis);
        result.put("sheet", sections.get(0));
        result.put("sections", sections);
        result.put("trend", List.of());
        result.put("aiSummary", summary);
        result.put("agentSummary", summary);
        return result;
    }

    private static boolean needsYtd(String id) {
        return "traffic".equals(id) || "detail".equals(id) || "ticket".equals(id);
    }

    private static boolean needsDispatch(String id) {
        return "detail".equals(id) || "ticket".equals(id) || "sla".equals(id)
            || "daily".equals(id) || "flow".equals(id) || "agent".equals(id);
    }

    private static boolean needsCallSnapshot(String id) {
        return "traffic".equals(id) || "ops".equals(id) || "daily".equals(id) || "agent".equals(id);
    }

    /** current=true 含总结所需 leave/ai；对比窗口只保留 KPI 真正用到的指标 */
    private static MetricNeed metricNeed(String id, boolean current) {
        return switch (id) {
            // 未建单咨询只在本期算一次；环比/同比用类别工单数即可，少打查询流水
            case "traffic" -> new MetricNeed(true, current, false, false);
            case "ops" -> new MetricNeed(true, false, false, true);
            case "daily" -> new MetricNeed(true, true, true, true);
            case "ai" -> new MetricNeed(false, false, false, true);
            case "flow" -> new MetricNeed(false, false, false, false);
            case "agent" -> new MetricNeed(true, false, false, false);
            default -> MetricNeed.NONE;
        };
    }

    private ReportWindows buildWindows(LocalDate begin, LocalDate end) {
        LocalDateTime beginAt = begin.atStartOfDay();
        LocalDateTime endAt = end.atTime(LocalTime.MAX);
        PeriodSpan span = periodSpan(beginAt, endAt);
        long days = Math.max(ChronoUnit.DAYS.between(begin, end), 0);
        LocalDate prevEnd = begin.minusDays(1);
        LocalDate prevBegin = prevEnd.minusDays(days);
        // mom 窗口与 sheet 上月窗口取并集，少打一次库
        LocalDateTime momBegin = span.momBegin().isBefore(prevBegin.atStartOfDay())
            ? span.momBegin() : prevBegin.atStartOfDay();
        LocalDateTime momEnd = span.momEnd().isAfter(prevEnd.atTime(LocalTime.MAX))
            ? span.momEnd() : prevEnd.atTime(LocalTime.MAX);
        return new ReportWindows(
            beginAt,
            endAt,
            momBegin,
            momEnd,
            span.yoyBegin(),
            span.yoyEnd(),
            LocalDate.of(end.getYear(), 1, 1).atStartOfDay(),
            prevBegin.atStartOfDay(),
            prevEnd.atTime(LocalTime.MAX)
        );
    }

    @SafeVarargs
    private final List<Ticket> mergeTickets(List<Ticket>... lists) {
        Map<Long, Ticket> map = new LinkedHashMap<>();
        for (List<Ticket> list : lists) {
            if (list == null) {
                continue;
            }
            for (Ticket t : list) {
                if (t.getId() != null) {
                    map.putIfAbsent(t.getId(), t);
                }
            }
        }
        return new ArrayList<>(map.values());
    }

    private List<Ticket> filterTickets(List<Ticket> tickets, LocalDateTime begin, LocalDateTime end) {
        Date beginDate = toDate(begin);
        Date endDate = toDate(end);
        List<Ticket> out = new ArrayList<>();
        for (Ticket t : tickets) {
            Date ct = t.getCreateTime();
            if (ct == null) {
                continue;
            }
            if (!ct.before(beginDate) && !ct.after(endDate)) {
                out.add(t);
            }
        }
        return out;
    }

    private List<WaterTicketDispatch> filterDispatches(Map<Long, WaterTicketDispatch> all, List<Ticket> tickets) {
        if (tickets.isEmpty() || all.isEmpty()) {
            return List.of();
        }
        List<WaterTicketDispatch> out = new ArrayList<>();
        for (Ticket t : tickets) {
            WaterTicketDispatch d = all.get(t.getId());
            if (d != null) {
                out.add(d);
            }
        }
        return out;
    }

    public void exportReport(String reportId, LocalDate beginDate, LocalDate endDate, HttpServletResponse response) throws IOException {
        Map<String, Object> data = report(reportId, beginDate, endDate);
        @SuppressWarnings("unchecked")
        Map<String, Object> sheet = (Map<String, Object>) data.get("sheet");
        String id = String.valueOf(data.get("reportId"));
        String title = REPORT_TITLES.getOrDefault(id, "供水热线报表");
        String begin = String.valueOf(data.get("beginDate"));
        String end = String.valueOf(data.get("endDate"));
        String filename = ExcelUtil.encodingFilename(title + "_" + begin + "_" + end);
        FileUtils.setAttachmentResponseHeader(response, filename);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet;charset=UTF-8");

        if (WORK_STATS.equals(id)) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> sections = (List<Map<String, Object>>) data.get("sections");
            try (ExcelWriter writer = FastExcel.write(response.getOutputStream()).autoCloseStream(false).build()) {
                for (int i = 0; i < sections.size(); i++) {
                    ExportTable table = exportTable(sections.get(i), true);
                    WriteSheet target = FastExcel.writerSheet(i, String.valueOf(sections.get(i).get("title")))
                        .head(table.head())
                        .registerWriteHandler(reportHeaderStyleHandler())
                        .registerWriteHandler(reportColumnWidthHandler(table.widths()))
                        .build();
                    writer.write(table.body(), target);
                }
            }
            return;
        }
        ExportTable table = exportTable(sheet, false);
        FastExcel.write(response.getOutputStream())
            .autoCloseStream(false)
            .head(table.head())
            .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())
            .registerWriteHandler(reportHeaderStyleHandler())
            .registerWriteHandler(reportColumnWidthHandler(table.widths()))
            .sheet(title)
            .doWrite(table.body());
    }

    private record ExportTable(List<List<String>> head, List<List<Object>> body, List<Integer> widths) {
    }

    private ExportTable exportTable(Map<String, Object> sheet, boolean markPercent) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns = sheet == null ? List.of() : (List<Map<String, Object>>) sheet.getOrDefault("columns", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = sheet == null ? List.of() : (List<Map<String, Object>>) sheet.getOrDefault("rows", List.of());

        List<List<String>> head = new ArrayList<>();
        for (Map<String, Object> col : columns) {
            String label = String.valueOf(col.getOrDefault("label", ""));
            String prop = String.valueOf(col.get("prop"));
            if (markPercent && (prop.endsWith("Rate") || prop.toLowerCase(Locale.ROOT).endsWith("share"))) {
                label += "(%)";
            }
            head.add(List.of(label));
        }
        if (head.isEmpty()) {
            head.add(List.of("（无列）"));
        }
        List<List<Object>> body = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            List<Object> line = new ArrayList<>();
            for (Map<String, Object> col : columns) {
                Object prop = col.get("prop");
                Object raw = prop == null ? "" : row.getOrDefault(String.valueOf(prop), "");
                line.add(excelCellValue(raw));
            }
            if (line.isEmpty()) {
                line.add("");
            }
            body.add(line);
        }
        List<Integer> colWidths = new ArrayList<>();
        for (Map<String, Object> col : columns) {
            String label = String.valueOf(col.getOrDefault("label", ""));
            int fromMeta = col.get("width") instanceof Number n ? n.intValue() : 0;
            // 中文标题按字数加宽，避免表头折行；meta width 按约 1px≈0.12 字符宽粗算
            int fromLabel = Math.max(label.length() * 2 + 2, 8);
            int fromPx = fromMeta > 0 ? Math.max(fromMeta / 7, fromLabel) : fromLabel;
            colWidths.add(Math.min(Math.max(fromPx, fromLabel), 40));
        }
        return new ExportTable(head, body, colWidths);
    }

    /** 表头不折行、垂直居中 */
    private CellWriteHandler reportHeaderStyleHandler() {
        return new CellWriteHandler() {
            @Override
            public void afterCellDispose(CellWriteHandlerContext context) {
                WriteCellData<?> cellData = context.getFirstCellData();
                if (cellData == null) {
                    return;
                }
                WriteCellStyle style = cellData.getOrCreateStyle();
                style.setWrapped(false);
                if (Boolean.TRUE.equals(context.getHead())) {
                    style.setHorizontalAlignment(HorizontalAlignment.CENTER);
                    style.setVerticalAlignment(VerticalAlignment.CENTER);
                }
            }
        };
    }

    /** 按标题预留列宽，减少表头折行 */
    private SheetWriteHandler reportColumnWidthHandler(List<Integer> colWidths) {
        return new SheetWriteHandler() {
            @Override
            public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
                Sheet sheet = writeSheetHolder.getSheet();
                for (int i = 0; i < colWidths.size(); i++) {
                    int width = Math.max(colWidths.get(i), 8);
                    sheet.setColumnWidth(i, width * 256);
                }
            }
        };
    }

    /**
     * Excel 单元格：数字写 Number（右对齐）；「—」表示无法计算，导出留空。
     */
    private Object excelCellValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Number) {
            return value;
        }
        String s = String.valueOf(value).trim();
        // 「—」= 分母为 0 / 无对比意义，导出留空，避免看起来像数据杠
        if (s.isEmpty() || "—".equals(s) || "-".equals(s) || "null".equalsIgnoreCase(s)) {
            return "";
        }
        // "+12" / "-3" / "0"
        if (s.matches("[+-]?\\d+")) {
            return Long.parseLong(s.charAt(0) == '+' ? s.substring(1) : s);
        }
        // "+3.2" / "12.50"
        if (s.matches("[+-]?\\d+\\.\\d+")) {
            return Double.parseDouble(s.charAt(0) == '+' ? s.substring(1) : s);
        }
        // "12.5%" / "+3%" / "0%" → 写入百分数数值（如 12.5），便于右对齐与计算
        if (s.matches("[+-]?\\d+(\\.\\d+)?%")) {
            String n = s.substring(0, s.length() - 1);
            if (n.charAt(0) == '+') {
                n = n.substring(1);
            }
            return n.contains(".") ? Double.parseDouble(n) : Long.parseLong(n);
        }
        return s;
    }

    private List<Map<String, Object>> reportKpis(String id, PeriodBundle cur,
                                                 List<Ticket> tickets, List<WaterTicketDispatch> dispatches,
                                                 List<Ticket> momTickets, List<WaterTicketDispatch> momDispatches,
                                                 List<Ticket> yoyTickets, List<WaterTicketDispatch> yoyDispatches,
                                                 LocalDateTime begin, LocalDateTime end,
                                                 MetricNeed cmpNeed, CallSnapshot curCalls,
                                                 CallSnapshot momCalls, CallSnapshot yoyCalls) {
        PeriodSpan span = periodSpan(begin, end);
        PeriodBundle mom = periodBundle(momTickets, momDispatches, span.momBegin(), span.momEnd(), cmpNeed, momCalls);
        PeriodBundle yoy = periodBundle(yoyTickets, yoyDispatches, span.yoyBegin(), span.yoyEnd(), cmpNeed, yoyCalls);
        long curAvgTalk = "ops".equals(id) ? curCalls.avgTalkSeconds() : 0;
        long momAvgTalk = "ops".equals(id) ? momCalls.avgTalkSeconds() : 0;
        long yoyAvgTalk = "ops".equals(id) ? yoyCalls.avgTalkSeconds() : 0;
        TopicAgg curTopic = "topic".equals(id) ? topicAgg(tickets) : null;
        TopicAgg momTopic = "topic".equals(id) ? topicAgg(momTickets) : null;
        TopicAgg yoyTopic = "topic".equals(id) ? topicAgg(yoyTickets) : null;
        VisitAgg curVisit = "sla".equals(id) ? visitAgg(tickets) : null;
        VisitAgg momVisit = "sla".equals(id) ? visitAgg(momTickets) : null;
        VisitAgg yoyVisit = "sla".equals(id) ? visitAgg(yoyTickets) : null;

        return switch (id) {
            case "traffic" -> List.of(
                metric("inbound", "呼入量", cur.traffic().inbound(), "通", yoy.traffic().inbound(), mom.traffic().inbound()),
                metric("consultCnt", "业务咨询", cur.consult(), "通", yoy.consult(), mom.consult()),
                metric("repairCnt", "业务报修", cur.repair(), "通", yoy.repair(), mom.repair()),
                metric("feedbackCnt", "信息反馈", cur.feedback(), "通", yoy.feedback(), mom.feedback()),
                metric("complainCnt", "业务投诉", cur.complain(), "通", yoy.complain(), mom.complain()),
                metric("validCnt", "有效话务", cur.traffic().valid(), "通", yoy.traffic().valid(), mom.traffic().valid())
            );
            case "ops" -> {
                long curToAgent = countToAgent(tickets, begin, end, cur.aiRecv());
                long momToAgent = countToAgent(momTickets, span.momBegin(), span.momEnd(), mom.aiRecv());
                long yoyToAgent = countToAgent(yoyTickets, span.yoyBegin(), span.yoyEnd(), yoy.aiRecv());
                yield List.of(
                    metric("inbound", "呼入量", cur.traffic().inbound(), "通", yoy.traffic().inbound(), mom.traffic().inbound()),
                    metric("connectRate", "接通率", rate(cur.traffic().valid(), cur.traffic().inbound()), "%",
                        rate(yoy.traffic().valid(), yoy.traffic().inbound()), rate(mom.traffic().valid(), mom.traffic().inbound())),
                    metric("abandonRate", "放弃率", rate(cur.traffic().invalid(), cur.traffic().inbound()), "%",
                        rate(yoy.traffic().invalid(), yoy.traffic().inbound()), rate(mom.traffic().invalid(), mom.traffic().inbound())),
                    metric("avgTalkSec", "平均通话时长", curAvgTalk, "秒", yoyAvgTalk, momAvgTalk),
                    metric("toAgentRate", "转人工率", rate(curToAgent, cur.aiRecv()), "%",
                        rate(yoyToAgent, yoy.aiRecv()), rate(momToAgent, mom.aiRecv())),
                    metric("aiRecv", "AI接待量", cur.aiRecv(), "通", yoy.aiRecv(), mom.aiRecv())
                );
            }
            case "detail" -> List.of(
                metric("assignCnt", "交办事项", cur.assign(), "件", yoy.assign(), mom.assign()),
                metric("repairCnt", "业务报修", cur.repair(), "通", yoy.repair(), mom.repair()),
                metric("complainCnt", "业务投诉", cur.complain(), "通", yoy.complain(), mom.complain())
            );
            case "ticket" -> List.of(
                metric("assignCnt", "交办事项", cur.assign(), "件", yoy.assign(), mom.assign()),
                metric("ontimeEntry", "及时入场", cur.ontime(), "件", yoy.ontime(), mom.ontime()),
                metric("ontimeRate", "及时率", rate(cur.ontime(), cur.assign()), "%", rate(yoy.ontime(), yoy.assign()), rate(mom.ontime(), mom.assign())),
                metric("overtimeCnt", "超时事项", cur.overtime(), "件", yoy.overtime(), mom.overtime()),
                metric("finishCnt", "办结事项", cur.finish(), "件", yoy.finish(), mom.finish()),
                metric("finishRate", "办结率", rate(cur.finish(), cur.assign()), "%", rate(yoy.finish(), yoy.assign()), rate(mom.finish(), mom.assign())),
                metric("satRate", "满意率", cur.sat().rate(), "%", yoy.sat().rate(), mom.sat().rate()),
                repairMetric(tickets, dispatches, yoyTickets, yoyDispatches, momTickets, momDispatches)
            );
            case "sla" -> List.of(
                metric("assignCnt", "交办事项", cur.assign(), "件", yoy.assign(), mom.assign()),
                metric("ontimeRate", "及时率", rate(cur.ontime(), cur.assign()), "%", rate(yoy.ontime(), yoy.assign()), rate(mom.ontime(), mom.assign())),
                metric("overtimeCnt", "超时事项", cur.overtime(), "件", yoy.overtime(), mom.overtime()),
                metric("visitCnt", "回访量", curVisit.total(), "件", yoyVisit.total(), momVisit.total()),
                metric("visitDoneRate", "回访成功率", rate(curVisit.done(), curVisit.total()), "%",
                    rate(yoyVisit.done(), yoyVisit.total()), rate(momVisit.done(), momVisit.total())),
                metric("satRate", "满意率", cur.sat().rate(), "%", yoy.sat().rate(), mom.sat().rate()),
                metric("finishRate", "办结率", rate(cur.finish(), cur.assign()), "%", rate(yoy.finish(), yoy.assign()), rate(mom.finish(), mom.assign())),
                repairMetric(tickets, dispatches, yoyTickets, yoyDispatches, momTickets, momDispatches),
                metric("resendCnt", "二次流转(重发)", cur.resend(), "件", yoy.resend(), mom.resend())
            );
            case "topic" -> List.of(
                metric("waterFeeCnt", "水费咨询", curTopic.waterFee(), "通", yoyTopic.waterFee(), momTopic.waterFee()),
                metric("outageCnt", "停水咨询", curTopic.outage(), "通", yoyTopic.outage(), momTopic.outage()),
                metric("outagePeak", "停水进线峰值(日)", curTopic.outagePeak(), "通", yoyTopic.outagePeak(), momTopic.outagePeak()),
                metric("repairCnt", "业务报修", cur.repair(), "通", yoy.repair(), mom.repair()),
                metric("complainCnt", "业务投诉", cur.complain(), "通", yoy.complain(), mom.complain()),
                metric("topTopicCnt", "高频问题TOP量", curTopic.topCount(), "通", yoyTopic.topCount(), momTopic.topCount())
            );
            case "ai" -> {
                long curToAgent = countToAgent(tickets, begin, end, cur.aiRecv());
                long momToAgent = countToAgent(momTickets, span.momBegin(), span.momEnd(), mom.aiRecv());
                long yoyToAgent = countToAgent(yoyTickets, span.yoyBegin(), span.yoyEnd(), yoy.aiRecv());
                yield List.of(
                    metric("aiRecv", "智能客服接待量", cur.aiRecv(), "通", yoy.aiRecv(), mom.aiRecv()),
                    metric("aiFinish", "智能客服直接办结", cur.simpleFinish(), "通", yoy.simpleFinish(), mom.simpleFinish()),
                    metric("selfServeRate", "自助解决率", rate(cur.simpleFinish(), cur.aiRecv()), "%",
                        rate(yoy.simpleFinish(), yoy.aiRecv()),
                        rate(mom.simpleFinish(), mom.aiRecv())),
                    metric("toAgentRate", "转人工率", rate(curToAgent, cur.aiRecv()), "%",
                        rate(yoyToAgent, yoy.aiRecv()), rate(momToAgent, mom.aiRecv()))
                );
            }
            case "flow" -> {
                FlowAgg curFlow = flowAgg(tickets, dispatches);
                FlowAgg momFlow = flowAgg(momTickets, momDispatches);
                FlowAgg yoyFlow = flowAgg(yoyTickets, yoyDispatches);
                yield List.of(
                    metric("consultTicketCnt", "咨询工单量", curFlow.consult(), "件", yoyFlow.consult(), momFlow.consult()),
                    metric("flowTicketCnt", "流转工单量", curFlow.flow(), "件", yoyFlow.flow(), momFlow.flow()),
                    metric("rejudgeRate", "人工改判率", rate(curFlow.rejudge(), curFlow.flow()), "%",
                        rate(yoyFlow.rejudge(), yoyFlow.flow()), rate(momFlow.rejudge(), momFlow.flow())),
                    metric("pushOkRate", "推送成功率", rate(curFlow.pushOk(), curFlow.flow()), "%",
                        rate(yoyFlow.pushOk(), yoyFlow.flow()), rate(momFlow.pushOk(), momFlow.flow())),
                    metric("callbackRate", "回调及时率", rate(curFlow.callback(), Math.max(curFlow.pushOk(), 1)), "%",
                        rate(yoyFlow.callback(), Math.max(yoyFlow.pushOk(), 1)),
                        rate(momFlow.callback(), Math.max(momFlow.pushOk(), 1)))
                );
            }
            case "agent" -> {
                AgentAgg curAgent = agentAgg(tickets, dispatches, begin, end, curCalls);
                AgentAgg momAgent = agentAgg(momTickets, momDispatches, span.momBegin(), span.momEnd(), momCalls);
                AgentAgg yoyAgent = agentAgg(yoyTickets, yoyDispatches, span.yoyBegin(), span.yoyEnd(), yoyCalls);
                yield List.of(
                    metric("answerCnt", "接听量", curAgent.answer(), "通", yoyAgent.answer(), momAgent.answer()),
                    metric("judgeCnt", "判定处理量", curAgent.judge(), "件", yoyAgent.judge(), momAgent.judge()),
                    metric("visitCnt", "回访量", curAgent.visit(), "件", yoyAgent.visit(), momAgent.visit()),
                    metric("visitDoneRate", "回访成功率", rate(curAgent.visitDone(), curAgent.visit()), "%",
                        rate(yoyAgent.visitDone(), yoyAgent.visit()), rate(momAgent.visitDone(), momAgent.visit())),
                    metric("satRate", "满意率", curAgent.satRate(), "%", yoyAgent.satRate(), momAgent.satRate()),
                    metric("avgHandleSec", "平均处理时长", curAgent.avgHandleSec(), "秒",
                        yoyAgent.avgHandleSec(), momAgent.avgHandleSec())
                );
            }
            case "daily" -> List.of(
                metric("inbound", "呼入", cur.traffic().inbound(), "通", yoy.traffic().inbound(), mom.traffic().inbound()),
                metric("outbound", "呼出", cur.traffic().outbound(), "通", yoy.traffic().outbound(), mom.traffic().outbound()),
                metric("validCnt", "有效", cur.traffic().valid(), "通", yoy.traffic().valid(), mom.traffic().valid()),
                metric("leaveMsg", "留言", cur.leaveMsg(), "条", yoy.leaveMsg(), mom.leaveMsg()),
                metric("resendCnt", "重发", cur.resend(), "件", yoy.resend(), mom.resend()),
                metric("stopCnt", "终止", cur.stop(), "件", yoy.stop(), mom.stop()),
                metric("lateEntry", "未及时进场", cur.late(), "件", yoy.late(), mom.late()),
                metric("badTicket", "不合格工单", cur.bad(), "件", yoy.bad(), mom.bad()),
                metric("urgeCnt", "催办", cur.urge(), "件", yoy.urge(), mom.urge())
            );
            default -> List.of(
                metric("inbound", "呼入", cur.traffic().inbound(), "通", yoy.traffic().inbound(), mom.traffic().inbound()),
                metric("assignCnt", "交办", cur.assign(), "件", yoy.assign(), mom.assign())
            );
        };
    }

    private Map<String, Object> reportSheet(String id, List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket,
                                            LocalDate begin, LocalDate end,
                                            List<Ticket> ytdTickets, List<Ticket> momTickets,
                                            Map<Long, WaterTicketDispatch> allDispatch,
                                            PeriodBundle curBundle, CallSnapshot curCalls) {
        LocalDateTime beginAt = begin.atStartOfDay();
        LocalDateTime endAt = end.atTime(LocalTime.MAX);
        return switch (id) {
            case "traffic" -> trafficSheet(tickets, begin, end, ytdTickets);
            case "ops" -> opsSheet(begin, end, tickets, curCalls);
            case "detail" -> detailSheet(tickets, begin, end, ytdTickets, allDispatch);
            case "ticket" -> ticketSheet(tickets, dispatchByTicket, begin, end, ytdTickets, momTickets, allDispatch);
            case "sla" -> slaSheet(tickets, dispatchByTicket);
            case "topic" -> topicSheet(tickets);
            case "ai" -> aiSheet(tickets, beginAt, endAt, curBundle.aiRecv());
            case "flow" -> flowSheet(tickets, dispatchByTicket);
            case "agent" -> agentSheet(tickets, dispatchByTicket, beginAt, endAt, curCalls);
            default -> dailySheet(tickets, dispatchByTicket, beginAt, endAt, curBundle);
        };
    }

    private Map<String, Object> trafficSheet(List<Ticket> tickets, LocalDate begin, LocalDate end, List<Ticket> ytdTickets) {
        Map<String, Map<String, Long>> matrix = buildTrafficMatrix(tickets);
        Map<String, Map<String, Long>> ytdMatrix = buildTrafficMatrix(ytdTickets);
        long grand = Math.max(tickets.size(), 1);
        String monthLabel = begin.getMonthValue() + "月";
        String ytdLabel = "1-" + end.getMonthValue() + "月";

        LinkedHashSet<String> cats = new LinkedHashSet<>();
        matrix.keySet().forEach(k -> cats.add(k.split("\\|\\|", 2)[0]));
        ytdMatrix.keySet().forEach(k -> cats.add(k.split("\\|\\|", 2)[0]));

        List<String[]> trafficCols = districtCols(districtCatalog.listForTraffic());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String cat : cats) {
            List<String> topics = matrix.keySet().stream()
                .filter(k -> k.startsWith(cat + "||"))
                .map(k -> k.split("\\|\\|", 2)[1])
                .sorted()
                .collect(Collectors.toCollection(ArrayList::new));
            long[] sub = new long[trafficCols.size()];
            long subTotal = 0;
            for (String topic : topics) {
                Map<String, Long> districtMap = matrix.getOrDefault(cat + "||" + topic, Map.of());
                Map<String, Object> row = newDistrictRow(trafficCols);
                row.put("cat", cat);
                row.put("period", monthLabel);
                row.put("topic", topic);
                long total = fillDistrictCols(row, districtMap, trafficCols, sub);
                subTotal += total;
                row.put("total", total);
                row.put("share", formatRate(rate(total, grand)) + "%");
                row.put("rowType", "normal");
                rows.add(row);
            }
            Map<String, Object> subRow = newDistrictRow(trafficCols);
            subRow.put("cat", cat);
            subRow.put("period", monthLabel);
            subRow.put("topic", "小计");
            for (int i = 0; i < trafficCols.size(); i++) {
                subRow.put(trafficCols.get(i)[0], sub[i]);
            }
            subRow.put("total", subTotal);
            subRow.put("share", formatRate(rate(subTotal, grand)) + "%");
            subRow.put("rowType", "subtotal");
            rows.add(subRow);

            // 客户原表：每类后跟「1-N月 累计」行
            long ytdTotal = ytdMatrix.entrySet().stream()
                .filter(e -> e.getKey().startsWith(cat + "||"))
                .mapToLong(e -> sumDistrict(e.getValue()))
                .sum();
            Map<String, Object> ytdRow = newDistrictRow(trafficCols);
            ytdRow.put("cat", cat);
            ytdRow.put("period", ytdLabel);
            ytdRow.put("topic", "累计");
            Map<String, Long> ytdDist = new LinkedHashMap<>();
            ytdMatrix.entrySet().stream()
                .filter(e -> e.getKey().startsWith(cat + "||"))
                .forEach(e -> e.getValue().forEach((k, v) -> ytdDist.merge(k, v, Long::sum)));
            fillDistrictCols(ytdRow, ytdDist, trafficCols, null);
            ytdRow.put("total", ytdTotal);
            ytdRow.put("share", "—");
            ytdRow.put("rowType", "ytd");
            rows.add(ytdRow);
        }
        List<Map<String, Object>> columns = new ArrayList<>();
        columns.add(col("cat", "业务类别", 100));
        columns.add(col("period", "月份", 80));
        columns.add(col("topic", "业务主题", 140));
        for (String[] d : trafficCols) {
            columns.add(col(d[0], d[1], 80));
        }
        columns.add(col("total", "合计", 70));
        columns.add(col("share", "占比", 80));
        return sheet("客服热线话务量统计一览表", columns, rows, "");
    }

    private Map<String, Object> detailSheet(List<Ticket> tickets, LocalDate begin, LocalDate end,
                                            List<Ticket> ytdTickets, Map<Long, WaterTicketDispatch> allDispatch) {
        List<Ticket> stageTickets = listStageTickets(begin.atStartOfDay(), end.atTime(LocalTime.MAX));
        Map<Long, WaterTicketDispatch> dispatchByTicket = indexDispatch(filterDispatches(allDispatch, tickets));
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, String> labels = bizOptionLabels();
        Map<String, String> districtCache = new HashMap<>();
        for (Ticket ticket : stageTickets) {
            Map<String, Object> row = stageDetailRow(ticket, dispatchByTicket.get(ticket.getId()));
            if (StringUtils.hasText(ticket.getBizCategory())) row.put("bizCategory", resolveBizLabel(ticket.getBizCategory(), labels));
            if (StringUtils.hasText(ticket.getBizTopic())) row.put("bizTopic", resolveBizLabel(ticket.getBizTopic(), labels));
            if (StringUtils.hasText(ticket.getDistrict())) {
                row.put("district", districtCache.computeIfAbsent(ticket.getDistrict(), districtCatalog::normalize));
            }
            rows.add(row);
        }
        List<Map<String, Object>> columns = List.of(
            col("ticketNo", "工单号", 130),
            col("title", "标题", 160),
            col("bizCategory", "工单类别", 100),
            col("bizTopic", "工单主题", 120),
            col("district", "区域", 90),
            col("dept", "交办部门", 120),
            col("stage", "当前环节", 90),
            col("dispatchAt", "派单时间", 140),
            col("dispatchPerson", "派单人", 140),
            col("signTime", "签收时间", 140),
            col("signPerson", "签收人", 140),
            col("assignTime", "派工时间", 140),
            col("handler", "责任人", 140),
            col("arrivalAt", "进场时间", 140),
            col("arrivePerson", "进场人", 140),
            col("arrivalOnTime", "进场及时", 90),
            col("processAt", "处理中时间", 140),
            col("processPerson", "处理人", 140),
            col("completeAt", "处理完毕时间", 140),
            col("completePerson", "完毕人", 140),
            col("reportTime", "上报时间", 140),
            col("reporter", "上报人", 140),
            col("closeTime", "办结时间", 140),
            col("closer", "办结人", 140)
        );
        return sheet("客服工单办理事项详单", columns, rows,
            "按工单展示派单、签收、派工、进场、处理中、处理完毕、上报、办结各阶段时间与负责人。人员展示为姓名（手机）。派工后超过1小时进场记为未及时。");
    }

    private List<Ticket> listStageTickets(LocalDateTime begin, LocalDateTime end) {
        Date beginDate = Date.from(begin.atZone(ZONE).toInstant());
        Date endDate = Date.from(end.atZone(ZONE).toInstant());
        return ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
            .select(
                Ticket::getId, Ticket::getTicketNo, Ticket::getTitle, Ticket::getTicketKind,
                Ticket::getBizCategory, Ticket::getBizTopic, Ticket::getDistrict,
                Ticket::getAssignDeptName, Ticket::getHandlePath, Ticket::getCurrentNodeName,
                Ticket::getTicketStatus, Ticket::getCreateTime, Ticket::getCreateBy, Ticket::getClosedAt, Ticket::getResolvedAt,
                Ticket::getDispatchAt, Ticket::getDispatchPerson, Ticket::getDispatchPhone,
                Ticket::getSignTime, Ticket::getSignPerson, Ticket::getSignPhone,
                Ticket::getAssignTime, Ticket::getInternalHandlerName, Ticket::getResponsiblePhone,
                Ticket::getArrivalAt, Ticket::getArrivePerson, Ticket::getArrivePhone, Ticket::getSkipArrival,
                Ticket::getArrivalOnTime, Ticket::getExpectedArrivalAt,
                Ticket::getProcessAt, Ticket::getProcessPerson, Ticket::getProcessPhone,
                Ticket::getCompleteAt, Ticket::getCompletePerson, Ticket::getCompletePhone,
                Ticket::getReportTime, Ticket::getReporterName, Ticket::getReportPhone,
                Ticket::getCloserName, Ticket::getCloserPhone
            )
            .ge(Ticket::getCreateTime, beginDate)
            .le(Ticket::getCreateTime, endDate)
            .orderByDesc(Ticket::getCreateTime));
    }

    private Map<String, Object> stageDetailRow(Ticket ticket, WaterTicketDispatch dispatch) {
        Map<String, Object> row = new LinkedHashMap<>();
        boolean internal = TicketHandlePaths.isInternal(ticket.getHandlePath());
        if (internal) {
            stageSupport.fillMissingStagePeople(ticket);
        }
        row.put("ticketNo", defaultText(ticket.getTicketNo(), "-"));
        row.put("title", defaultText(ticket.getTitle(), "-"));
        row.put("bizCategory", defaultText(ticket.getBizCategory(), "-"));
        row.put("bizTopic", defaultText(ticket.getBizTopic(), "-"));
        row.put("district", defaultText(ticket.getDistrict(), "-"));
        row.put("dept", defaultText(ticket.getAssignDeptName(), "-"));
        String stage = internal
            ? TicketHandlePaths.normalizeInternalNode(ticket.getCurrentNodeName())
            : (dispatch == null ? "-" : defaultText(dispatch.getDispatchStatus(), "-"));
        row.put("stage", defaultText(stage, "-"));
        row.put("dispatchAt", formatDateTime(ticket.getDispatchAt() != null ? ticket.getDispatchAt() : ticket.getCreateTime()));
        row.put("dispatchPerson", InternalTicketStageSupport.namePhone(ticket.getDispatchPerson(), ticket.getDispatchPhone()));
        row.put("signTime", formatDateTime(ticket.getSignTime()));
        row.put("signPerson", InternalTicketStageSupport.namePhone(ticket.getSignPerson(), ticket.getSignPhone()));
        row.put("assignTime", formatDateTime(ticket.getAssignTime()));
        row.put("handler", InternalTicketStageSupport.namePhone(ticket.getInternalHandlerName(), ticket.getResponsiblePhone()));
        row.put("arrivalAt", Boolean.TRUE.equals(ticket.getSkipArrival()) ? "无需进场" : formatDateTime(ticket.getArrivalAt()));
        row.put("arrivePerson", InternalTicketStageSupport.namePhone(ticket.getArrivePerson(), ticket.getArrivePhone()));
        row.put("arrivalOnTime", resolveArrivalOnTime(ticket, dispatch));
        row.put("processAt", formatDateTime(ticket.getProcessAt()));
        row.put("processPerson", InternalTicketStageSupport.namePhone(ticket.getProcessPerson(), ticket.getProcessPhone()));
        row.put("completeAt", formatDateTime(ticket.getCompleteAt()));
        row.put("completePerson", InternalTicketStageSupport.namePhone(ticket.getCompletePerson(), ticket.getCompletePhone()));
        row.put("reportTime", formatDateTime(ticket.getReportTime()));
        row.put("reporter", InternalTicketStageSupport.namePhone(ticket.getReporterName(), ticket.getReportPhone()));
        Date closeAt = ticket.getClosedAt() != null ? ticket.getClosedAt() : ticket.getResolvedAt();
        row.put("closeTime", formatDateTime(closeAt));
        row.put("closer", InternalTicketStageSupport.namePhone(ticket.getCloserName(), ticket.getCloserPhone()));
        if (!internal && dispatch != null) {
            row.put("signPerson", defaultText(dispatch.getSignPerson(), "-"));
        }
        return row;
    }

    private String resolveArrivalOnTime(Ticket ticket, WaterTicketDispatch dispatch) {
        if (Boolean.TRUE.equals(ticket.getSkipArrival())) {
            return "无需进场";
        }
        if (StringUtils.hasText(ticket.getArrivalOnTime())) {
            return ticket.getArrivalOnTime().trim();
        }
        if (dispatch != null && StringUtils.hasText(dispatch.getArrivalOnTime())) {
            return dispatch.getArrivalOnTime().trim();
        }
        Date expected = ticket.getExpectedArrivalAt();
        if (expected == null && ticket.getAssignTime() != null) {
            expected = Date.from(ticket.getAssignTime().toInstant().plusSeconds(3600));
        }
        if (ticket.getArrivalAt() == null) {
            return expected != null && new Date().after(expected) ? "未及时" : "-";
        }
        if (expected == null) {
            return "-";
        }
        return ticket.getArrivalAt().after(expected) ? "未及时" : "及时";
    }

    private String formatDateTime(Date value) {
        if (value == null) {
            return "-";
        }
        return toLocalDateTime(value).toString().replace('T', ' ');
    }

    private Map<String, Object> ticketSheet(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket,
                                            LocalDate begin, LocalDate end,
                                            List<Ticket> ytdTickets, List<Ticket> momTickets,
                                            Map<Long, WaterTicketDispatch> allDispatch) {
        long days = Math.max(ChronoUnit.DAYS.between(begin, end), 0);
        LocalDate prevEnd = begin.minusDays(1);
        LocalDate prevBegin = prevEnd.minusDays(days);
        List<Ticket> prevTickets = filterTickets(momTickets, prevBegin.atStartOfDay(), prevEnd.atTime(LocalTime.MAX));
        Map<Long, WaterTicketDispatch> prevDispatch = indexDispatch(filterDispatches(allDispatch, prevTickets));
        Map<String, long[]> cur = aggregateDeptMetrics(tickets, dispatchByTicket);
        Map<String, long[]> prev = aggregateDeptMetrics(prevTickets, prevDispatch);
        Map<String, long[]> ytd = aggregateDeptMetrics(ytdTickets, indexDispatch(filterDispatches(allDispatch, ytdTickets)));

        String curLabel = begin.getMonthValue() + "月";
        String prevLabel = prevBegin.getMonthValue() + "月";
        String ytdLabel = "1-" + end.getMonthValue() + "月总计";

        LinkedHashSet<String> depts = new LinkedHashSet<>();
        depts.addAll(cur.keySet());
        depts.addAll(prev.keySet());
        depts.addAll(ytd.keySet());

        List<Map<String, Object>> rows = new ArrayList<>();
        for (String dept : depts) {
            long[] c = cur.getOrDefault(dept, new long[11]);
            long[] p = prev.getOrDefault(dept, new long[11]);
            long[] y = ytd.getOrDefault(dept, new long[11]);
            rows.add(ticketMetricRow(dept, curLabel, c, "month"));
            rows.add(ticketMetricRow(dept, prevLabel, p, "prev"));
            rows.add(ticketDiffRow(dept, "对比值", c, p));
            rows.add(ticketMomRow(dept, "环比值", c, p));
            long left = Math.max(p[0] - p[3], 0);
            Map<String, Object> leftRow = ticketMetricRow(dept, prevLabel + "遗留", new long[]{left, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, "left");
            rows.add(leftRow);
            Map<String, Object> leftAcc = ticketMetricRow(dept, "遗留累计", new long[]{left, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, "left");
            rows.add(leftAcc);
            rows.add(ticketMetricRow(dept, ytdLabel, y, "ytd"));
        }
        return sheet("客服热线交办事项一览表",
            List.of(
                col("dept", "部门名称", 140), col("period", "类别/月份", 110),
                col("assign", "交办事项", 80), col("ontime", "及时入场事项", 100),
                col("ontimeRate", "及时率", 80), col("overtime", "超时事项", 80),
                col("overtimeRate", "超时率", 80), col("finish", "办结事项", 80),
                col("finishRate", "办结率", 80), col("noSat", "未做满意度事项", 110),
                col("unsat", "不满意事项", 100), col("satRate", "满意率", 80), col("repairRate", "抢修率", 80),
                col("bad", "不合格工单", 90), col("passRate", "工单合格率", 90),
                col("misjudge", "误判事项", 80), col("accuracyRate", "准确率", 80)
            ),
            rows,
            "");
    }

    private Map<String, Object> dailySheet(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket,
                                           LocalDateTime beginAt, LocalDateTime endAt, PeriodBundle curBundle) {
        CallTraffic traffic = curBundle.traffic();
        long leaveMsg = curBundle.leaveMsg();
        long pending = tickets.stream().filter(t -> t.getTicketStatus() == TicketStatus.OPEN).count();
        Map<String, Long> cats = countByCategory(tickets);
        long consult = curBundle.consult();
        long queryLogs = countQueryLogs(beginAt, endAt);

        List<Map<String, Object>> rows = new ArrayList<>();
        // 1. 话务量（通话/留言/查询流水均来自库表）
        rows.add(statRow("1.话务量", "呼入",
            "有效 " + traffic.valid() + " / 无效 " + traffic.invalid() + " / 待定 " + pending,
            traffic.inbound(), "通"));
        rows.add(statRow("1.话务量", "呼出", "有效接通 " + traffic.outboundAnswered(), traffic.outbound(), "通"));
        rows.add(statRow("1.话务量", "留言", "来自语音信箱 " + leaveMsg, leaveMsg, "条"));
        rows.add(statRow("1.话务量", "业务咨询", "含未建单查询 " + queryLogs, consult, "通"));
        rows.add(statRow("1.话务量", "业务报修", "工单建单统计", cats.getOrDefault("业务报修", 0L), "通"));
        rows.add(statRow("1.话务量", "信息反馈", "工单建单统计", cats.getOrDefault("信息反馈", 0L), "通"));
        rows.add(statRow("1.话务量", "业务投诉", "工单建单统计", cats.getOrDefault("业务投诉", 0L), "通"));

        Map<String, String> labels = bizOptionLabels();
        // 2. 投诉事项
        tickets.stream().filter(t -> "业务投诉".equals(resolveBizLabel(t.getBizCategory(), labels))).limit(30).forEach(t ->
            rows.add(statRow("2.投诉事项", resolveBizLabel(defaultText(t.getBizTopic(), "投诉"), labels),
                defaultText(t.getCallReason(), "—"), defaultText(t.getTicketNo(), "-"), "件")));

        // 3. 各部门受理事项（按报修主题粗分）
        Map<String, Map<String, Long>> deptTopic = new LinkedHashMap<>();
        for (Ticket t : tickets) {
            if (!isFormal(t)) continue;
            String dept = defaultText(t.getAssignDeptName(), "未指定部门");
            String topic = resolveBizLabel(defaultText(t.getBizTopic(), "其他"), labels);
            deptTopic.computeIfAbsent(dept, k -> new LinkedHashMap<>()).merge(topic, 1L, Long::sum);
        }
        deptTopic.forEach((dept, topics) -> {
            long sum = topics.values().stream().mapToLong(Long::longValue).sum();
            String detail = topics.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .map(e -> e.getKey() + " " + e.getValue())
                .collect(Collectors.joining("；"));
            rows.add(statRow("3.各部门受理事项", dept, detail, sum, "件"));
        });

        // 4. 公开电话及媒体
        tickets.stream().filter(this::isGovOrMedia).limit(30).forEach(t -> {
            WaterTicketDispatch d = dispatchByTicket.get(t.getId());
            rows.add(statRow("4.公开电话及媒体",
                callSourceLabel(t.getCallSource()) + " · " + resolveBizLabel(defaultText(t.getBizTopic(), "事项"), labels),
                "进度 " + (d == null ? ticketStatusLabel(t.getTicketStatus()) : d.getDispatchStatus())
                    + " / 部门 " + defaultText(t.getAssignDeptName(), "-"),
                defaultText(t.getTicketNo(), "-"), "件"));
        });

        // 5. 工单办理情况（对齐客户9类）
        SatAgg sat = calcSat(new ArrayList<>(dispatchByTicket.values()));
        long resend = dispatchByTicket.values().stream().filter(d -> "是".equals(d.getResent())).count();
        long stop = dispatchByTicket.values().stream()
            .filter(d -> "是".equals(d.getIsTerminated()) || "终止".equals(d.getDispatchStatus())).count();
        long late = countLateArrivals(tickets, dispatchByTicket);
        long bad = dispatchByTicket.values().stream().filter(d -> "不合格".equals(d.getQualified())).count();
        long selfChangedBad = dispatchByTicket.values().stream().filter(this::isSelfChangedUnqualified).count();
        long mis = dispatchByTicket.values().stream().filter(d -> "有误判".equals(d.getMisjudged())).count();
        long overtime = dispatchByTicket.values().stream().filter(d -> "超时".equals(d.getOvertime())).count();
        rows.add(statRow("5.工单办理情况", "重发工单", "二级办理表", resend, "件"));
        rows.add(statRow("5.工单办理情况", "终止工单", "二级办理表", stop, "件"));
        rows.add(statRow("5.工单办理情况", "未及时进场工单", "办理表", late, "件"));
        rows.add(statRow("5.工单办理情况", "不合格工单", "二级办理表", bad, "件"));
        rows.add(statRow("5.工单办理情况", "不满意工单", "二级办理表", sat.unsat, "件"));
        rows.add(statRow("5.工单办理情况", "未做满意度工单", "二级办理表", sat.noSat, "件"));
        rows.add(statRow("5.工单办理情况", "误判工单", "二级办理表", mis, "件"));
        rows.add(statRow("5.工单办理情况", "超时工单", "二级办理表", overtime, "件"));
        rows.add(statRow("5.工单办理情况", "自行更改不合格工单", "二级办理表", selfChangedBad, "件"));

        long aiRecv = curBundle.aiRecv();
        long assign = curBundle.assign();
        long simpleFinish = curBundle.simpleFinish();
        String summary = buildReportAiSummary(
            beginAt.toLocalDate(), endAt.toLocalDate(), tickets, assign, aiRecv, leaveMsg, traffic);
        rows.add(statRow("6.AI智能体总结", "区间概况", summary, aiRecv, "通"));
        rows.add(statRow("6.AI智能体总结", "智能客服接待", "实时会话统计", aiRecv, "通"));
        rows.add(statRow("6.AI智能体总结", "直接办结", "简易/反馈单", simpleFinish, "通"));
        rows.add(statRow("6.AI智能体总结", "正式交办", "转人工正式单", assign, "件"));

        return sheet("客服热线日报表",
            List.of(
                col("block", "栏目", 140), col("item", "项目", 160),
                col("detail", "事由/进度", 280), col("value", "数值/工单号", 140),
                col("unit", "单位", 60)
            ),
            rows,
            summary);
    }

    private Map<String, Object> aiSheet(List<Ticket> tickets, LocalDateTime begin, LocalDateTime end, long aiRecvTotal) {
        // 接待量以 AI 实时会话表为准；办结看简易单；转人工优先会话 TRANSFER 标记
        Map<String, long[]> byCat = new LinkedHashMap<>();
        long finish = 0;
        long toAgentTicket = 0;
        for (Ticket ticket : tickets) {
            if (!isAiRelated(ticket)) continue;
            String cat = defaultText(ticket.getBizCategory(), "其他");
            long[] arr = byCat.computeIfAbsent(cat, k -> new long[3]);
            arr[0]++;
            if (isConsultTicket(ticket)) {
                arr[1]++;
                finish++;
            } else if (isFormal(ticket)) {
                arr[2]++;
                toAgentTicket++;
            }
        }
        long transfer = countAiTransferSessions(begin, end);
        long toAgent = transfer > 0 ? transfer : toAgentTicket;
        long recv = Math.max(aiRecvTotal, byCat.values().stream().mapToLong(a -> a[0]).sum());
        List<Map<String, Object>> rows = new ArrayList<>();
        byCat.forEach((cat, arr) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("category", cat);
            row.put("recv", arr[0]);
            row.put("finish", arr[1]);
            row.put("selfServeRate", formatRate(rate(arr[1], Math.max(arr[0], 1))) + "%");
            row.put("toAgent", arr[2]);
            row.put("toAgentRate", formatRate(rate(arr[2], Math.max(arr[0], 1))) + "%");
            rows.add(row);
        });
        rows.sort(Comparator.comparing((Map<String, Object> r) -> -((Number) r.get("recv")).longValue()));
        Map<String, Object> total = new LinkedHashMap<>();
        total.put("category", "合计");
        total.put("recv", recv);
        total.put("finish", finish);
        total.put("selfServeRate", formatRate(rate(finish, Math.max(recv, 1))) + "%");
        total.put("toAgent", toAgent);
        total.put("toAgentRate", formatRate(rate(toAgent, Math.max(recv, 1))) + "%");
        total.put("rowType", "subtotal");
        rows.add(total);
        String note = "转人工率优先取 AI 会话 TRANSFER 标记；无会话数据时回退为 AI 相关正式工单/接待量。"
            + " 知识命中率、模型兜底率、平均交互轮次待会话日志字段补齐。";
        return sheet("AI效能分析报表",
            List.of(
                col("category", "业务类别", 120), col("recv", "接待量", 90),
                col("finish", "直接办结", 90), col("selfServeRate", "自助解决率", 100),
                col("toAgent", "转人工", 90), col("toAgentRate", "转人工率", 90)
            ),
            rows,
            note);
    }

    private static final List<String> FLOW_CATEGORY_ORDER = List.of("业务咨询", "信息反馈", "业务报修", "业务投诉");

    private Map<String, Object> flowSheet(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        Map<String, String> labels = bizOptionLabels();
        Map<String, long[]> grouped = new LinkedHashMap<>();
        Map<String, String[]> groupDims = new LinkedHashMap<>();
        long[] total = new long[6]; // consult, flow, rejudge, pushOk, callback, pushHoursSum
        for (Ticket ticket : tickets) {
            boolean consult = isConsultTicket(ticket);
            boolean flow = isFormal(ticket);
            if (!consult && !flow) {
                continue;
            }
            String category = resolveBizLabel(ticket.getBizCategory(), labels);
            String dept = flow
                ? defaultText(ticket.getAssignDeptName(), "未指定部门")
                : "咨询台账";
            String groupKey = category + "||" + dept;
            long[] arr = grouped.computeIfAbsent(groupKey, k -> new long[6]);
            groupDims.putIfAbsent(groupKey, new String[] {category, dept});
            if (consult) {
                arr[0]++;
                total[0]++;
            }
            if (flow) {
                arr[1]++;
                total[1]++;
                if (isRejudged(ticket)) {
                    arr[2]++;
                    total[2]++;
                }
                WaterTicketDispatch d = dispatchByTicket.get(ticket.getId());
                if (isPushOk(ticket, d)) {
                    arr[3]++;
                    total[3]++;
                    if (d != null && d.getLastCallbackAt() != null) {
                        arr[4]++;
                        total[4]++;
                    }
                    if (d != null && d.getPushedAt() != null && ticket.getCreateTime() != null) {
                        long hours = Math.max(ChronoUnit.HOURS.between(
                            toLocalDateTime(ticket.getCreateTime()), toLocalDateTime(d.getPushedAt())), 0);
                        arr[5] += hours;
                        total[5] += hours;
                    }
                }
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<String, long[]> e : grouped.entrySet()) {
            String[] dims = groupDims.get(e.getKey());
            rows.add(flowRow(dims[0], dims[1], e.getValue(), "normal"));
        }
        rows.sort(Comparator
            .comparingInt((Map<String, Object> r) -> flowCategoryOrder(String.valueOf(r.get("bizCategory"))))
            .thenComparing((Map<String, Object> r) -> -(((Number) r.get("flow")).longValue() + ((Number) r.get("consult")).longValue()))
            .thenComparing(r -> String.valueOf(r.get("dept"))));
        rows.add(flowRow("合计", "—", total, "subtotal"));
        return sheet("工单分类与流转报表",
            List.of(
                col("bizCategory", "工单类型", 110),
                col("dept", "处置单位/台账", 140),
                col("consult", "咨询工单", 90),
                col("flow", "流转工单", 90),
                col("rejudgeRate", "人工改判率", 100),
                col("pushOkRate", "推送成功率", 100),
                col("avgPushHours", "平均推送时效(时)", 130),
                col("callbackRate", "回调及时率", 100)
            ),
            rows,
            "按工单类型和处置单位汇总。咨询=简易/反馈单；流转=正式交办；改判≈审核退回/RETURNED；推送成功=已有二级单号或推送时间；回调=有 lastCallbackAt");
    }

    private Map<String, Object> flowRow(String category, String dept, long[] v, String rowType) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("bizCategory", category);
        row.put("dept", dept);
        row.put("consult", v[0]);
        row.put("flow", v[1]);
        row.put("rejudgeRate", formatRate(rate(v[2], v[1])) + "%");
        row.put("pushOkRate", formatRate(rate(v[3], v[1])) + "%");
        row.put("avgPushHours", v[3] == 0 ? 0 : Math.round(v[5] * 1.0 / v[3]));
        row.put("callbackRate", formatRate(rate(v[4], Math.max(v[3], 1))) + "%");
        row.put("rowType", rowType);
        return row;
    }

    private int flowCategoryOrder(String category) {
        int idx = FLOW_CATEGORY_ORDER.indexOf(category);
        if (idx >= 0) {
            return idx;
        }
        return "未分类".equals(category) ? FLOW_CATEGORY_ORDER.size() + 1 : FLOW_CATEGORY_ORDER.size();
    }

    private Map<String, Object> agentSheet(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket,
                                           LocalDateTime begin, LocalDateTime end, CallSnapshot curCalls) {
        Map<String, long[]> byAgent = new LinkedHashMap<>();
        // 接听量 / 通话时长：按坐席分机
        List<Map<String, Object>> callRows = callRecordMapper.selectMaps(new LambdaQueryWrapper<CallRecord>()
            .eq(CallRecord::getDirection, "INBOUND")
            .ge(CallRecord::getStartedAt, begin)
            .le(CallRecord::getStartedAt, end)
            .and(w -> w.isNotNull(CallRecord::getAnsweredAt).or().eq(CallRecord::getCallStatus, "ANSWERED"))
            .select(CallRecord::getAgentId, CallRecord::getAgentExtension, CallRecord::getDurationSeconds));
        for (Map<String, Object> row : callRows) {
            String agent = agentLabel(mapGet(row, "agent_extension", "agentExtension"),
                mapGet(row, "agent_id", "agentId"));
            long[] arr = byAgent.computeIfAbsent(agent, k -> new long[6]);
            arr[0]++; // answer
            Long duration = asLong(mapGet(row, "duration_seconds", "durationSeconds"));
            if (duration != null && duration > 0) {
                arr[5] += duration;
            }
        }
        // 判定 / 回访：按建单人
        for (Ticket ticket : tickets) {
            String agent = agentLabel(null, ticket.getCreateBy());
            long[] arr = byAgent.computeIfAbsent(agent, k -> new long[6]);
            if (isFormal(ticket)) {
                arr[1]++; // judge
            }
            String vs = blankTo(ticket.getVisitStatus(), "").toUpperCase(Locale.ROOT);
            if (!vs.isEmpty() && !"NONE".equals(vs)) {
                arr[2]++;
                if ("DONE".equals(vs)) {
                    arr[3]++;
                }
            }
            WaterTicketDispatch d = dispatchByTicket.get(ticket.getId());
            if (d != null && isSatisfied(d)) {
                arr[4]++;
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<String, long[]> e : byAgent.entrySet()) {
            long[] v = e.getValue();
            if (v[0] == 0 && v[1] == 0 && v[2] == 0) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("agent", e.getKey());
            row.put("answer", v[0]);
            row.put("judge", v[1]);
            row.put("visit", v[2]);
            row.put("visitDoneRate", formatRate(rate(v[3], v[2])) + "%");
            row.put("satRate", formatRate(rate(v[4], Math.max(v[1], 1))) + "%");
            row.put("avgHandleSec", v[0] == 0 ? 0 : Math.round(v[5] * 1.0 / v[0]));
            row.put("rowType", "normal");
            rows.add(row);
        }
        rows.sort(Comparator.comparing((Map<String, Object> r) -> -((Number) r.get("answer")).longValue()));
        long answers = curCalls == null ? 0 : curCalls.traffic().valid();
        String note = "接听量按通话坐席分机；判定处理量按正式工单建单人；班组维度待组织架构字段补齐。区间有效接通约 "
            + answers + " 通。";
        return sheet("坐席绩效报表",
            List.of(
                col("agent", "坐席", 120),
                col("answer", "接听量", 80),
                col("judge", "判定处理量", 100),
                col("visit", "回访量", 80),
                col("visitDoneRate", "回访成功率", 100),
                col("satRate", "满意率", 80),
                col("avgHandleSec", "平均处理(秒)", 110)
            ),
            rows,
            note);
    }

    private Map<String, Map<String, Long>> buildTrafficMatrix(List<Ticket> tickets) {
        Map<String, String> labels = bizOptionLabels();
        Map<String, Map<String, Long>> matrix = new LinkedHashMap<>();
        for (Ticket ticket : tickets) {
            // 工单落库多为选项 value（pipelineFault），报表展示用中文 label
            String cat = resolveBizLabel(ticket.getBizCategory(), labels);
            String topic = resolveBizLabel(ticket.getBizTopic(), labels);
            String key = cat + "||" + topic;
            Map<String, Long> districtMap = matrix.computeIfAbsent(key, k -> new LinkedHashMap<>());
            String prop = districtCatalog.toProp(ticket.getDistrict());
            districtMap.merge(prop, 1L, Long::sum);
        }
        return matrix;
    }

    private Map<String, Map<String, Long>> buildDetailMatrix(List<Ticket> tickets,
                                                            Map<Long, WaterTicketDispatch> dispatchByTicket) {
        Map<String, String> labels = bizOptionLabels();
        Map<String, Map<String, Long>> grouped = new LinkedHashMap<>();
        for (Ticket ticket : tickets) {
            if (!isFormal(ticket)) continue;
            WaterTicketDispatch dispatch = dispatchByTicket.get(ticket.getId());
            String reason = responsibilityLabel(dispatch);
            String key = defaultText(ticket.getAssignDeptName(), "未指定部门") + "||"
                + resolveBizLabel(ticket.getBizTopic(), labels) + "||" + reason;
            Map<String, Long> districtMap = grouped.computeIfAbsent(key, k -> new LinkedHashMap<>());
            String prop = districtCatalog.toPropForDetail(ticket.getDistrict());
            districtMap.merge(prop, 1L, Long::sum);
        }
        return grouped;
    }

    private String responsibilityLabel(WaterTicketDispatch dispatch) {
        if (dispatch == null || !StringUtils.hasText(dispatch.getResponsibility())) {
            return "我方原因";
        }
        String raw = dispatch.getResponsibility().trim();
        if (raw.contains("用户") || raw.contains("客户") || "用户方".equals(raw)) {
            return "用户原因";
        }
        if (raw.contains("双方") || raw.contains("共同")) {
            return "双方原因";
        }
        if (raw.endsWith("原因")) {
            return raw;
        }
        return raw + "原因";
    }

    /** 不合格且备注/处置结果标明「自行更改」 */
    private boolean isSelfChangedUnqualified(WaterTicketDispatch dispatch) {
        if (dispatch == null || !"不合格".equals(dispatch.getQualified())) {
            return false;
        }
        String blob = String.join(" ",
            defaultText(dispatch.getRemark(), ""),
            defaultText(dispatch.getHandleResult(), ""),
            defaultText(dispatch.getHandleMeasure(), ""),
            defaultText(dispatch.getEventCause(), ""),
            defaultText(dispatch.getRawJson(), ""));
        return blob.contains("自行更改") || blob.contains("自行修改");
    }

    /** 0交办 1及时 2超时 3办结 4满意 5不合格 6误判 7未评价 8不满意 9报修 10抢修完成 */
    private Map<String, long[]> aggregateDeptMetrics(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        Map<String, String> labels = bizOptionLabels();
        Map<String, long[]> grouped = new LinkedHashMap<>();
        for (Ticket ticket : tickets) {
            if (!isFormal(ticket)) continue;
            String dept = defaultText(ticket.getAssignDeptName(), "未指定部门");
            WaterTicketDispatch d = dispatchByTicket.get(ticket.getId());
            long[] arr = grouped.computeIfAbsent(dept, k -> new long[11]);
            arr[0]++;
            WaterTicketStats.Fact fact = WaterTicketStats.fact(ticket, d, resolveBizLabel(ticket.getBizCategory(), labels), "-", "-");
            if (fact.repair()) arr[9]++;
            if (fact.repaired()) arr[10]++;
            if (d != null) {
                if ("及时".equals(d.getArrivalOnTime())) arr[1]++;
                if ("超时".equals(d.getOvertime())) arr[2]++;
                if ("办结".equals(d.getDispatchStatus())) arr[3]++;
                if ("满意".equals(d.getSatisfaction())) arr[4]++;
                if ("不合格".equals(d.getQualified())) arr[5]++;
                if ("有误判".equals(d.getMisjudged())) arr[6]++;
                if ((!StringUtils.hasText(d.getSatisfaction()) || "未评价".equals(d.getSatisfaction())) && "办结".equals(d.getDispatchStatus())) arr[7]++;
                if ("不满意".equals(d.getSatisfaction())) arr[8]++;
            }
        }
        return grouped;
    }

    private Map<String, Object> ticketMetricRow(String dept, String period, long[] arr, String rowType) {
        long assign = arr[0];
        long finish = arr[3];
        long evaluated = arr[4] + arr[8];
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("dept", dept);
        row.put("period", period);
        row.put("assign", assign);
        row.put("ontime", arr[1]);
        row.put("ontimeRate", assign == 0 ? "—" : formatRate(rate(arr[1], assign)) + "%");
        row.put("overtime", arr[2]);
        row.put("overtimeRate", finish == 0 ? "—" : formatRate(rate(arr[2], finish)) + "%");
        row.put("finish", finish);
        row.put("finishRate", assign == 0 ? "—" : formatRate(rate(finish, assign)) + "%");
        row.put("noSat", arr[7]);
        row.put("unsat", arr[8]);
        row.put("satRate", evaluated == 0 ? "—" : formatRate(rate(arr[4], evaluated)) + "%");
        row.put("repairRate", WaterTicketStats.pct(arr[10], arr[9]));
        row.put("bad", arr[5]);
        row.put("passRate", assign == 0 ? "—" : formatRate(rate(assign - arr[5], assign)) + "%");
        row.put("misjudge", arr[6]);
        row.put("accuracyRate", finish == 0 ? "—" : formatRate(rate(finish - arr[6], finish)) + "%");
        row.put("rowType", rowType);
        return row;
    }

    private Map<String, Object> ticketDiffRow(String dept, String period, long[] cur, long[] prev) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("dept", dept);
        row.put("period", period);
        row.put("assign", signed(cur[0] - prev[0]));
        row.put("ontime", signed(cur[1] - prev[1]));
        row.put("ontimeRate", signedRate(rate(cur[1], Math.max(cur[0], 1)) - rate(prev[1], Math.max(prev[0], 1))));
        row.put("overtime", signed(cur[2] - prev[2]));
        row.put("overtimeRate", signedRate(rate(cur[2], Math.max(cur[3], 1)) - rate(prev[2], Math.max(prev[3], 1))));
        row.put("finish", signed(cur[3] - prev[3]));
        row.put("finishRate", signedRate(rate(cur[3], Math.max(cur[0], 1)) - rate(prev[3], Math.max(prev[0], 1))));
        row.put("noSat", signed(cur[7] - prev[7]));
        row.put("unsat", signed(cur[8] - prev[8]));
        row.put("satRate", "—");
        row.put("repairRate", "—");
        row.put("bad", signed(cur[5] - prev[5]));
        row.put("passRate", "—");
        row.put("misjudge", signed(cur[6] - prev[6]));
        row.put("accuracyRate", "—");
        row.put("rowType", "diff");
        return row;
    }

    private Map<String, Object> ticketMomRow(String dept, String period, long[] cur, long[] prev) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("dept", dept);
        row.put("period", period);
        row.put("assign", mom(cur[0], prev[0]));
        row.put("ontime", mom(cur[1], prev[1]));
        row.put("ontimeRate", "—");
        row.put("overtime", mom(cur[2], prev[2]));
        row.put("overtimeRate", "—");
        row.put("finish", mom(cur[3], prev[3]));
        row.put("finishRate", "—");
        row.put("noSat", mom(cur[7], prev[7]));
        row.put("unsat", mom(cur[8], prev[8]));
        row.put("satRate", "—");
        row.put("repairRate", "—");
        row.put("bad", mom(cur[5], prev[5]));
        row.put("passRate", "—");
        row.put("misjudge", mom(cur[6], prev[6]));
        row.put("accuracyRate", "—");
        row.put("rowType", "mom");
        return row;
    }

    private String signed(long v) {
        return (v > 0 ? "+" : "") + v;
    }

    private String signedRate(double v) {
        double r = round2(v);
        return (r > 0 ? "+" : "") + r;
    }

    private String mom(long cur, long prev) {
        if (prev == 0) return cur == 0 ? "0%" : "—";
        return formatRate(rate(cur - prev, prev)) + "%";
    }

    private List<String[]> districtCols(List<WaterDistrictCatalog.DistrictDef> defs) {
        return defs.stream().map(d -> new String[]{d.prop(), d.label()}).toList();
    }

    private Map<String, Object> newDistrictRow(List<String[]> cols) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (String[] d : cols) {
            row.put(d[0], 0L);
        }
        return row;
    }

    private long fillDistrictCols(Map<String, Object> row, Map<String, Long> districtMap,
                                  List<String[]> cols, long[] subAcc) {
        long total = 0;
        for (int i = 0; i < cols.size(); i++) {
            String prop = cols.get(i)[0];
            long v = districtMap.getOrDefault(prop, 0L);
            row.put(prop, v);
            if (subAcc != null) {
                subAcc[i] += v;
            }
            total += v;
        }
        return total;
    }

    private long sumDistrict(Map<String, Long> map) {
        return map.values().stream().mapToLong(Long::longValue).sum();
    }

    private Map<String, Object> statRow(String block, String item, Object detail, Object value, String unit) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("block", block);
        row.put("item", item);
        row.put("detail", detail);
        row.put("value", value);
        row.put("unit", unit);
        return row;
    }

    /**
     * 趋势图：优先复用 report() 已加载的工单/通话快照，避免再按窗口扫通话表。
     */
    private List<Map<String, Object>> reportTrend(String id, LocalDate begin, LocalDate end,
                                                  List<Ticket> curTickets, List<Ticket> yoyTickets, List<Ticket> momTickets,
                                                  CallSnapshot curCalls, CallSnapshot yoyCalls, CallSnapshot momCalls) {
        long spanDays = Math.max(ChronoUnit.DAYS.between(begin, end), 0);
        LocalDate last = begin.plusDays(Math.min(spanDays, 30));

        LocalDateTime curB = begin.atStartOfDay();
        LocalDateTime curE = last.atTime(LocalTime.MAX);
        LocalDateTime yoyB = begin.minusYears(1).atStartOfDay();
        LocalDateTime yoyE = last.minusYears(1).atTime(LocalTime.MAX);
        LocalDateTime momB = begin.minusMonths(1).atStartOfDay();
        LocalDateTime momE = last.minusMonths(1).atTime(LocalTime.MAX);

        Map<LocalDate, Long> curMap;
        Map<LocalDate, Long> yoyMap;
        Map<LocalDate, Long> momMap;
        if ("ai".equals(id)) {
            curMap = countAiByDay(curB, curE);
            yoyMap = countAiByDay(yoyB, yoyE);
            momMap = countAiByDay(momB, momE);
        } else if ("traffic".equals(id) || "ops".equals(id) || "daily".equals(id)) {
            curMap = curCalls.inboundByDay();
            yoyMap = yoyCalls.inboundByDay();
            momMap = momCalls.inboundByDay();
        } else if ("topic".equals(id)) {
            curMap = countOutageTicketsByDay(filterTickets(curTickets, curB, curE));
            yoyMap = countOutageTicketsByDay(filterTickets(yoyTickets, yoyB, yoyE));
            momMap = countOutageTicketsByDay(filterTickets(momTickets, momB, momE));
        } else {
            curMap = countFormalTicketsByDay(filterTickets(curTickets, curB, curE));
            yoyMap = countFormalTicketsByDay(filterTickets(yoyTickets, yoyB, yoyE));
            momMap = countFormalTicketsByDay(filterTickets(momTickets, momB, momE));
        }

        List<Map<String, Object>> points = new ArrayList<>();
        for (LocalDate cursor = begin; !cursor.isAfter(last); cursor = cursor.plusDays(1)) {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("bucket", cursor.toString());
            point.put("current", curMap.getOrDefault(cursor, 0L));
            point.put("compare", yoyMap.getOrDefault(cursor.minusYears(1), 0L));
            point.put("mom", momMap.getOrDefault(cursor.minusMonths(1), 0L));
            points.add(point);
        }
        return points;
    }

    private Map<LocalDate, Long> countFormalTicketsByDay(List<Ticket> tickets) {
        Map<LocalDate, Long> map = new HashMap<>();
        for (Ticket t : tickets) {
            if (!isFormal(t) || t.getCreateTime() == null) {
                continue;
            }
            LocalDate day = toLocalDateTime(t.getCreateTime()).toLocalDate();
            map.merge(day, 1L, Long::sum);
        }
        return map;
    }

    private Map<LocalDate, Long> countInboundByDay(LocalDateTime begin, LocalDateTime end) {
        return snapshotCalls(begin, end).inboundByDay();
    }

    private Map<LocalDate, Long> countAiByDay(LocalDateTime begin, LocalDateTime end) {
        List<Map<String, Object>> sessions = aiRealtimeCallSessionMapper.selectMaps(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getCreateTime, toDate(begin))
            .le(AiRealtimeCallSession::getCreateTime, toDate(end))
            .select(AiRealtimeCallSession::getCreateTime));
        Map<LocalDate, Long> map = new HashMap<>();
        for (Map<String, Object> row : sessions) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            Date createTime = asDate(mapGet(row, "create_time", "createTime"));
            if (createTime == null) {
                continue;
            }
            map.merge(toLocalDateTime(createTime).toLocalDate(), 1L, Long::sum);
        }
        return map;
    }

    private List<Ticket> listTickets(LocalDateTime begin, LocalDateTime end) {
        String cacheKey = ticketCacheKey(begin, end);
        CacheEntry<List<Ticket>> cached = TICKET_CACHE.get(cacheKey);
        if (cached != null && !cached.expired()) {
            return cached.value();
        }
        Date beginDate = Date.from(begin.atZone(ZONE).toInstant());
        Date endDate = Date.from(end.atZone(ZONE).toInstant());
        // 大量行时 selectList+列裁剪比 selectMaps 再手工灌实体更稳、更快
        List<Ticket> list = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
            .select(
                Ticket::getId,
                Ticket::getTicketNo,
                Ticket::getTicketStatus,
                Ticket::getTicketKind,
                Ticket::getBizCategory,
                Ticket::getBizTopic,
                Ticket::getDistrict,
                Ticket::getAssignDeptCode,
                Ticket::getAssignDeptName,
                Ticket::getCallSource,
                Ticket::getCallReason,
                Ticket::getSourceCallId,
                Ticket::getAiAgentId,
                Ticket::getSourceType,
                Ticket::getVisitStatus,
                Ticket::getCreateTime,
                Ticket::getCreateBy,
                Ticket::getUrgencyCode,
                Ticket::getUrgencyName,
                Ticket::getHandlePath,
                Ticket::getArrivalOnTime,
                Ticket::getSkipArrival,
                Ticket::getAssignTime,
                Ticket::getArrivalAt,
                Ticket::getExpectedArrivalAt,
                Ticket::getTitle, Ticket::getCurrentNodeName, Ticket::getCompleteAt,
                Ticket::getReportTime, Ticket::getAiSatisfaction, Ticket::getCloseSatisfaction,
                Ticket::getOvertimeFlag, Ticket::getQualifiedFlag, Ticket::getResentFlag,
                Ticket::getTerminatedFlag, Ticket::getUrgedFlag, Ticket::getMisjudgedFlag,
                Ticket::getCloseResponsibility, Ticket::getSignTime
            )
            .ge(Ticket::getCreateTime, beginDate)
            .le(Ticket::getCreateTime, endDate));
        TICKET_CACHE.put(cacheKey, new CacheEntry<>(list, System.currentTimeMillis() + TICKET_CACHE_TTL_MS));
        return list;
    }

    private List<WaterTicketDispatch> listDispatches(List<Ticket> tickets) {
        if (tickets.isEmpty()) {
            return List.of();
        }
        List<Long> ids = tickets.stream().map(Ticket::getId).filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        String cacheKey = dispatchCacheKey(ids);
        CacheEntry<List<WaterTicketDispatch>> cached = DISPATCH_CACHE.get(cacheKey);
        if (cached != null && !cached.expired()) {
            return cached.value();
        }
        // 分批 IN + 只取统计字段，避免 select * 拖 rawJson/attachments
        List<WaterTicketDispatch> all = new ArrayList<>();
        int batch = 800;
        for (int i = 0; i < ids.size(); i += batch) {
            List<Long> slice = ids.subList(i, Math.min(i + batch, ids.size()));
            all.addAll(dispatchMapper.selectList(new LambdaQueryWrapper<WaterTicketDispatch>()
                .select(
                    WaterTicketDispatch::getTicketId,
                    WaterTicketDispatch::getDispatchStatus,
                    WaterTicketDispatch::getArrivalOnTime,
                    WaterTicketDispatch::getOvertime,
                    WaterTicketDispatch::getUrged,
                    WaterTicketDispatch::getResent,
                    WaterTicketDispatch::getIsTerminated,
                    WaterTicketDispatch::getQualified,
                    WaterTicketDispatch::getMisjudged,
                    WaterTicketDispatch::getSatisfaction,
                    WaterTicketDispatch::getResponsibility,
                    WaterTicketDispatch::getEventCause,
                    WaterTicketDispatch::getSignDept,
                    WaterTicketDispatch::getReportTime, WaterTicketDispatch::getSignTime
                )
                .in(WaterTicketDispatch::getTicketId, slice)));
        }
        DISPATCH_CACHE.put(cacheKey, new CacheEntry<>(all, System.currentTimeMillis() + TICKET_CACHE_TTL_MS));
        return all;
    }

    private static String ticketCacheKey(LocalDateTime begin, LocalDateTime end) {
        String tenant = String.valueOf(TenantHelper.getTenantId());
        return tenant + "|" + begin + "|" + end;
    }

    private static String dispatchCacheKey(List<Long> sortedIds) {
        String tenant = String.valueOf(TenantHelper.getTenantId());
        int hash = sortedIds.hashCode();
        return tenant + "|d|" + sortedIds.size() + "|" + hash
            + "|" + (sortedIds.isEmpty() ? 0 : sortedIds.get(0))
            + "|" + (sortedIds.isEmpty() ? 0 : sortedIds.get(sortedIds.size() - 1));
    }

    private record CacheEntry<T>(T value, long expireAtMs) {
        boolean expired() {
            return System.currentTimeMillis() > expireAtMs;
        }
    }

    private static Object mapGet(Map<String, Object> row, String... keys) {
        if (row == null || row.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            if (row.containsKey(key)) {
                return row.get(key);
            }
        }
        return null;
    }

    private static Long asLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        return Long.parseLong(text);
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Date asDate(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Date date) {
            return date;
        }
        if (value instanceof LocalDateTime ldt) {
            return Date.from(ldt.atZone(ZONE).toInstant());
        }
        if (value instanceof java.time.LocalDate ld) {
            return Date.from(ld.atStartOfDay(ZONE).toInstant());
        }
        return null;
    }

    private static TicketStatus asTicketStatus(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof TicketStatus status) {
            return status;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return TicketStatus.valueOf(text);
        } catch (Exception ignored) {
            for (TicketStatus status : TicketStatus.values()) {
                if (status.name().equalsIgnoreCase(text) || String.valueOf(status.ordinal()).equals(text)) {
                    return status;
                }
            }
            return null;
        }
    }

    private Map<Long, WaterTicketDispatch> indexDispatch(List<WaterTicketDispatch> dispatches) {
        Map<Long, WaterTicketDispatch> map = new HashMap<>();
        for (WaterTicketDispatch d : dispatches) {
            if (d.getTicketId() != null) {
                map.putIfAbsent(d.getTicketId(), d);
            }
        }
        return map;
    }

    private CallTraffic callTraffic(LocalDateTime begin, LocalDateTime end) {
        return snapshotCalls(begin, end).traffic();
    }

    private long countCalls(LocalDateTime begin, LocalDateTime end, String direction, Boolean answeredOnly) {
        LambdaQueryWrapper<CallRecord> qw = new LambdaQueryWrapper<CallRecord>()
            .eq(CallRecord::getDirection, direction)
            .ge(CallRecord::getStartedAt, begin)
            .le(CallRecord::getStartedAt, end);
        if (Boolean.TRUE.equals(answeredOnly)) {
            qw.and(w -> w.isNotNull(CallRecord::getAnsweredAt)
                .or()
                .eq(CallRecord::getCallStatus, "ANSWERED"));
        }
        Long count = callRecordMapper.selectCount(qw);
        return count == null ? 0 : count;
    }

    private long countLeaveMsg(LocalDateTime begin, LocalDateTime end) {
        Long count = voiceMailMessageMapper.selectCount(new LambdaQueryWrapper<VoiceMailMessage>()
            .ge(VoiceMailMessage::getCreateTime, toDate(begin))
            .le(VoiceMailMessage::getCreateTime, toDate(end)));
        return count == null ? 0 : count;
    }

    private long countQueryLogs(LocalDateTime begin, LocalDateTime end) {
        Long count = queryLogMapper.selectCount(new LambdaQueryWrapper<WaterQueryLog>()
            .ge(WaterQueryLog::getCreateTime, toDate(begin))
            .le(WaterQueryLog::getCreateTime, toDate(end)));
        return count == null ? 0 : count;
    }

    /** 未建单咨询：查询流水中通话号未出现在同期工单上 */
    private long countConsultOnlyQueries(List<Ticket> tickets, LocalDateTime begin, LocalDateTime end) {
        Set<String> ticketCalls = tickets.stream()
            .map(Ticket::getSourceCallId)
            .filter(StringUtils::hasText)
            .collect(Collectors.toSet());
        // 单列用 selectObjs，避免 selectMaps 单字段时出现 null/非 Map 行
        List<Object> callIds = queryLogMapper.selectObjs(new LambdaQueryWrapper<WaterQueryLog>()
            .select(WaterQueryLog::getSourceCallId)
            .ge(WaterQueryLog::getCreateTime, toDate(begin))
            .le(WaterQueryLog::getCreateTime, toDate(end)));
        Set<String> counted = new HashSet<>();
        long total = 0;
        for (Object raw : callIds) {
            String callId = asString(raw);
            if (StringUtils.hasText(callId)) {
                if (ticketCalls.contains(callId) || !counted.add(callId)) {
                    continue;
                }
            }
            total++;
        }
        return total;
    }

    private long countAiSessions(LocalDateTime begin, LocalDateTime end) {
        Long byConnected = aiRealtimeCallSessionMapper.selectCount(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getConnectedAt, begin)
            .le(AiRealtimeCallSession::getConnectedAt, end));
        if (byConnected != null && byConnected > 0) {
            return byConnected;
        }
        Long byCreate = aiRealtimeCallSessionMapper.selectCount(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getCreateTime, toDate(begin))
            .le(AiRealtimeCallSession::getCreateTime, toDate(end)));
        return byCreate == null ? 0 : byCreate;
    }

    private long countAiSessionsForTickets(List<Ticket> tickets) {
        if (tickets.isEmpty()) {
            return 0;
        }
        Date min = tickets.stream().map(Ticket::getCreateTime).filter(Objects::nonNull).min(Date::compareTo).orElse(null);
        Date max = tickets.stream().map(Ticket::getCreateTime).filter(Objects::nonNull).max(Date::compareTo).orElse(null);
        if (min == null || max == null) {
            return tickets.stream().filter(t -> t.getAiAgentId() != null || "AI".equalsIgnoreCase(t.getSourceType())).count();
        }
        return countAiSessions(toLocalDateTime(min), toLocalDateTime(max));
    }

    private PeriodSpan periodSpan(LocalDateTime begin, LocalDateTime end) {
        long days = Math.max(ChronoUnit.DAYS.between(begin.toLocalDate(), end.toLocalDate()) + 1, 1);
        LocalDateTime momEnd = begin.minusSeconds(1);
        LocalDateTime momBegin = momEnd.minusDays(days - 1).with(LocalTime.MIN);
        return new PeriodSpan(momBegin, momEnd, begin.minusYears(1), end.minusYears(1));
    }

    private PeriodBundle periodBundle(List<Ticket> tickets, List<WaterTicketDispatch> dispatches,
                                      LocalDateTime begin, LocalDateTime end,
                                      MetricNeed need, CallSnapshot callSnapshot) {
        List<Ticket> list = tickets == null ? listTickets(begin, end) : tickets;
        List<WaterTicketDispatch> dispatchList = dispatches == null ? listDispatches(list) : dispatches;
        Map<String, Long> cats = countByCategory(list);
        CallTraffic traffic = need.traffic()
            ? (callSnapshot != null && callSnapshot != CallSnapshot.EMPTY ? callSnapshot.traffic() : callTraffic(begin, end))
            : new CallTraffic(0, 0, 0, 0, 0);
        long assign = list.stream().filter(this::isFormal).count();
        long finish = dispatchList.stream().filter(d -> "办结".equals(d.getDispatchStatus())).count();
        long ontime = countOntimeArrivals(list, indexDispatch(dispatchList));
        long overtime = dispatchList.stream().filter(d -> "超时".equals(d.getOvertime())).count();
        long urge = dispatchList.stream().filter(d -> "是".equals(d.getUrged())).count();
        long resend = dispatchList.stream().filter(d -> "是".equals(d.getResent())).count();
        long stop = dispatchList.stream().filter(d -> "是".equals(d.getIsTerminated()) || "终止".equals(d.getDispatchStatus())).count();
        long late = countLateArrivals(list, indexDispatch(dispatchList));
        long bad = dispatchList.stream().filter(d -> "不合格".equals(d.getQualified())).count();
        return new PeriodBundle(
            traffic,
            cats.getOrDefault("业务咨询", 0L) + (need.consultExtra() ? countConsultOnlyQueries(list, begin, end) : 0L),
            cats.getOrDefault("业务报修", 0L),
            cats.getOrDefault("信息反馈", 0L),
            cats.getOrDefault("业务投诉", 0L),
            assign,
            finish,
            ontime,
            overtime,
            urge,
            resend,
            stop,
            late,
            bad,
            need.leave() ? countLeaveMsg(begin, end) : 0L,
            need.ai() ? countAiSessions(begin, end) : 0L,
            countSimple(list),
            calcSat(dispatchList)
        );
    }

    private Date toDate(LocalDateTime value) {
        return Date.from(value.atZone(ZONE).toInstant());
    }

    private LocalDateTime toLocalDateTime(Date value) {
        return LocalDateTime.ofInstant(value.toInstant(), ZONE);
    }

    private Map<String, Long> countByCategory(List<Ticket> tickets) {
        Map<String, String> labels = bizOptionLabels();
        return tickets.stream()
            .collect(Collectors.groupingBy(t -> resolveBizLabel(t.getBizCategory(), labels), Collectors.counting()));
    }

    private List<Map<String, Object>> categoryMix(long consult, long repair, long feedback, long complain) {
        long total = Math.max(consult + repair + feedback + complain, 1);
        return List.of(
            Map.of("name", "业务咨询", "value", round2(consult * 100.0 / total), "color", "#3ec8ff"),
            Map.of("name", "业务报修", "value", round2(repair * 100.0 / total), "color", "#5eead4"),
            Map.of("name", "信息反馈", "value", round2(feedback * 100.0 / total), "color", "#60a5fa"),
            Map.of("name", "业务投诉", "value", round2(complain * 100.0 / total), "color", "#f0b429")
        );
    }

    private List<Map<String, Object>> intentRank(List<Ticket> tickets) {
        Map<String, String> labels = bizOptionLabels();
        return tickets.stream()
            .collect(Collectors.groupingBy(t -> resolveBizLabel(t.getBizTopic(), labels), Collectors.counting()))
            .entrySet().stream()
            .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(8)
            .map(e -> Map.<String, Object>of("name", e.getKey(), "count", e.getValue()))
            .toList();
    }

    /** 表单选项 value→label；优先库内选项，其次内置供水编码映射 */
    private Map<String, String> bizOptionLabels() {
        String tenant = TenantHelper.getTenantId();
        String key = tenant == null ? "000000" : tenant;
        CacheEntry<Map<String, String>> hit = OPTION_LABEL_CACHE.get(key);
        if (hit != null && !hit.expired()) {
            return hit.value();
        }
        Map<String, String> map = new LinkedHashMap<>(BIZ_CODE_LABELS);
        try {
            List<FormFieldOption> options = formFieldOptionMapper.selectList(new LambdaQueryWrapper<FormFieldOption>()
                .select(FormFieldOption::getOptionValue, FormFieldOption::getOptionLabel));
            if (options != null) {
                for (FormFieldOption opt : options) {
                    if (opt == null || !StringUtils.hasText(opt.getOptionValue()) || !StringUtils.hasText(opt.getOptionLabel())) {
                        continue;
                    }
                    map.put(opt.getOptionValue().trim(), opt.getOptionLabel().trim());
                }
            }
        } catch (Exception ignored) {
            // 选项表不可用时仍用内置映射
        }
        OPTION_LABEL_CACHE.put(key, new CacheEntry<>(map, System.currentTimeMillis() + OPTION_LABEL_CACHE_TTL_MS));
        return map;
    }

    private String resolveBizLabel(String codeOrLabel, Map<String, String> labels) {
        String raw = defaultText(codeOrLabel, "未分类");
        if (labels != null && labels.containsKey(raw)) {
            return labels.get(raw);
        }
        return BIZ_CODE_LABELS.getOrDefault(raw, raw);
    }

    private List<Map<String, Object>> districtRows(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        List<WaterDistrictCatalog.DistrictDef> defs = districtCatalog.listAll();
        Map<String, long[]> map = new LinkedHashMap<>();
        Map<String, WaterDistrictCatalog.DistrictDef> byLabel = new LinkedHashMap<>();
        for (WaterDistrictCatalog.DistrictDef d : defs) {
            map.put(d.label(), new long[10]);
            byLabel.put(d.label(), d);
        }
        Map<String, String> labels = bizOptionLabels();
        for (Ticket ticket : tickets) {
            String name = districtCatalog.normalize(ticket.getDistrict());
            long[] arr = map.computeIfAbsent(name, k -> new long[10]);
            arr[0]++;
            if (isFormal(ticket)) arr[1]++;
            String category = resolveBizLabel(ticket.getBizCategory(), labels);
            if ("业务咨询".equals(category)) arr[2]++;
            else if ("业务报修".equals(category)) arr[3]++;
            else if ("信息反馈".equals(category)) arr[4]++;
            else if ("业务投诉".equals(category)) arr[5]++;
            WaterTicketDispatch dispatch = ticket.getId() == null || dispatchByTicket == null
                ? null
                : dispatchByTicket.get(ticket.getId());
            boolean finished = dispatch != null && "办结".equals(dispatch.getDispatchStatus());
            boolean stopped = dispatch != null && ("终止".equals(dispatch.getDispatchStatus()) || "是".equals(dispatch.getIsTerminated()));
            if (finished) arr[7]++;
            if (!finished && !stopped && (isFormal(ticket)
                || ticket.getTicketStatus() == TicketStatus.OPEN
                || ticket.getTicketStatus() == TicketStatus.PROCESSING)) {
                arr[6]++;
            }
            if (dispatch != null && "超时".equals(dispatch.getOvertime())) arr[8]++;
            if (isLateArrival(ticket, dispatch)) arr[9]++;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        int i = 0;
        for (Map.Entry<String, long[]> e : map.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "d" + i++);
            row.put("name", e.getKey());
            row.put("inbound", e.getValue()[0]);
            row.put("tickets", e.getValue()[1]);
            row.put("consult", e.getValue()[2]);
            row.put("repair", e.getValue()[3]);
            row.put("feedback", e.getValue()[4]);
            row.put("complain", e.getValue()[5]);
            row.put("open", e.getValue()[6]);
            row.put("finished", e.getValue()[7]);
            row.put("overtime", e.getValue()[8]);
            row.put("late", e.getValue()[9]);
            WaterDistrictCatalog.DistrictDef def = byLabel.get(e.getKey());
            row.put("lat", def != null && def.lat() != null ? def.lat() : 36.62);
            row.put("lng", def != null && def.lng() != null ? def.lng() : 101.78);
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> ticketFlow(List<WaterTicketDispatch> dispatches) {
        Map<String, Long> counts = FLOW_STAGES.stream().collect(Collectors.toMap(s -> s, s -> 0L, (a, b) -> a, LinkedHashMap::new));
        for (WaterTicketDispatch d : dispatches) {
            String status = d.getDispatchStatus();
            if ("终止".equals(status)) continue;
            if (counts.containsKey(status)) {
                counts.put(status, counts.get(status) + 1);
            }
        }
        return counts.entrySet().stream()
            .map(e -> Map.<String, Object>of("stage", e.getKey(), "count", e.getValue()))
            .toList();
    }

    private List<Map<String, Object>> watchTickets(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        return tickets.stream()
            .sorted((a, b) -> {
                Date left = a.getCreateTime();
                Date right = b.getCreateTime();
                if (left == null && right == null) return 0;
                if (left == null) return 1;
                if (right == null) return -1;
                return right.compareTo(left);
            })
            .limit(12)
            .map(t -> {
                WaterTicketDispatch d = dispatchByTicket.get(t.getId());
                String urgency = t.getUrgencyName() == null ? "" : t.getUrgencyName();
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", t.getTicketNo());
                row.put("type", defaultText(t.getBizTopic(), defaultText(t.getBizCategory(), "工单")));
                row.put("title", defaultText(t.getCallReason(), t.getTicketNo()));
                row.put("unit", defaultText(t.getAssignDeptName(), "-"));
                row.put("urgent", urgency.contains("非常") || urgency.contains("紧急") ? "very" : "normal");
                row.put("status", d == null ? ticketStatusLabel(t.getTicketStatus()) : defaultText(d.getDispatchStatus(), ticketStatusLabel(t.getTicketStatus())));
                row.put("from", callSourceLabel(t.getCallSource()));
                return row;
            })
            .toList();
    }

    private List<Map<String, Object>> deptAssign(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        Map<String, long[]> grouped = new LinkedHashMap<>();
        for (Ticket ticket : tickets) {
            if (!isFormal(ticket)) continue;
            String dept = defaultText(ticket.getAssignDeptName(), "未指定部门");
            long[] arr = grouped.computeIfAbsent(dept, k -> new long[5]);
            arr[0]++;
            WaterTicketDispatch d = dispatchByTicket.get(ticket.getId());
            if (d != null) {
                if ("及时".equals(d.getArrivalOnTime())) arr[1]++;
                if ("超时".equals(d.getOvertime())) arr[2]++;
                if ("办结".equals(d.getDispatchStatus())) arr[3]++;
                if ("满意".equals(d.getSatisfaction())) arr[4]++;
            }
        }
        return grouped.entrySet().stream()
            .sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]))
            .map(e -> {
                long[] arr = e.getValue();
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", e.getKey());
                row.put("assign", arr[0]);
                row.put("ontime", arr[1]);
                row.put("overtime", arr[2]);
                row.put("finish", arr[3]);
                row.put("sat", rate(arr[4], Math.max(arr[3], 1)));
                return row;
            })
            .toList();
    }

    private List<Map<String, Object>> ticketException(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        List<WaterTicketDispatch> dispatches = dispatchByTicket == null ? List.of() : new ArrayList<>(dispatchByTicket.values());
        long urge = dispatches.stream().filter(d -> "是".equals(d.getUrged())).count();
        long resend = dispatches.stream().filter(d -> "是".equals(d.getResent())).count();
        long stop = dispatches.stream().filter(d -> "是".equals(d.getIsTerminated()) || "终止".equals(d.getDispatchStatus())).count();
        long late = countLateArrivals(tickets, dispatchByTicket);
        long overtime = dispatches.stream().filter(d -> "超时".equals(d.getOvertime())).count();
        long bad = dispatches.stream().filter(d -> "不合格".equals(d.getQualified())).count();
        long unsat = dispatches.stream().filter(d -> "不满意".equals(d.getSatisfaction())).count();
        long noSat = dispatches.stream().filter(d -> "办结".equals(d.getDispatchStatus())).filter(d -> !StringUtils.hasText(d.getSatisfaction()) || "未评价".equals(d.getSatisfaction())).count();
        long mis = dispatches.stream().filter(d -> "有误判".equals(d.getMisjudged())).count();
        return List.of(
            Map.of("label", "催办", "value", urge),
            Map.of("label", "重发", "value", resend),
            Map.of("label", "终止", "value", stop),
            Map.of("label", "未及时进场", "value", late),
            Map.of("label", "超时", "value", overtime),
            Map.of("label", "不合格", "value", bad),
            Map.of("label", "不满意", "value", unsat),
            Map.of("label", "未做满意度", "value", noSat),
            Map.of("label", "误判", "value", mis)
        );
    }

    private List<Map<String, Object>> govItems(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        return tickets.stream()
            .filter(this::isGovOrMedia)
            .limit(10)
            .map(t -> {
                WaterTicketDispatch d = dispatchByTicket.get(t.getId());
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", String.valueOf(t.getId()));
                row.put("dept", defaultText(t.getAssignDeptName(), "-"));
                row.put("type", defaultText(t.getBizCategory(), "-"));
                row.put("theme", defaultText(t.getBizTopic(), "-"));
                row.put("ticketNo", t.getTicketNo());
                row.put("progress", d == null ? ticketStatusLabel(t.getTicketStatus()) : d.getDispatchStatus());
                row.put("remark", callSourceLabel(t.getCallSource()));
                return row;
            })
            .toList();
    }

    private SatAgg calcSat(List<WaterTicketDispatch> dispatches) {
        long unsat = 0;
        long ok = 0;
        long noSat = 0;
        for (WaterTicketDispatch d : dispatches) {
            WaterTicketStats.Sat sat = WaterTicketStats.satisfaction(d.getSatisfaction());
            if (sat == WaterTicketStats.Sat.UNSATISFIED) unsat++;
            else if (sat == WaterTicketStats.Sat.SATISFIED) ok++;
            else if ("办结".equals(d.getDispatchStatus())) noSat++;
        }
        // 与部门明细一致：满意（含基本满意）/ 已评价
        long evaluated = ok + unsat;
        double rate = evaluated == 0 ? 100.0 : (ok * 100.0 / evaluated);
        return new SatAgg(round2(rate), unsat, noSat);
    }

    private long countLateArrivals(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        return countArrival(tickets, dispatchByTicket, true);
    }

    private long countOntimeArrivals(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        return countArrival(tickets, dispatchByTicket, false);
    }

    private long countArrival(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket, boolean late) {
        if (tickets == null || tickets.isEmpty()) {
            return 0;
        }
        long count = 0;
        for (Ticket ticket : tickets) {
            if (!isFormal(ticket)) {
                continue;
            }
            WaterTicketDispatch dispatch = ticket.getId() == null || dispatchByTicket == null
                ? null
                : dispatchByTicket.get(ticket.getId());
            if (late ? isLateArrival(ticket, dispatch) : isOntimeArrival(ticket, dispatch)) {
                count++;
            }
        }
        return count;
    }

    private boolean isLateArrival(Ticket ticket, WaterTicketDispatch dispatch) {
        return "未及时".equals(arrivalFlag(ticket, dispatch));
    }

    private boolean isOntimeArrival(Ticket ticket, WaterTicketDispatch dispatch) {
        return "及时".equals(arrivalFlag(ticket, dispatch));
    }

    private String arrivalFlag(Ticket ticket, WaterTicketDispatch dispatch) {
        if (ticket == null) {
            return "";
        }
        if (TicketHandlePaths.isInternal(ticket.getHandlePath()) || dispatch == null) {
            String flag = resolveArrivalOnTime(ticket, dispatch);
            return "-".equals(flag) ? "" : flag;
        }
        return dispatch.getArrivalOnTime() == null ? "" : dispatch.getArrivalOnTime().trim();
    }

    private boolean isFormal(Ticket ticket) {
        String kind = ticket.getTicketKind();
        return !StringUtils.hasText(kind) || "formal".equalsIgnoreCase(kind);
    }

    private boolean isConsultTicket(Ticket ticket) {
        String kind = ticket.getTicketKind();
        return "simple".equalsIgnoreCase(kind) || "feedback".equalsIgnoreCase(kind);
    }

    private boolean isAiRelated(Ticket ticket) {
        return ticket.getAiAgentId() != null
            || "AI".equalsIgnoreCase(blankTo(ticket.getSourceType(), ""));
    }

    private boolean isRejudged(Ticket ticket) {
        String audit = blankTo(ticket.getAuditStatus(), "").toUpperCase(Locale.ROOT);
        return "RETURNED".equals(audit) || "退回".equals(ticket.getAuditStatus());
    }

    private boolean isPushOk(Ticket ticket, WaterTicketDispatch dispatch) {
        if (StringUtils.hasText(ticket.getExternalTicketNo())) {
            return true;
        }
        return dispatch != null && (StringUtils.hasText(dispatch.getExternalTicketNo()) || dispatch.getPushedAt() != null);
    }

    private boolean isSatisfied(WaterTicketDispatch dispatch) {
        if (dispatch == null || !StringUtils.hasText(dispatch.getSatisfaction())) {
            return false;
        }
        String sat = dispatch.getSatisfaction().trim();
        return "满意".equals(sat) || "非常满意".equals(sat) || "基本满意".equals(sat);
    }

    private String agentLabel(Object extension, Object agentId) {
        String ext = extension == null ? "" : String.valueOf(extension).trim();
        if (StringUtils.hasText(ext) && !"null".equalsIgnoreCase(ext)) {
            return "分机" + ext;
        }
        if (agentId != null && StringUtils.hasText(String.valueOf(agentId)) && !"null".equalsIgnoreCase(String.valueOf(agentId))) {
            return "坐席#" + agentId;
        }
        return "未绑定坐席";
    }

    /** 转人工量：优先 AI 会话 TRANSFER 标记，否则回退 AI 相关正式工单 */
    private long countToAgent(List<Ticket> tickets, LocalDateTime begin, LocalDateTime end, long aiRecv) {
        long transfer = countAiTransferSessions(begin, end);
        if (transfer > 0) {
            return transfer;
        }
        long aiFormal = tickets == null ? 0 : tickets.stream().filter(t -> isAiRelated(t) && isFormal(t)).count();
        if (aiFormal > 0) {
            return aiFormal;
        }
        // 无 AI 会话/工单时，不把全部正式交办当成转人工
        return aiRecv > 0 ? 0 : 0;
    }

    private long countAiTransferSessions(LocalDateTime begin, LocalDateTime end) {
        Long byFail = aiRealtimeCallSessionMapper.selectCount(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getConnectedAt, begin)
            .le(AiRealtimeCallSession::getConnectedAt, end)
            .and(w -> w.like(AiRealtimeCallSession::getFailureReason, "TRANSFER")
                .or().eq(AiRealtimeCallSession::getSessionState, "TRANSFERRED")
                .or().eq(AiRealtimeCallSession::getSessionState, "TRANSFERRING")));
        if (byFail != null && byFail > 0) {
            return byFail;
        }
        Long byCreate = aiRealtimeCallSessionMapper.selectCount(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getCreateTime, toDate(begin))
            .le(AiRealtimeCallSession::getCreateTime, toDate(end))
            .and(w -> w.like(AiRealtimeCallSession::getFailureReason, "TRANSFER")
                .or().eq(AiRealtimeCallSession::getSessionState, "TRANSFERRED")
                .or().eq(AiRealtimeCallSession::getSessionState, "TRANSFERRING")));
        return byCreate == null ? 0 : byCreate;
    }

    private FlowAgg flowAgg(List<Ticket> tickets, List<WaterTicketDispatch> dispatches) {
        Map<Long, WaterTicketDispatch> byTicket = indexDispatch(dispatches == null ? List.of() : dispatches);
        long consult = 0;
        long flow = 0;
        long rejudge = 0;
        long pushOk = 0;
        long callback = 0;
        for (Ticket ticket : tickets == null ? List.<Ticket>of() : tickets) {
            if (isConsultTicket(ticket)) {
                consult++;
            }
            if (!isFormal(ticket)) {
                continue;
            }
            flow++;
            if (isRejudged(ticket)) {
                rejudge++;
            }
            WaterTicketDispatch d = byTicket.get(ticket.getId());
            if (isPushOk(ticket, d)) {
                pushOk++;
                if (d != null && d.getLastCallbackAt() != null) {
                    callback++;
                }
            }
        }
        return new FlowAgg(consult, flow, rejudge, pushOk, callback);
    }

    private AgentAgg agentAgg(List<Ticket> tickets, List<WaterTicketDispatch> dispatches,
                              LocalDateTime begin, LocalDateTime end, CallSnapshot calls) {
        long answer = calls == null ? 0 : calls.traffic().valid();
        long avgTalk = calls == null ? 0 : calls.avgTalkSeconds();
        Map<Long, WaterTicketDispatch> byTicket = indexDispatch(dispatches == null ? List.of() : dispatches);
        long judge = 0;
        long visit = 0;
        long visitDone = 0;
        long satOk = 0;
        for (Ticket ticket : tickets == null ? List.<Ticket>of() : tickets) {
            if (isFormal(ticket)) {
                judge++;
            }
            String vs = blankTo(ticket.getVisitStatus(), "").toUpperCase(Locale.ROOT);
            if (!vs.isEmpty() && !"NONE".equals(vs)) {
                visit++;
                if ("DONE".equals(vs)) {
                    visitDone++;
                }
            }
            if (isSatisfied(byTicket.get(ticket.getId()))) {
                satOk++;
            }
        }
        double satRate = rate(satOk, Math.max(judge, 1));
        return new AgentAgg(answer, judge, visit, visitDone, satRate, avgTalk);
    }

    private long countSimple(List<Ticket> tickets) {
        return tickets.stream().filter(this::isConsultTicket).count();
    }

    private boolean isGovOrMedia(Ticket ticket) {
        String source = ticket.getCallSource() == null ? "" : ticket.getCallSource().toUpperCase(Locale.ROOT);
        return "GOV_12345".equals(source) || "MEDIA".equals(source);
    }

    private Map<String, Object> kpi(String id, String label, String value, String unit, String tone, String delta) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("label", label);
        map.put("value", value);
        map.put("unit", unit);
        map.put("tone", tone);
        map.put("delta", delta);
        return map;
    }

    private Map<String, Object> metric(String key, String name, Number current, String unit, Number yoyBase, Number momBase) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("key", key);
        map.put("name", name);
        map.put("current", current);
        map.put("unit", unit);
        map.put("desc", name);
        map.put("yoyValue", yoyBase == null ? 0 : yoyBase);
        map.put("momValue", momBase == null ? 0 : momBase);
        map.put("yoyDelta", pctDelta(current, yoyBase));
        map.put("momDelta", pctDelta(current, momBase));
        return map;
    }

    /**
     * 报表下钻：汇总 → 工单清单（分页）。
     * metric / dim / dimValue 组合过滤，支撑 KPI 与明细行点击。
     */
    public Map<String, Object> drill(String reportId, LocalDate beginDate, LocalDate endDate,
                                     String metric, String dim, String dimValue,
                                     Integer pageNum, Integer pageSize) {
        LocalDate end = endDate == null ? LocalDate.now() : endDate;
        LocalDate begin = beginDate == null ? end.withDayOfMonth(1) : beginDate;
        LocalDateTime beginAt = begin.atStartOfDay();
        LocalDateTime endAt = end.atTime(LocalTime.MAX);
        String id = reportId == null ? "daily" : reportId.trim().toLowerCase(Locale.ROOT);
        int page = pageNum == null || pageNum < 1 ? 1 : pageNum;
        int size = pageSize == null || pageSize < 1 ? 20 : Math.min(pageSize, 100);

        if (WORK_STATS.equals(id)) {
            Map<String, Object> result = WaterTicketStats.drill(workFacts(beginAt, endAt), metric, dim, dimValue, page, size);
            result.put("reportId", id);
            result.put("beginDate", begin.toString());
            result.put("endDate", end.toString());
            return result;
        }
        List<Ticket> tickets = listTicketsForDrill(beginAt, endAt);
        Map<Long, WaterTicketDispatch> dispatchByTicket = indexDispatch(listDispatches(tickets));
        List<Ticket> filtered = tickets.stream()
            .filter(t -> matchMetric(t, dispatchByTicket.get(t.getId()), metric))
            .filter(t -> matchDim(t, dispatchByTicket.get(t.getId()), dim, dimValue))
            .sorted(Comparator.comparing(Ticket::getCreateTime, Comparator.nullsLast(Comparator.reverseOrder())))
            .toList();

        int total = filtered.size();
        int from = Math.min((page - 1) * size, total);
        int to = Math.min(from + size, total);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Ticket t : filtered.subList(from, to)) {
            WaterTicketDispatch d = dispatchByTicket.get(t.getId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", t.getId());
            row.put("ticketNo", t.getTicketNo());
            row.put("title", defaultText(t.getTitle(), defaultText(t.getCallReason(), t.getTicketNo())));
            row.put("ticketKind", ticketKindLabel(t.getTicketKind()));
            row.put("bizCategory", defaultText(t.getBizCategory(), "-"));
            row.put("bizTopic", defaultText(t.getBizTopic(), "-"));
            row.put("district", defaultText(t.getDistrict(), "-"));
            row.put("assignDeptName", defaultText(t.getAssignDeptName(), "-"));
            row.put("ticketStatus", ticketStatusLabel(t.getTicketStatus()));
            row.put("dispatchStatus", d == null ? "-" : defaultText(d.getDispatchStatus(), "-"));
            row.put("createTime", t.getCreateTime() == null ? "" : toLocalDateTime(t.getCreateTime()).toString().replace('T', ' '));
            Map<String, Object> stage = stageDetailRow(t, d);
            row.putAll(stage);
            rows.add(row);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reportId", id);
        result.put("beginDate", begin.toString());
        result.put("endDate", end.toString());
        result.put("metric", blankTo(metric, ""));
        result.put("dim", blankTo(dim, ""));
        result.put("dimValue", blankTo(dimValue, ""));
        result.put("total", total);
        result.put("pageNum", page);
        result.put("pageSize", size);
        result.put("rows", rows);
        result.put("drillable", true);
        return result;
    }

    private List<Ticket> listTicketsForDrill(LocalDateTime begin, LocalDateTime end) {
        Date beginDate = Date.from(begin.atZone(ZONE).toInstant());
        Date endDate = Date.from(end.atZone(ZONE).toInstant());
        return ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
            .select(
                Ticket::getId,
                Ticket::getTicketNo,
                Ticket::getTitle,
                Ticket::getTicketStatus,
                Ticket::getTicketKind,
                Ticket::getBizCategory,
                Ticket::getBizTopic,
                Ticket::getDistrict,
                Ticket::getAssignDeptName,
                Ticket::getHandlePath,
                Ticket::getCurrentNodeName,
                Ticket::getCallReason,
                Ticket::getAiAgentId,
                Ticket::getSourceType,
                Ticket::getVisitStatus,
                Ticket::getAuditStatus,
                Ticket::getExternalTicketNo,
                Ticket::getOutageHit,
                Ticket::getCreateTime,
                Ticket::getCreateBy,
                Ticket::getClosedAt,
                Ticket::getResolvedAt,
                Ticket::getDispatchAt, Ticket::getDispatchPerson, Ticket::getDispatchPhone,
                Ticket::getSignTime, Ticket::getSignPerson, Ticket::getSignPhone,
                Ticket::getAssignTime, Ticket::getInternalHandlerName, Ticket::getResponsiblePhone,
                Ticket::getArrivalAt, Ticket::getArrivePerson, Ticket::getArrivePhone, Ticket::getSkipArrival,
                Ticket::getArrivalOnTime, Ticket::getExpectedArrivalAt,
                Ticket::getProcessAt, Ticket::getProcessPerson, Ticket::getProcessPhone,
                Ticket::getCompleteAt, Ticket::getCompletePerson, Ticket::getCompletePhone,
                Ticket::getReportTime, Ticket::getReporterName, Ticket::getReportPhone,
                Ticket::getCloserName, Ticket::getCloserPhone
            )
            .ge(Ticket::getCreateTime, beginDate)
            .le(Ticket::getCreateTime, endDate)
            .orderByDesc(Ticket::getCreateTime)
            .last("LIMIT 5000"));
    }

    private boolean matchMetric(Ticket ticket, WaterTicketDispatch dispatch, String metric) {
        if (!StringUtils.hasText(metric)) {
            return true;
        }
        String key = metric.trim();
        return switch (key) {
            case "consultCnt", "consultTicketCnt" ->
                "业务咨询".equals(defaultText(ticket.getBizCategory(), "")) || isConsultTicket(ticket);
            case "repairCnt" -> "业务报修".equals(defaultText(ticket.getBizCategory(), ""));
            case "feedbackCnt" -> "信息反馈".equals(defaultText(ticket.getBizCategory(), "")) || "feedback".equalsIgnoreCase(ticket.getTicketKind());
            case "complainCnt" -> "业务投诉".equals(defaultText(ticket.getBizCategory(), ""));
            case "assignCnt", "flowTicketCnt", "judgeCnt" -> isFormal(ticket);
            case "ontimeEntry", "ontimeRate" -> isFormal(ticket) && isOntimeArrival(ticket, dispatch);
            case "lateEntry" -> isFormal(ticket) && isLateArrival(ticket, dispatch);
            case "overtimeCnt", "overtimeRate" ->
                isFormal(ticket) && dispatch != null && "超时".equals(dispatch.getOvertime());
            case "finishCnt", "finishRate" -> isFormal(ticket) && dispatch != null && "办结".equals(dispatch.getDispatchStatus());
            case "resendCnt", "urgeCnt" ->
                isFormal(ticket) && dispatch != null
                    && ("是".equals(dispatch.getResent()) || "是".equals(dispatch.getUrged()));
            case "stopCnt" ->
                isFormal(ticket) && dispatch != null
                    && ("是".equals(dispatch.getIsTerminated()) || "终止".equals(dispatch.getDispatchStatus()));
            case "badTicket", "passRate" -> isFormal(ticket) && dispatch != null && "不合格".equals(dispatch.getQualified());
            case "unsatCnt", "satRate", "noSatCnt" -> isFormal(ticket) && dispatch != null;
            case "misjudgeCnt", "accuracyRate" -> isFormal(ticket) && dispatch != null && "有误判".equals(dispatch.getMisjudged());
            case "visitCnt", "visitDoneRate" -> {
                String vs = blankTo(ticket.getVisitStatus(), "").toUpperCase(Locale.ROOT);
                yield !vs.isEmpty() && !"NONE".equals(vs);
            }
            case "waterFeeCnt" -> isWaterFeeTicket(ticket);
            case "outageCnt", "outagePeak" -> isOutageTicket(ticket);
            case "aiRecv", "aiFinish", "selfServeRate", "toAgentRate" -> isAiRelated(ticket) || isConsultTicket(ticket);
            case "rejudgeRate" -> isFormal(ticket) && isRejudged(ticket);
            case "pushOkRate" -> isFormal(ticket) && isPushOk(ticket, dispatch);
            case "callbackRate" -> isFormal(ticket) && dispatch != null && dispatch.getLastCallbackAt() != null;
            case "inbound", "outbound", "validCnt", "invalidCnt", "leaveMsg",
                 "connectRate", "abandonRate", "avgTalkSec", "answerCnt", "avgHandleSec" ->
                // 话务类指标：下钻到同期工单清单（无通话明细表时的落点）
                true;
            default -> true;
        };
    }

    private boolean matchDim(Ticket ticket, WaterTicketDispatch dispatch, String dim, String dimValue) {
        if (!StringUtils.hasText(dim) || !StringUtils.hasText(dimValue)) {
            return true;
        }
        String key = dim.trim().toLowerCase(Locale.ROOT);
        String expect = dimValue.trim();
        if ("合计".equals(expect) || "小计".equals(expect) || "高频问题".equals(expect)) {
            return true;
        }
        return switch (key) {
            case "dept", "assigndept", "assigndeptname" ->
                expect.equals(defaultText(ticket.getAssignDeptName(), "未指定部门"))
                    || ("咨询台账".equals(expect) && isConsultTicket(ticket));
            case "cat", "category", "bizcategory" ->
                expect.equals(resolveBizLabel(ticket.getBizCategory(), bizOptionLabels()))
                    || expect.equals(defaultText(ticket.getBizCategory(), "其他"));
            case "topic", "biztopic", "work" ->
                expect.equals(defaultText(ticket.getBizTopic(), "未分类"));
            case "district" -> {
                String label = districtCatalog.normalize(ticket.getDistrict());
                yield expect.equals(label) || expect.equals(defaultText(ticket.getDistrict(), "未分区"));
            }
            case "day" -> ticket.getCreateTime() != null
                && expect.equals(toLocalDateTime(ticket.getCreateTime()).toLocalDate().toString());
            case "reason" -> expect.equals(responsibilityLabel(dispatch));
            case "agent" -> {
                String label = agentLabel(null, ticket.getCreateBy());
                yield expect.equals(label) || expect.contains(String.valueOf(ticket.getCreateBy()));
            }
            case "kind", "tickettype" ->
                expect.contains("咨询") ? isConsultTicket(ticket)
                    : expect.contains("流转") || expect.contains("正式") ? isFormal(ticket) : true;
            default -> true;
        };
    }

    private double pctDelta(Number current, Number base) {
        double cur = current == null ? 0 : current.doubleValue();
        double prev = base == null ? 0 : base.doubleValue();
        if (prev == 0) {
            return cur == 0 ? 0 : 100;
        }
        return round2((cur - prev) * 100.0 / prev);
    }

    private Map<String, Object> sheet(String title, List<Map<String, Object>> columns, List<Map<String, Object>> rows, String note) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("title", title);
        map.put("columns", columns);
        map.put("rows", rows);
        map.put("note", note);
        return map;
    }

    private Map<String, Object> col(String prop, String label, int width) {
        return Map.of("prop", prop, "label", label, "width", width);
    }

    private String buildAiSummary(List<Ticket> tickets, long assign, long aiRecv, long leaveMsg, CallTraffic traffic) {
        return buildReportAiSummary(LocalDate.now(), LocalDate.now(), tickets, assign, aiRecv, leaveMsg, traffic);
    }

    /** 报表/大屏共用的智能体文字总结 */
    private String buildReportAiSummary(LocalDate begin, LocalDate end, List<Ticket> tickets,
                                        long assign, long aiRecv, long leaveMsg, CallTraffic traffic) {
        String period = begin != null && end != null && begin.equals(end)
            ? begin.toString()
            : (begin == null || end == null ? "统计区间" : begin + " 至 " + end);
        long simpleFinish = countSimple(tickets);
        LocalDateTime beginAt = begin == null ? LocalDate.now().atStartOfDay() : begin.atStartOfDay();
        LocalDateTime endAt = end == null ? LocalDate.now().atTime(LocalTime.MAX) : end.atTime(LocalTime.MAX);
        double toAgentRate = rate(countToAgent(tickets, beginAt, endAt, aiRecv), aiRecv);
        String hot = intentRank(tickets).stream()
            .limit(3)
            .map(m -> m.get("name") + "(" + m.get("count") + ")")
            .collect(Collectors.joining("、"));
        StringBuilder sb = new StringBuilder();
        sb.append(period).append("：呼入 ").append(traffic.inbound()).append(" 通（有效 ")
            .append(traffic.valid()).append(" / 无效 ").append(traffic.invalid()).append("），留言 ")
            .append(leaveMsg).append(" 条；智能客服接待 ").append(aiRecv).append(" 通，直接办结 ")
            .append(simpleFinish).append(" 通，正式交办 ").append(assign)
            .append(" 件（转人工率 ").append(formatRate(toAgentRate)).append("%）；相关工单 ")
            .append(tickets.size()).append(" 件。");
        if (StringUtils.hasText(hot)) {
            sb.append("热点诉求：").append(hot).append("。");
        }
        return sb.toString();
    }

    private String shareText(long part, long total) {
        return "占比 " + formatRate(rate(part, Math.max(total, 1))) + "%";
    }

    /** 分母为 0 时返回 0，避免 AI接待=0 却出现转人工率 600% */
    private double rate(long part, long total) {
        if (total <= 0) return 0;
        return round2(part * 100.0 / total);
    }

    private double round2(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private String formatRate(double value) {
        return String.valueOf(round2(value));
    }

    private String defaultText(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private String ticketKindLabel(String kind) {
        if ("simple".equalsIgnoreCase(kind)) return "简易工单";
        if ("feedback".equalsIgnoreCase(kind)) return "信息反馈";
        return "正式工单";
    }

    private String ticketStatusLabel(TicketStatus status) {
        if (status == null) return "-";
        return switch (status) {
            case OPEN -> "待处理";
            case PROCESSING -> "处理中";
            case RESOLVED -> "已办结";
            case CLOSED -> "已关闭";
        };
    }

    private String callSourceLabel(String source) {
        if (!StringUtils.hasText(source)) return "热线";
        return switch (source.toUpperCase(Locale.ROOT)) {
            case "GOV_12345" -> "12345";
            case "MEDIA" -> "媒体";
            case "DEPT" -> "部门反馈";
            default -> "热线";
        };
    }

    private Map<String, Object> opsSheet(LocalDate begin, LocalDate end, List<Ticket> tickets, CallSnapshot curCalls) {
        LocalDateTime beginAt = begin.atStartOfDay();
        LocalDateTime endAt = end.atTime(LocalTime.MAX);
        Map<LocalDate, long[]> callByDay = curCalls.callStatsByDay();
        Map<LocalDate, long[]> talkByDay = curCalls.talkByDay();
        Map<LocalDate, Long> assignByDay = countFormalTicketsByDay(tickets);
        Map<LocalDate, Long> aiByDay = countAiByDay(beginAt, endAt);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (LocalDate day = begin; !day.isAfter(end); day = day.plusDays(1)) {
            long[] call = callByDay.getOrDefault(day, new long[]{0, 0, 0});
            long inbound = call[0];
            long answered = call[1];
            long invalid = call[2];
            long[] talk = talkByDay.getOrDefault(day, new long[]{0, 0});
            long avgTalk = talk[1] == 0 ? 0 : Math.round(talk[0] * 1.0 / talk[1]);
            long assign = assignByDay.getOrDefault(day, 0L);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("day", day.toString());
            row.put("inbound", inbound);
            row.put("answered", answered);
            row.put("connectRate", formatRate(rate(answered, inbound)) + "%");
            row.put("abandonRate", formatRate(rate(invalid, inbound)) + "%");
            row.put("avgTalkSec", avgTalk);
            long aiRecv = aiByDay.getOrDefault(day, 0L);
            // 按日转人工：优先当日 AI 转接会话，否则回退当日正式交办量（无会话数据时的近似）
            long dayTransfer = countAiTransferSessions(day.atStartOfDay(), day.atTime(LocalTime.MAX));
            long dayToAgent = dayTransfer > 0 ? dayTransfer : assign;
            row.put("toAgentRate", formatRate(rate(dayToAgent, Math.max(aiRecv > 0 ? aiRecv : inbound, 1))) + "%");
            row.put("aiRecv", aiRecv);
            row.put("rowType", "normal");
            rows.add(row);
        }
        return sheet("话务运营日报/月报",
            List.of(
                col("day", "日期", 110),
                col("inbound", "呼入量", 80),
                col("answered", "接通量", 80),
                col("connectRate", "接通率", 80),
                col("abandonRate", "放弃率", 80),
                col("avgTalkSec", "平均通话(秒)", 110),
                col("toAgentRate", "转人工率", 90),
                col("aiRecv", "AI接待", 80)
            ),
            rows,
            "接通率=有效接通/呼入；放弃率=未接通/呼入；转人工率=AI转接/AI接待；排队时长暂无统一字段，后续可补");
    }

    private CallSnapshot snapshotCalls(LocalDateTime begin, LocalDateTime end) {
        List<Map<String, Object>> rows = callRecordMapper.selectMaps(new LambdaQueryWrapper<CallRecord>()
            .ge(CallRecord::getStartedAt, begin)
            .le(CallRecord::getStartedAt, end)
            .select(CallRecord::getDirection, CallRecord::getStartedAt,
                CallRecord::getAnsweredAt, CallRecord::getCallStatus, CallRecord::getDurationSeconds));
        return CallSnapshot.fromMaps(rows);
    }

    private Map<String, Object> topicSheet(List<Ticket> tickets) {
        Map<String, long[]> byDistrict = new LinkedHashMap<>();
        Map<String, Long> topicRank = new LinkedHashMap<>();
        Map<String, String> labels = bizOptionLabels();
        for (Ticket t : tickets) {
            String district = districtCatalog.normalize(t.getDistrict());
            if (!StringUtils.hasText(district) || "未分区".equals(district)) {
                district = defaultText(t.getDistrict(), "未分区");
            }
            long[] arr = byDistrict.computeIfAbsent(district, k -> new long[4]);
            if (isWaterFeeTicket(t)) arr[0]++;
            if (isOutageTicket(t)) arr[1]++;
            String category = resolveBizLabel(t.getBizCategory(), labels);
            if ("业务报修".equals(category)) arr[2]++;
            if ("业务投诉".equals(category)) arr[3]++;
            String topic = resolveBizLabel(defaultText(t.getBizTopic(), defaultText(t.getBizCategory(), "其他")), labels);
            topicRank.merge(topic, 1L, Long::sum);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<String, long[]> e : byDistrict.entrySet()) {
            long[] v = e.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("district", e.getKey());
            row.put("waterFee", v[0]);
            row.put("outage", v[1]);
            row.put("repair", v[2]);
            row.put("complain", v[3]);
            row.put("total", v[0] + v[1] + v[2] + v[3]);
            row.put("rowType", "normal");
            rows.add(row);
        }
        topicRank.entrySet().stream()
            .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(10)
            .forEach(e -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("district", "高频问题");
                row.put("waterFee", e.getKey());
                row.put("outage", e.getValue());
                row.put("repair", "-");
                row.put("complain", "-");
                row.put("total", e.getValue());
                row.put("rowType", "meta");
                rows.add(row);
            });
        return sheet("业务专题报表",
            List.of(
                col("district", "片区/分类", 120),
                col("waterFee", "水费咨询", 90),
                col("outage", "停水咨询", 90),
                col("repair", "报修", 80),
                col("complain", "投诉", 80),
                col("total", "合计", 80)
            ),
            rows,
            "停水口径：outageHit 或主题/类别含停水；水费口径：主题/类别含水费/缴费");
    }

    private Map<String, Object> slaSheet(List<Ticket> tickets, Map<Long, WaterTicketDispatch> dispatchByTicket) {
        return WaterTicketStats.slaSheet(formalFacts(tickets, dispatchByTicket));
    }

    private long avgInboundTalkSeconds(LocalDateTime begin, LocalDateTime end) {
        List<CallRecord> records = callRecordMapper.selectList(new LambdaQueryWrapper<CallRecord>()
            .eq(CallRecord::getDirection, "INBOUND")
            .ge(CallRecord::getStartedAt, begin)
            .le(CallRecord::getStartedAt, end)
            .and(w -> w.isNotNull(CallRecord::getAnsweredAt).or().eq(CallRecord::getCallStatus, "ANSWERED"))
            .isNotNull(CallRecord::getDurationSeconds)
            .select(CallRecord::getId, CallRecord::getDurationSeconds));
        if (records.isEmpty()) {
            return 0;
        }
        long sum = 0;
        long n = 0;
        for (CallRecord record : records) {
            if (record.getDurationSeconds() != null && record.getDurationSeconds() > 0) {
                sum += record.getDurationSeconds();
                n++;
            }
        }
        return n == 0 ? 0 : Math.round(sum * 1.0 / n);
    }

    private Map<LocalDate, Long> countOutageTicketsByDay(List<Ticket> tickets) {
        Map<LocalDate, Long> map = new HashMap<>();
        for (Ticket t : tickets) {
            if (!isOutageTicket(t) || t.getCreateTime() == null) {
                continue;
            }
            map.merge(toLocalDateTime(t.getCreateTime()).toLocalDate(), 1L, Long::sum);
        }
        return map;
    }

    private boolean isOutageTicket(Ticket ticket) {
        if (Boolean.TRUE.equals(ticket.getOutageHit())) {
            return true;
        }
        String text = (defaultText(ticket.getBizCategory(), "") + " " + defaultText(ticket.getBizTopic(), "")
            + " " + defaultText(ticket.getCallReason(), "")).toLowerCase(Locale.ROOT);
        return text.contains("停水") || text.contains("outage");
    }

    private boolean isWaterFeeTicket(Ticket ticket) {
        String text = defaultText(ticket.getBizCategory(), "") + " " + defaultText(ticket.getBizTopic(), "")
            + " " + defaultText(ticket.getCallReason(), "");
        return text.contains("水费") || text.contains("缴费") || text.contains("账单");
    }

    private TopicAgg topicAgg(List<Ticket> tickets) {
        long waterFee = 0;
        long outage = 0;
        Map<LocalDate, Long> outageByDay = new HashMap<>();
        Map<String, Long> topicRank = new HashMap<>();
        Map<String, String> labels = bizOptionLabels();
        for (Ticket t : tickets) {
            if (isWaterFeeTicket(t)) waterFee++;
            if (isOutageTicket(t)) {
                outage++;
                if (t.getCreateTime() != null) {
                    outageByDay.merge(toLocalDateTime(t.getCreateTime()).toLocalDate(), 1L, Long::sum);
                }
            }
            String topic = resolveBizLabel(defaultText(t.getBizTopic(), defaultText(t.getBizCategory(), "其他")), labels);
            topicRank.merge(topic, 1L, Long::sum);
        }
        long peak = outageByDay.values().stream().mapToLong(Long::longValue).max().orElse(0L);
        long top = topicRank.values().stream().mapToLong(Long::longValue).max().orElse(0L);
        return new TopicAgg(waterFee, outage, peak, top);
    }

    private VisitAgg visitAgg(List<Ticket> tickets) {
        long total = 0;
        long done = 0;
        for (Ticket t : tickets) {
            String vs = blankTo(t.getVisitStatus(), "").toUpperCase(Locale.ROOT);
            if (vs.isEmpty()) {
                continue;
            }
            total++;
            if ("DONE".equals(vs)) {
                done++;
            }
        }
        return new VisitAgg(total, done);
    }

    private String blankTo(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private record SatAgg(double rate, long unsat, long noSat) {
    }

    private record TopicAgg(long waterFee, long outage, long outagePeak, long topCount) {
    }

    private record VisitAgg(long total, long done) {
    }

    private record CallTraffic(long inbound, long outbound, long valid, long invalid, long outboundAnswered) {
    }

    private record PeriodSpan(LocalDateTime momBegin, LocalDateTime momEnd, LocalDateTime yoyBegin, LocalDateTime yoyEnd) {
    }

    private record FlowAgg(long consult, long flow, long rejudge, long pushOk, long callback) {
    }

    private record AgentAgg(long answer, long judge, long visit, long visitDone, double satRate, long avgHandleSec) {
    }

    private record ReportWindows(
        LocalDateTime curBegin,
        LocalDateTime curEnd,
        LocalDateTime momBegin,
        LocalDateTime momEnd,
        LocalDateTime yoyBegin,
        LocalDateTime yoyEnd,
        LocalDateTime ytdBegin,
        LocalDateTime prevBegin,
        LocalDateTime prevEnd
    ) {
    }

    private record PeriodBundle(
        CallTraffic traffic,
        long consult,
        long repair,
        long feedback,
        long complain,
        long assign,
        long finish,
        long ontime,
        long overtime,
        long urge,
        long resend,
        long stop,
        long late,
        long bad,
        long leaveMsg,
        long aiRecv,
        long simpleFinish,
        SatAgg sat
    ) {
    }

    private record MetricNeed(boolean traffic, boolean consultExtra, boolean leave, boolean ai) {
        static final MetricNeed NONE = new MetricNeed(false, false, false, false);
    }

    /** 一次通话扫描的内存快照，供 KPI / 趋势 / 运营表复用 */
    private static final class CallSnapshot {
        static final CallSnapshot EMPTY = fromMaps(List.of());

        private final CallTraffic traffic;
        private final Map<LocalDate, Long> inboundByDay;
        private final Map<LocalDate, long[]> callStatsByDay;
        private final Map<LocalDate, long[]> talkByDay;
        private final long avgTalkSeconds;

        private CallSnapshot(CallTraffic traffic, Map<LocalDate, Long> inboundByDay,
                             Map<LocalDate, long[]> callStatsByDay, Map<LocalDate, long[]> talkByDay,
                             long avgTalkSeconds) {
            this.traffic = traffic;
            this.inboundByDay = inboundByDay;
            this.callStatsByDay = callStatsByDay;
            this.talkByDay = talkByDay;
            this.avgTalkSeconds = avgTalkSeconds;
        }

        static CallSnapshot fromMaps(List<Map<String, Object>> rows) {
            long inbound = 0;
            long outbound = 0;
            long valid = 0;
            long outboundAnswered = 0;
            long talkSum = 0;
            long talkCnt = 0;
            Map<LocalDate, Long> inboundByDay = new HashMap<>();
            Map<LocalDate, long[]> callStatsByDay = new HashMap<>();
            Map<LocalDate, long[]> talkByDay = new HashMap<>();
            for (Map<String, Object> row : rows) {
                if (row == null || row.isEmpty()) {
                    continue;
                }
                Object answeredAt = mapGet(row, "answered_at", "answeredAt");
                String callStatus = asString(mapGet(row, "call_status", "callStatus"));
                boolean answered = answeredAt != null || "ANSWERED".equals(callStatus);
                String direction = asString(mapGet(row, "direction"));
                Date started = asDate(mapGet(row, "started_at", "startedAt"));
                LocalDate day = started == null ? null : toLocalDateStatic(started);
                Long duration = asLong(mapGet(row, "duration_seconds", "durationSeconds"));
                if ("INBOUND".equals(direction)) {
                    inbound++;
                    if (answered) {
                        valid++;
                    }
                    if (day != null) {
                        inboundByDay.merge(day, 1L, Long::sum);
                        long[] acc = callStatsByDay.computeIfAbsent(day, d -> new long[3]);
                        acc[0]++;
                        if (answered) {
                            acc[1]++;
                        } else {
                            acc[2]++;
                        }
                        if (answered && duration != null && duration > 0) {
                            talkSum += duration;
                            talkCnt++;
                            long[] talk = talkByDay.computeIfAbsent(day, d -> new long[2]);
                            talk[0] += duration;
                            talk[1]++;
                        }
                    }
                } else if ("OUTBOUND".equals(direction)) {
                    outbound++;
                    if (answered) {
                        outboundAnswered++;
                    }
                }
            }
            return new CallSnapshot(
                new CallTraffic(inbound, outbound, valid, Math.max(inbound - valid, 0), outboundAnswered),
                inboundByDay,
                callStatsByDay,
                talkByDay,
                talkCnt == 0 ? 0 : Math.round(talkSum * 1.0 / talkCnt)
            );
        }

        private static LocalDate toLocalDateStatic(Date value) {
            return LocalDateTime.ofInstant(value.toInstant(), ZONE).toLocalDate();
        }

        CallTraffic traffic() {
            return traffic;
        }

        Map<LocalDate, Long> inboundByDay() {
            return inboundByDay;
        }

        Map<LocalDate, long[]> callStatsByDay() {
            return callStatsByDay;
        }

        Map<LocalDate, long[]> talkByDay() {
            return talkByDay;
        }

        long avgTalkSeconds() {
            return avgTalkSeconds;
        }
    }
}
