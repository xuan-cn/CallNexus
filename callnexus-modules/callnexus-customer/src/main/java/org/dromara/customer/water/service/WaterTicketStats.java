package org.dromara.customer.water.service;

import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.support.TicketHandlePaths;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.springframework.beans.BeanUtils;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/**
 * 工单统计分析口径：咨询类、类别/主题、区域完成率、部门处理量与四率。
 * 同时覆盖二级办理记录与内部办理工单。
 */
final class WaterTicketStats {

    static final String CONSULT = "业务咨询";
    static final String REPAIR = "业务报修";
    static final String FEEDBACK = "信息反馈";
    static final String COMPLAIN = "业务投诉";
    static final String UNKNOWN = "未分类";
    static final String NO_TOPIC = "未填主题";
    static final String NO_DEPT = "未指定部门";
    static final String NONE = "—";
    private static final List<String> CATEGORY_ORDER = List.of(CONSULT, REPAIR, FEEDBACK, COMPLAIN);
    private static final Set<String> REPAIRED_STAGES = Set.of("处理完毕", "上报", "办结");
    private static final Set<String> SIGNED_STAGES = Set.of("已签收", "派工", "进场", "处理中", "处理完毕", "上报", "办结");

    private WaterTicketStats() {
    }

    enum Sat { SATISFIED, UNSATISFIED, NONE }

    /** 单张工单归一化后的统计事实 */
    record Fact(Ticket ticket, String category, String topic, String district, String dept,
                boolean formal, boolean consult, boolean repair, boolean ai,
                boolean finished, boolean terminated, boolean ontime, boolean overtime,
                boolean repaired, String secondFlow, Sat sat, Extra extra) {
    }

    /** 扩展指标用到的办理事实 */
    record Extra(boolean signed, boolean handled, boolean late, boolean unqualified, boolean misjudged,
                 boolean urged, boolean resent, boolean visit, boolean visitDone) {
    }

    /** 一组工单的累计值 */
    static final class Agg {
        long total;
        long simple;
        long formal;
        long ai;
        long finished;
        long terminated;
        long ontime;
        long overtime;
        long secondFlow;
        long evaluated;
        long satisfied;
        long repair;
        long repaired;
        long signed;
        long handled;
        long late;
        long overtimeDone;
        long unqualified;
        long misjudged;
        long evaluatedDone;
        long onceDone;
        long urged;
        long resent;
        long visit;
        long visitDone;
        long complain;
        final Map<String, Long> byCategory = new HashMap<>();

        Agg add(Fact f) {
            Extra x = f.extra();
            if (x.signed()) signed++;
            if (x.handled()) handled++;
            if (x.late()) late++;
            if (x.urged()) urged++;
            if (x.resent()) resent++;
            if (x.visit()) visit++;
            if (x.visitDone()) visitDone++;
            if (f.category().contains("投诉")) complain++;
            if (f.finished()) {
                if (f.overtime()) overtimeDone++;
                if (x.unqualified()) unqualified++;
                if (x.misjudged()) misjudged++;
                if (f.sat() != Sat.NONE) evaluatedDone++;
                if (!x.resent()) onceDone++;
            }
            total++;
            if (f.formal()) formal++; else simple++;
            if (f.ai()) ai++;
            if (f.finished()) finished++;
            if (f.terminated()) terminated++;
            if (f.ontime()) ontime++;
            if (f.overtime()) overtime++;
            if (StringUtils.hasText(f.secondFlow())) secondFlow++;
            if (f.sat() != Sat.NONE) evaluated++;
            if (f.sat() == Sat.SATISFIED) satisfied++;
            if (f.repair()) {
                repair++;
                if (f.repaired()) repaired++;
            }
            byCategory.merge(f.category(), 1L, Long::sum);
            return this;
        }

        long open() { return Math.max(total - finished - terminated, 0); }
        double finishRate() { return rate(finished, total); }
        double ontimeRate() { return rate(ontime, total); }
        double satRate() { return rate(satisfied, evaluated); }
        double repairRate() { return rate(repaired, repair); }
    }

    static Agg agg(List<Fact> facts, Predicate<Fact> filter) {
        Agg a = new Agg();
        for (Fact f : facts) {
            if (filter.test(f)) a.add(f);
        }
        return a;
    }

    static Fact fact(Ticket t, WaterTicketDispatch d, String rawCategory, String rawTopic, String district) {
        boolean formal = isFormal(t);
        String kind = text(t.getTicketKind()).toLowerCase(Locale.ROOT);
        String category = text(rawCategory);
        boolean inferredConsult = false;
        if (category.isEmpty()) {
            // 简易工单按「普通咨询」建单，未填类别时计入咨询类
            if ("simple".equals(kind)) {
                category = CONSULT;
                inferredConsult = true;
            } else if ("feedback".equals(kind)) {
                category = FEEDBACK;
            } else {
                category = UNKNOWN;
            }
        }
        boolean consult = category.contains("咨询");
        boolean repair = category.contains("报修") || category.contains("抢修");
        String topic = text(rawTopic);
        if (topic.isEmpty()) {
            topic = inferredConsult || consult ? inferConsultTopic(t) : NO_TOPIC;
        }

        WaterTicketDispatch eff = effective(t, d);
        String stage = eff == null ? "" : text(eff.getDispatchStatus());
        if ("已办结".equals(stage)) stage = "办结";
        boolean terminated = eff != null && ("是".equals(text(eff.getIsTerminated())) || "终止".equals(stage));
        boolean done = t.getTicketStatus() == TicketStatus.RESOLVED || t.getTicketStatus() == TicketStatus.CLOSED;
        boolean finished = !terminated && ("办结".equals(stage) || ((eff == null || !StringUtils.hasText(stage)) && done));
        boolean repaired = repair && !terminated && (finished || REPAIRED_STAGES.contains(stage)
            || t.getCompleteAt() != null || t.getReportTime() != null
            || (eff != null && eff.getReportTime() != null));
        String arrival = eff == null ? "" : arrival(t, eff);
        boolean second = eff != null && ("是".equals(text(eff.getResent())) || "是".equals(text(eff.getUrged())));
        String source = text(t.getSourceType()).toUpperCase(Locale.ROOT);
        String overtime = eff == null ? "" : text(eff.getOvertime());
        String qualified = eff == null ? "" : text(eff.getQualified());
        String misjudged = eff == null ? "" : text(eff.getMisjudged());
        String visit = text(t.getVisitStatus()).toUpperCase(Locale.ROOT);
        boolean handled = !terminated && (finished || REPAIRED_STAGES.contains(stage));
        boolean signed = handled || SIGNED_STAGES.contains(stage) || t.getSignTime() != null
            || (eff != null && eff.getSignTime() != null);
        Extra extra = new Extra(signed, handled, "未及时".equals(arrival),
            "不合格".equals(qualified) || "否".equals(qualified),
            "有误判".equals(misjudged) || "是".equals(misjudged) || "误判".equals(misjudged),
            eff != null && "是".equals(text(eff.getUrged())),
            eff != null && "是".equals(text(eff.getResent())),
            // NONE 表示未发起回访
            !visit.isEmpty() && !"NONE".equals(visit), "DONE".equals(visit));
        return new Fact(t, category, topic, StringUtils.hasText(district) ? district : "其他",
            StringUtils.hasText(t.getAssignDeptName()) ? t.getAssignDeptName().trim() : NO_DEPT,
            formal, consult, repair, t.getAiAgentId() != null || source.startsWith("AI"),
            finished, terminated, "及时".equals(arrival),
            "超时".equals(overtime) || "是".equals(overtime),
            repaired, second ? "是" : "", eff == null ? Sat.NONE : satisfaction(eff.getSatisfaction()), extra);
    }

    static boolean isFormal(Ticket t) {
        String kind = t.getTicketKind();
        return !StringUtils.hasText(kind) || "formal".equalsIgnoreCase(kind);
    }

    /**
     * 内部办理工单（及无二级记录的正式工单）折算成办理记录；二级记录缺满意度时用回访满意度补齐。
     * 不修改缓存中的原始记录。
     */
    static WaterTicketDispatch effective(Ticket t, WaterTicketDispatch d) {
        if (!isFormal(t)) {
            return d;
        }
        if (d != null && !TicketHandlePaths.isInternal(t.getHandlePath())) {
            return d;
        }
        WaterTicketDispatch row = d == null ? new WaterTicketDispatch() : copy(d);
        row.setTicketId(t.getId());
        row.setTicketNo(t.getTicketNo());
        boolean terminated = "是".equals(text(t.getTerminatedFlag())) || "终止".equals(text(t.getCurrentNodeName()))
            || "是".equals(text(row.getIsTerminated())) || "终止".equals(text(row.getDispatchStatus()));
        boolean done = t.getTicketStatus() == TicketStatus.RESOLVED || t.getTicketStatus() == TicketStatus.CLOSED;
        String node = text(first(t.getCurrentNodeName(), row.getDispatchStatus()));
        if (terminated) {
            row.setDispatchStatus("终止");
            row.setIsTerminated("是");
        } else if (done || TicketHandlePaths.NODE_CLOSED.equals(node)) {
            row.setDispatchStatus("办结");
        } else {
            row.setDispatchStatus(TicketHandlePaths.isInternal(t.getHandlePath())
                ? TicketHandlePaths.normalizeInternalNode(node) : node);
        }
        row.setArrivalOnTime(arrival(t, d));
        row.setOvertime(first(t.getOvertimeFlag(), row.getOvertime()));
        row.setUrged(first(t.getUrgedFlag(), row.getUrged()));
        row.setResent(first(t.getResentFlag(), row.getResent()));
        row.setQualified(first(t.getQualifiedFlag(), row.getQualified()));
        row.setMisjudged(first(t.getMisjudgedFlag(), row.getMisjudged()));
        row.setResponsibility(first(t.getCloseResponsibility(), row.getResponsibility()));
        row.setEventCause(first(t.getEventCause(), row.getEventCause()));
        if (row.getReportTime() == null) {
            row.setReportTime(t.getReportTime());
        }
        row.setSatisfaction(pickSatisfaction(t.getCloseSatisfaction(), row.getSatisfaction(), t.getAiSatisfaction()));
        return row;
    }

    /** 报表口径的办理记录：合并内部工单并规范化进场、满意度取值 */
    static List<WaterTicketDispatch> mergeDispatches(Collection<Ticket> tickets, List<WaterTicketDispatch> dispatches) {
        Map<Long, WaterTicketDispatch> byId = new HashMap<>();
        for (WaterTicketDispatch d : dispatches) {
            if (d.getTicketId() != null) byId.putIfAbsent(d.getTicketId(), d);
        }
        List<WaterTicketDispatch> out = new ArrayList<>();
        for (Ticket t : tickets) {
            if (t.getId() == null || !isFormal(t)) continue;
            WaterTicketDispatch d = byId.get(t.getId());
            WaterTicketDispatch eff = effective(t, d);
            if (eff == d) {
                eff = copy(d);
            }
            eff.setArrivalOnTime(arrival(t, eff));
            eff.setSatisfaction(pickSatisfaction(eff.getSatisfaction(), t.getCloseSatisfaction(), t.getAiSatisfaction()));
            out.add(eff);
        }
        return out;
    }

    private static WaterTicketDispatch copy(WaterTicketDispatch d) {
        WaterTicketDispatch c = new WaterTicketDispatch();
        BeanUtils.copyProperties(d, c);
        return c;
    }

    static String arrival(Ticket t, WaterTicketDispatch d) {
        if (Boolean.TRUE.equals(t.getSkipArrival())) {
            return "无需进场";
        }
        String flag;
        if (d != null && !TicketHandlePaths.isInternal(t.getHandlePath())) {
            flag = text(d.getArrivalOnTime());
            if (flag.isEmpty()) flag = text(t.getArrivalOnTime());
        } else {
            flag = text(first(t.getArrivalOnTime(), d == null ? null : d.getArrivalOnTime()));
            if (flag.isEmpty() && t.getArrivalAt() != null) {
                Date expected = t.getExpectedArrivalAt();
                if (expected == null && t.getAssignTime() != null) {
                    expected = new Date(t.getAssignTime().getTime() + 3_600_000L);
                }
                if (expected != null) flag = t.getArrivalAt().after(expected) ? "未及时" : "及时";
            }
        }
        return switch (flag) {
            case "是" -> "及时";
            case "否", "不及时" -> "未及时";
            default -> flag;
        };
    }

    private static String pickSatisfaction(String... values) {
        for (String v : values) {
            Sat s = satisfaction(v);
            if (s == Sat.SATISFIED) return "满意";
            if (s == Sat.UNSATISFIED) return "不满意";
        }
        return null;
    }

    /** 与既有报表一致：已评价中除「不满意」外均计入满意（回访「基本满意」落库为「一般」） */
    static Sat satisfaction(String value) {
        String v = text(value);
        String up = v.toUpperCase(Locale.ROOT);
        if (v.isEmpty()) return Sat.NONE;
        if (up.contains("DISSATISFIED") || up.contains("UNSATISFIED") || up.endsWith("UNRESOLVED")
            || v.contains("不满意") || v.contains("未解决")) {
            return Sat.UNSATISFIED;
        }
        if (v.contains("满意") || v.contains("一般") || up.endsWith("SATISFIED") || up.endsWith("ACCEPTABLE")) {
            return Sat.SATISFIED;
        }
        return Sat.NONE;
    }

    private static String inferConsultTopic(Ticket t) {
        String s = text(t.getTitle()) + " " + text(t.getCallReason());
        if (s.contains("停水") || s.contains("无水")) return "停水信息咨询";
        if (s.matches("(?s).*(缴费|欠费|余额|水费|账单|用水信息).*")) return "缴费信息查询";
        if (s.contains("水质")) return "水质咨询";
        if (s.contains("政策") || s.contains("法规")) return "供水政策法规咨询";
        return "其他咨询";
    }

    record Kpi(String key, String name, String unit, long[] values, long[] bases) {
        boolean isRate() { return "%".equals(unit); }
    }

    private static Kpi count(String key, String name, List<List<Fact>> periods, Predicate<Fact> filter) {
        long[] v = new long[periods.size()];
        for (int i = 0; i < v.length; i++) v[i] = periods.get(i).stream().filter(filter).count();
        return new Kpi(key, name, "件", v, null);
    }

    private static Kpi ratio(String key, String name, Agg[] aggs, ToLongFunction<Agg> part, ToLongFunction<Agg> base) {
        return new Kpi(key, name, "%", Arrays.stream(aggs).mapToLong(part).toArray(),
            Arrays.stream(aggs).mapToLong(base).toArray());
    }

    /** periods 依次为本期、同比期、环比期 */
    static List<Kpi> kpis(List<List<Fact>> periods) {
        Agg[] aggs = periods.stream().map(l -> agg(l, Fact::formal)).toArray(Agg[]::new);
        return List.of(
            count("wsTotal", "工单总量", periods, f -> true),
            count("wsConsult", "咨询类工单", periods, Fact::consult),
            count("wsOther", "非咨询类工单", periods, f -> !f.consult()),
            count("wsHandled", "部门处理量", periods, Fact::formal),
            ratio("wsOntimeRate", "及时率", aggs, a -> a.ontime, a -> a.total),
            ratio("wsSatRate", "满意率", aggs, a -> a.satisfied, a -> a.evaluated),
            ratio("wsFinishRate", "办结率", aggs, a -> a.finished, a -> a.total),
            ratio("wsRepairRate", "抢修率", aggs, a -> a.repaired, a -> a.repair)
        );
    }

    static Map<String, Object> drill(List<Fact> facts, String metric, String dim, String value, int page, int size) {
        List<Fact> list = facts.stream()
            .filter(f -> matches(f, metric, dim, value))
            .sorted(Comparator.comparing((Fact f) -> f.ticket().getCreateTime(),
                Comparator.nullsLast(Comparator.reverseOrder())))
            .toList();
        int from = (int) Math.min((long) (page - 1) * size, list.size());
        int to = Math.min(from + size, list.size());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Fact f : list.subList(from, to)) {
            Ticket t = f.ticket();
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ticketNo", text(t.getTicketNo()));
            r.put("title", text(first(first(t.getTitle(), t.getCallReason()), f.topic())));
            r.put("bizCategory", f.category());
            r.put("bizTopic", f.topic());
            r.put("district", f.district());
            r.put("dept", f.formal() ? f.dept() : "-");
            r.put("status", f.terminated() ? "已终止" : f.finished() ? "已办结" : "在办");
            r.put("createTime", t.getCreateTime() == null ? "" : new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(t.getCreateTime()));
            rows.add(r);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", list.size());
        result.put("pageNum", page);
        result.put("pageSize", size);
        result.put("rows", rows);
        result.put("drillable", true);
        return result;
    }

    // ---------- sheets ----------

    static List<Map<String, Object>> sections(List<Fact> facts, List<String> districts) {
        List<Fact> formal = facts.stream().filter(Fact::formal).toList();
        return List.of(overviewSheet(facts), deptRateSheet(formal), deptExtraRateSheet(formal),
            consultSheet(facts), categorySheet(facts), topicSheet(facts),
            districtSheet(formal, districts), deptVolumeSheet(formal));
    }

    /** 比率定义；lowerIsBetter 表示越低越好，drill 为查看明细时筛选的工单 */
    record Rate(String key, String group, String name, String formula, boolean lowerIsBetter,
                ToLongFunction<Agg> part, ToLongFunction<Agg> base, Predicate<Fact> drill) {
        String of(Agg a) { return pct(part.applyAsLong(a), base.applyAsLong(a)); }
    }

    private static final Predicate<Fact> DONE = Fact::finished;

    static final List<Rate> DEPT_RATES = List.of(
        new Rate("ontimeRate", "核心指标", "及时率", "及时进场 ÷ 处理量", false, a -> a.ontime, a -> a.total, Fact::ontime),
        new Rate("satRate", "核心指标", "满意率", "满意（含基本满意）÷ 已评价", false, a -> a.satisfied, a -> a.evaluated, f -> f.sat() == Sat.SATISFIED),
        new Rate("finishRate", "核心指标", "办结率", "已办结 ÷ 处理量", false, a -> a.finished, a -> a.total, DONE),
        new Rate("repairRate", "核心指标", "抢修率", "抢修完成 ÷ 报修类工单", false, a -> a.repaired, a -> a.repair, Fact::repaired),
        new Rate("signRate", "办理进度", "签收率", "已签收 ÷ 处理量", false, a -> a.signed, a -> a.total, f -> f.extra().signed()),
        new Rate("handleRate", "办理进度", "处理完成率", "已处理完毕及以上 ÷ 处理量", false, a -> a.handled, a -> a.total, f -> f.extra().handled()),
        new Rate("openRate", "办理进度", "在办率", "在办 ÷ 处理量", true, Agg::open, a -> a.total, f -> !f.finished() && !f.terminated()),
        new Rate("terminateRate", "办理进度", "终止率", "已终止 ÷ 处理量", true, a -> a.terminated, a -> a.total, Fact::terminated),
        new Rate("arriveRate", "办理时效", "到场及时率", "及时进场 ÷ 已判定进场时效（不含无需进场）", false, a -> a.ontime, a -> a.ontime + a.late, Fact::ontime),
        new Rate("overtimeRate", "办理时效", "超时率", "超时办结 ÷ 已办结", true, a -> a.overtimeDone, a -> a.finished, f -> f.finished() && f.overtime()),
        new Rate("inTimeRate", "办理时效", "按期办结率", "未超时办结 ÷ 已办结", false, a -> a.finished - a.overtimeDone, a -> a.finished, f -> f.finished() && !f.overtime()),
        new Rate("passRate", "办理质量", "合格率", "合格工单 ÷ 已办结", false, a -> a.finished - a.unqualified, a -> a.finished, f -> f.finished() && !f.extra().unqualified()),
        new Rate("accuracyRate", "办理质量", "准确率", "无误判工单 ÷ 已办结", false, a -> a.finished - a.misjudged, a -> a.finished, f -> f.finished() && !f.extra().misjudged()),
        new Rate("onceRate", "办理质量", "一次办结率", "未重发办结 ÷ 已办结", false, a -> a.onceDone, a -> a.finished, f -> f.finished() && !f.extra().resent()),
        new Rate("urgeRate", "办理质量", "催办率", "被催办 ÷ 处理量", true, a -> a.urged, a -> a.total, f -> f.extra().urged()),
        new Rate("resendRate", "办理质量", "重发率", "被重发 ÷ 处理量", true, a -> a.resent, a -> a.total, f -> f.extra().resent()),
        new Rate("secondRate", "办理质量", "二次流转率", "被催办或重发 ÷ 处理量", true, a -> a.secondFlow, a -> a.total, f -> !f.secondFlow().isEmpty()),
        new Rate("visitRate", "回访评价", "回访率", "发起回访 ÷ 处理量", false, a -> a.visit, a -> a.total, f -> f.extra().visit()),
        new Rate("visitDoneRate", "回访评价", "回访成功率", "回访完成 ÷ 发起回访", false, a -> a.visitDone, a -> a.visit, f -> f.extra().visitDone()),
        new Rate("evalRate", "回访评价", "评价率", "已评价 ÷ 已办结", false, a -> a.evaluatedDone, a -> a.finished, f -> f.finished() && f.sat() != Sat.NONE),
        new Rate("unsatRate", "回访评价", "不满意率", "不满意 ÷ 已评价", true, a -> a.evaluated - a.satisfied, a -> a.evaluated, f -> f.sat() == Sat.UNSATISFIED)
    );

    /** 以全部工单为范围的比率 */
    static final List<Rate> ALL_RATES = List.of(
        new Rate("directRate", "受理结构", "直接办结率", "未转部门办理 ÷ 全部工单", false, a -> a.simple, a -> a.total, f -> !f.formal()),
        new Rate("transferRate", "受理结构", "转办率", "转部门办理 ÷ 全部工单", true, a -> a.formal, a -> a.total, Fact::formal),
        new Rate("aiRate", "受理结构", "智能体受理率", "智能体受理 ÷ 全部工单", false, a -> a.ai, a -> a.total, Fact::ai),
        new Rate("complainRate", "受理结构", "投诉率", "投诉类工单 ÷ 全部工单", true, a -> a.complain, a -> a.total, f -> f.category().contains("投诉")),
        new Rate("faultRate", "受理结构", "报修率", "报修类工单 ÷ 全部工单", true, a -> a.repair, a -> a.total, Fact::repair)
    );

    static Map<String, Object> overviewSheet(List<Fact> facts) {
        List<Map<String, Object>> rows = new ArrayList<>();
        Agg dept = agg(facts, Fact::formal);
        Agg all = agg(facts, f -> true);
        DEPT_RATES.forEach(r -> rows.add(overviewRow(r, dept)));
        ALL_RATES.forEach(r -> rows.add(overviewRow(r, all)));
        return sheet("overview", "指标总览", "formal", List.of(
            col("group", "指标分类", 100), col("name", "指标", 120), col("valueRate", "数值", 90),
            col("part", "分子", 80), col("base", "分母", 80), col("formula", "计算口径", 300)
        ), rows, "受理结构类指标按全部工单统计，其余按交办部门的正式工单统计。点击指标查看计入分子的工单。");
    }

    private static Map<String, Object> overviewRow(Rate r, Agg a) {
        Map<String, Object> row = row("group", r.group(), "normal");
        row.put("name", r.name());
        row.put("valueRate", r.of(a));
        row.put("part", r.part().applyAsLong(a));
        row.put("base", r.base().applyAsLong(a));
        row.put("formula", r.formula());
        row.put("lowerIsBetter", r.lowerIsBetter());
        row.put("total", r.part().applyAsLong(a));
        row.put("drillDim", "rate");
        row.put("drillValue", r.key());
        return row;
    }

    static Map<String, Object> deptExtraRateSheet(List<Fact> formal) {
        List<Rate> rates = DEPT_RATES.subList(4, DEPT_RATES.size());
        List<Map<String, Object>> cols = new ArrayList<>(List.of(col("dept", "部门", 140), col("total", "处理量", 80)));
        rates.forEach(r -> cols.add(col(r.key(), r.name(), 95)));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var e : byCount(group(formal, Fact::dept))) {
            Map<String, Object> r = extraRow(e.getKey(), e.getValue(), rates, "normal");
            r.put("drillDim", "dept");
            r.put("drillValue", e.getKey());
            rows.add(r);
        }
        if (!rows.isEmpty()) rows.add(extraRow("合计", agg(formal, f -> true), rates, "subtotal"));
        return sheet("moreRates", "部门综合指标", "formal", cols, rows, "各项指标的计算口径见「指标总览」，分母为 0 时显示“—”。");
    }

    private static Map<String, Object> extraRow(String dept, Agg a, List<Rate> rates, String type) {
        Map<String, Object> row = row("dept", dept, type);
        row.put("total", a.total);
        rates.forEach(r -> row.put(r.key(), r.of(a)));
        return row;
    }

    private static Map<String, Agg> group(List<Fact> facts, Function<Fact, String> key) {
        Map<String, Agg> map = new LinkedHashMap<>();
        for (Fact f : facts) {
            map.computeIfAbsent(key.apply(f), k -> new Agg()).add(f);
        }
        return map;
    }

    private static List<Map.Entry<String, Agg>> byCount(Map<String, Agg> map) {
        return map.entrySet().stream()
            .sorted(Comparator.<Map.Entry<String, Agg>>comparingLong(e -> -e.getValue().total)
                .thenComparing(Map.Entry::getKey))
            .toList();
    }

    private static int order(String c) {
        int i = CATEGORY_ORDER.indexOf(c);
        if (i >= 0) return i;
        return UNKNOWN.equals(c) ? 99 : 10;
    }

    private static Comparator<String> categoryComparator() {
        return Comparator.<String>comparingInt(WaterTicketStats::order).thenComparing(Comparator.naturalOrder());
    }

    static Map<String, Object> consultSheet(List<Fact> facts) {
        List<Fact> list = facts.stream().filter(Fact::consult).toList();
        Agg all = agg(list, f -> true);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var e : byCount(group(list, Fact::topic))) {
            Map<String, Object> r = consultRow(e.getKey(), e.getValue(), all.total, "normal");
            r.put("drillDim", "topic");
            r.put("drillValue", e.getKey());
            rows.add(r);
        }
        if (!rows.isEmpty()) rows.add(consultRow("合计", all, all.total, "subtotal"));
        Map<String, Object> sheet = sheet("consult", "咨询类工单统计", "consult", List.of(
            col("topic", "咨询主题", 150), col("total", "工单量", 80), col("share", "占咨询类比例", 110),
            col("simple", "直接办结", 90), col("directRate", "直接办结率", 100), col("formal", "转部门办理", 100),
            col("ai", "智能体受理", 100), col("aiRate", "智能体受理率", 110), col("manual", "人工受理", 90)
        ), rows, "咨询类 = 工单类别为咨询的工单，以及未填类别的简易咨询工单（按标题归入咨询主题）。只统计已建工单。");
        sheet.put("facts", List.of(
            Map.of("label", "咨询类工单", "value", all.total + " 件"),
            Map.of("label", "占全部工单", "value", pct(all.total, facts.size())),
            Map.of("label", "直接办结率", "value", pct(all.simple, all.total)),
            Map.of("label", "转办率", "value", pct(all.formal, all.total)),
            Map.of("label", "智能体受理率", "value", pct(all.ai, all.total))
        ));
        sheet.put("chart", chart("pie", List.of("total"), List.of("咨询工单")));
        return sheet;
    }

    private static Map<String, Object> consultRow(String topic, Agg a, long all, String type) {
        Map<String, Object> r = row("topic", topic, type);
        r.put("total", a.total);
        r.put("share", pct(a.total, all));
        r.put("simple", a.simple);
        r.put("directRate", pct(a.simple, a.total));
        r.put("formal", a.formal);
        r.put("ai", a.ai);
        r.put("aiRate", pct(a.ai, a.total));
        r.put("manual", a.total - a.ai);
        return r;
    }

    static Map<String, Object> categorySheet(List<Fact> facts) {
        Map<String, Agg> map = new TreeMap<>(categoryComparator());
        CATEGORY_ORDER.forEach(c -> map.put(c, new Agg()));
        facts.forEach(f -> map.computeIfAbsent(f.category(), k -> new Agg()).add(f));
        List<Map<String, Object>> rows = new ArrayList<>();
        map.forEach((c, a) -> {
            Map<String, Object> r = categoryRow(c, a, facts.size(), "normal");
            r.put("drillDim", "category");
            r.put("drillValue", c);
            rows.add(r);
        });
        rows.add(categoryRow("合计", agg(facts, f -> true), facts.size(), "subtotal"));
        Map<String, Object> sheet = sheet("category", "工单类别统计", "all", List.of(
            col("category", "工单类别", 120), col("total", "工单量", 80), col("share", "占比", 80),
            col("simple", "简易工单", 90), col("formal", "正式工单", 90), col("transferRate", "转办率", 80),
            col("finished", "已完成", 80), col("finishRate", "完成率", 80), col("satRate", "满意率", 80)
        ), rows, "");
        sheet.put("chart", chart("pie", List.of("total"), List.of("工单量")));
        return sheet;
    }

    private static Map<String, Object> categoryRow(String c, Agg a, long all, String type) {
        Map<String, Object> r = row("category", c, type);
        r.put("total", a.total);
        r.put("share", pct(a.total, all));
        r.put("simple", a.simple);
        r.put("formal", a.formal);
        r.put("transferRate", pct(a.formal, a.total));
        r.put("finished", a.finished);
        r.put("finishRate", pct(a.finished, a.total));
        r.put("satRate", pct(a.satisfied, a.evaluated));
        return r;
    }

    static Map<String, Object> topicSheet(List<Fact> facts) {
        Map<String, List<Fact>> byCat = new TreeMap<>(categoryComparator());
        facts.forEach(f -> byCat.computeIfAbsent(f.category(), k -> new ArrayList<>()).add(f));
        List<Map<String, Object>> rows = new ArrayList<>();
        byCat.forEach((c, list) -> {
            for (var e : byCount(group(list, Fact::topic))) {
                Agg a = e.getValue();
                Map<String, Object> r = row("category", c, "normal");
                r.put("topic", e.getKey());
                r.put("total", a.total);
                r.put("catShare", pct(a.total, list.size()));
                r.put("share", pct(a.total, facts.size()));
                r.put("finished", a.finished);
                r.put("finishRate", pct(a.finished, a.total));
                r.put("drillDim", "cattopic");
                r.put("drillValue", c + "||" + e.getKey());
                rows.add(r);
            }
        });
        return sheet("topic", "工单主题统计", "all", List.of(
            col("category", "工单类别", 120), col("topic", "工单主题", 180), col("total", "工单量", 80),
            col("catShare", "占本类比例", 100), col("share", "占总工单比例", 110),
            col("finished", "已完成", 80), col("finishRate", "完成率", 80)
        ), rows, "");
    }

    static Map<String, Object> districtSheet(List<Fact> formal, List<String> districts) {
        Map<String, Agg> map = new LinkedHashMap<>();
        districts.forEach(d -> map.put(d, new Agg()));
        formal.forEach(f -> map.computeIfAbsent(f.district(), k -> new Agg()).add(f));
        List<Map<String, Object>> rows = new ArrayList<>();
        map.forEach((d, a) -> {
            Map<String, Object> r = districtRow(d, a, "normal");
            r.put("drillDim", "district");
            r.put("drillValue", d);
            rows.add(r);
        });
        rows.add(districtRow("合计", agg(formal, f -> true), "subtotal"));
        Map<String, Object> sheet = sheet("district", "区域工单完成率", "formal", List.of(
            col("district", "区域", 120), col("total", "交办工单", 90), col("finished", "已完成", 80),
            col("open", "在办", 80), col("terminated", "已终止", 80), col("finishRate", "完成率", 140),
            col("ontimeRate", "及时率", 85), col("overtimeRate", "超时率", 85),
            col("satRate", "满意率", 85), col("repairRate", "抢修率", 85)
        ), rows, "完成率 = 已完成工单 ÷ 交办工单；只统计正式交办工单，含管网二级和内部办理。");
        sheet.put("chart", chart("rate", List.of("finishRate"), List.of("完成率")));
        return sheet;
    }

    private static Map<String, Object> districtRow(String d, Agg a, String type) {
        Map<String, Object> r = row("district", d, type);
        r.put("total", a.total);
        r.put("finished", a.finished);
        r.put("open", a.open());
        r.put("terminated", a.terminated);
        r.put("finishRate", pct(a.finished, a.total));
        r.put("ontimeRate", pct(a.ontime, a.total));
        r.put("overtimeRate", pct(a.overtimeDone, a.finished));
        r.put("satRate", pct(a.satisfied, a.evaluated));
        r.put("repairRate", pct(a.repaired, a.repair));
        return r;
    }

    static Map<String, Object> deptVolumeSheet(List<Fact> formal) {
        Agg all = agg(formal, f -> true);
        Set<String> cats = new TreeSet<>(categoryComparator());
        cats.addAll(CATEGORY_ORDER);
        cats.addAll(all.byCategory.keySet());
        List<String> catList = new ArrayList<>(cats);
        List<Map<String, Object>> cols = new ArrayList<>();
        cols.add(col("dept", "部门", 140));
        cols.add(col("total", "工单处理量", 100));
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < catList.size(); i++) {
            keys.add("cat" + i);
            cols.add(col("cat" + i, catList.get(i), 90));
        }
        cols.add(col("finished", "已办结", 80));
        cols.add(col("open", "在办", 80));
        cols.add(col("terminated", "已终止", 80));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var e : byCount(group(formal, Fact::dept))) {
            Map<String, Object> r = volumeRow(e.getKey(), e.getValue(), catList, "normal");
            r.put("drillDim", "dept");
            r.put("drillValue", e.getKey());
            rows.add(r);
        }
        if (!rows.isEmpty()) rows.add(volumeRow("合计", all, catList, "subtotal"));
        Map<String, Object> sheet = sheet("dept", "各部门工单处理量", "formal", cols, rows,
            "工单处理量 = 统计期内交办给该部门的正式工单数，按工单类别拆分。");
        sheet.put("chart", chart("stack", keys, catList));
        return sheet;
    }

    private static Map<String, Object> volumeRow(String dept, Agg a, List<String> cats, String type) {
        Map<String, Object> r = row("dept", dept, type);
        r.put("total", a.total);
        for (int i = 0; i < cats.size(); i++) {
            r.put("cat" + i, a.byCategory.getOrDefault(cats.get(i), 0L));
        }
        r.put("finished", a.finished);
        r.put("open", a.open());
        r.put("terminated", a.terminated);
        return r;
    }

    static Map<String, Object> deptRateSheet(List<Fact> formal) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var e : byCount(group(formal, Fact::dept))) {
            Map<String, Object> r = rateRow(e.getKey(), e.getValue(), "normal");
            r.put("drillDim", "dept");
            r.put("drillValue", e.getKey());
            rows.add(r);
        }
        if (!rows.isEmpty()) rows.add(rateRow("合计", agg(formal, f -> true), "subtotal"));
        Map<String, Object> sheet = sheet("rates", "部门工单指标", "formal", List.of(
            col("dept", "部门", 140), col("total", "处理量", 80),
            col("ontime", "及时进场", 85), col("ontimeRate", "及时率", 85),
            col("evaluated", "已评价", 80), col("satRate", "满意率", 85),
            col("finished", "已办结", 80), col("finishRate", "办结率", 85),
            col("repair", "报修工单", 85), col("repaired", "抢修完成", 85), col("repairRate", "抢修率", 85)
        ), rows, "及时率 = 及时进场 ÷ 处理量；满意率 = 满意（含基本满意）÷ 已评价；办结率 = 已办结 ÷ 处理量；"
            + "抢修率 = 抢修完成（已处理完毕、已上报或已办结）÷ 报修类工单。分母为 0 时显示“—”。");
        sheet.put("chart", chart("rate", List.of("ontimeRate", "satRate", "finishRate", "repairRate"),
            List.of("及时率", "满意率", "办结率", "抢修率")));
        return sheet;
    }

    private static Map<String, Object> rateRow(String dept, Agg a, String type) {
        Map<String, Object> r = row("dept", dept, type);
        r.put("total", a.total);
        r.put("ontime", a.ontime);
        r.put("ontimeRate", pct(a.ontime, a.total));
        r.put("evaluated", a.evaluated);
        r.put("satRate", pct(a.satisfied, a.evaluated));
        r.put("finished", a.finished);
        r.put("finishRate", pct(a.finished, a.total));
        r.put("repair", a.repair);
        r.put("repaired", a.repaired);
        r.put("repairRate", pct(a.repaired, a.repair));
        return r;
    }

    static Map<String, Object> slaSheet(List<Fact> facts) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var e : byCount(group(facts, Fact::dept))) {
            Agg a = e.getValue();
            Map<String, Object> r = row("dept", e.getKey(), "normal");
            r.put("assign", a.total);
            r.put("ontime", a.ontime);
            r.put("ontimeRate", a.ontimeRate() + "%");
            r.put("overtime", a.overtime);
            r.put("overtimeRate", pct(a.overtimeDone, a.finished));
            r.put("finish", a.finished);
            r.put("finishRate", a.finishRate() + "%");
            r.put("satRate", pct(a.satisfied, a.evaluated));
            r.put("repairRate", pct(a.repaired, a.repair));
            r.put("secondFlow", a.secondFlow);
            r.put("visit", a.visit);
            r.put("visitDoneRate", rate(a.visitDone, a.visit) + "%");
            rows.add(r);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", "处置时效与回访报表");
        m.put("columns", List.of(
            col("dept", "处置单位", 140), col("assign", "交办量", 80), col("ontime", "及时入场", 90),
            col("ontimeRate", "及时率", 80), col("overtime", "超时", 80), col("overtimeRate", "超时率", 80), col("finish", "办结", 80),
            col("finishRate", "办结率", 80), col("satRate", "满意率", 80), col("repairRate", "抢修率", 80),
            col("secondFlow", "二次流转", 90), col("visit", "回访量", 80), col("visitDoneRate", "回访成功率", 100)));
        m.put("rows", rows);
        m.put("note", "二次流转≈催办/重发；抢修率=抢修完成/报修类工单");
        return m;
    }

    static boolean matches(Fact f, String metric, String dim, String value) {
        if ("rate".equals(dim)) {
            for (Rate r : DEPT_RATES) if (r.key().equals(value)) return f.formal() && r.drill().test(f);
            return ALL_RATES.stream().anyMatch(r -> r.key().equals(value) && r.drill().test(f));
        }
        boolean m = switch (text(metric)) {
            case "consult", "wsConsult" -> f.consult();
            case "wsOther" -> !f.consult();
            case "formal", "wsHandled", "wsFinishRate" -> f.formal();
            case "wsOntimeRate" -> f.formal() && f.ontime();
            case "wsSatRate" -> f.formal() && f.sat() != Sat.NONE;
            case "wsRepairRate" -> f.formal() && f.repair();
            default -> true;
        };
        if (!m || !StringUtils.hasText(dim) || !StringUtils.hasText(value)) return m;
        return switch (dim) {
            case "category" -> value.equals(f.category());
            case "topic" -> value.equals(f.topic());
            case "cattopic" -> value.equals(f.category() + "||" + f.topic());
            case "district" -> value.equals(f.district());
            case "dept" -> value.equals(f.dept());
            default -> true;
        };
    }

    static String summary(String period, List<Fact> facts) {
        if (facts.isEmpty()) return period + "：暂无工单。";
        Agg c = agg(facts, Fact::consult);
        List<Fact> formal = facts.stream().filter(Fact::formal).toList();
        Agg a = agg(formal, f -> true);
        StringBuilder sb = new StringBuilder(period).append("：共受理工单 ").append(facts.size())
            .append(" 件，其中咨询类 ").append(c.total).append(" 件（占 ").append(pct(c.total, facts.size())).append("）");
        top(group(facts.stream().filter(f -> !f.consult() && !NO_TOPIC.equals(f.topic())).toList(), Fact::topic))
            .ifPresent(e -> sb.append("；办理类热点为").append(e.getKey()).append(" ").append(e.getValue().total).append(" 件"));
        sb.append("。");
        if (a.total > 0) {
            sb.append("交办部门 ").append(a.total).append(" 件，已办结 ").append(a.finished)
                .append(" 件，在办 ").append(a.open()).append(" 件；及时率 ").append(pct(a.ontime, a.total))
                .append("，满意率 ").append(pct(a.satisfied, a.evaluated))
                .append("，办结率 ").append(pct(a.finished, a.total))
                .append("，抢修率 ").append(pct(a.repaired, a.repair)).append("。");
            top(group(formal, Fact::dept)).ifPresent(e -> sb.append("处理量最多的部门为").append(e.getKey())
                .append("（").append(e.getValue().total).append(" 件）"));
            top(group(formal, Fact::district)).ifPresent(e -> sb.append("，工单最多的区域为").append(e.getKey())
                .append("（").append(e.getValue().total).append(" 件）。"));
        }
        return sb.toString();
    }

    private static Optional<Map.Entry<String, Agg>> top(Map<String, Agg> map) {
        return byCount(map).stream().findFirst();
    }

    static double rate(long part, long total) {
        return total <= 0 ? 0 : Math.round(part * 1000.0 / total) / 10.0;
    }

    static String pct(long part, long total) {
        return total <= 0 ? NONE : rate(part, total) + "%";
    }

    private static Map<String, Object> sheet(String key, String title, String metric, List<Map<String, Object>> cols,
                                             List<Map<String, Object>> rows, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("title", title);
        m.put("metric", metric);
        m.put("columns", cols);
        m.put("rows", rows);
        m.put("note", note);
        return m;
    }

    private static Map<String, Object> chart(String type, List<String> keys, List<String> names) {
        return Map.of("type", type, "keys", keys, "names", names);
    }

    private static Map<String, Object> col(String prop, String label, int width) {
        return Map.of("prop", prop, "label", label, "width", width);
    }

    private static Map<String, Object> row(String dim, String value, String type) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put(dim, value);
        r.put("rowType", type);
        return r;
    }

    private static String first(String a, String b) {
        return StringUtils.hasText(a) ? a.trim() : b;
    }

    private static String text(String v) {
        return v == null ? "" : v.trim();
    }
}
