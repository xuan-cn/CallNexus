package org.dromara.customer.ticket.service;

import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.file.FileUtils;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.domain.response.TicketResponse;
import org.dromara.customer.ticket.support.TicketHandlePaths;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.service.WaterDistrictCatalog;
import org.dromara.customer.water.service.WaterIntegrationService;
import org.dromara.system.domain.vo.SysOssVo;
import org.dromara.system.service.ISysOssService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLConnection;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 工单 PDF 导出：表格带框版式，对齐客户二级工单模版。
 */
@Service
@RequiredArgsConstructor
public class TicketPdfExportService {

    private static final float MARGIN = 26f;
    private static final float FONT_SIZE = 9f;
    private static final float TITLE_SIZE = 11f;
    private static final float PAD_X = 5f;
    private static final float PAD_Y = 5f;
    private static final float ROW_H = 22f;
    private static final float SECTION_W = 48f;
    private static final Color BORDER = new Color(0xC5, 0xCB, 0xD3);
    private static final Color SECTION_BG = new Color(0xF5, 0xF7, 0xFA);
    private static final Color HEADER_BG = new Color(0xEE, 0xF2, 0xF7);
    private static final Color STEP_DONE = new Color(0x3D, 0xA7, 0x5A);
    private static final Color STEP_IDLE = new Color(0xC5, 0xCD, 0xD8);
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TicketApplicationService ticketApplicationService;
    private final WaterIntegrationService waterIntegrationService;
    private final WaterDistrictCatalog districtCatalog;
    private final ObjectProvider<ISysOssService> ossServiceProvider;

    public void exportPdf(Long ticketId, HttpServletResponse response) {
        TicketResponse ticket = ticketApplicationService.get(ticketId);
        if (ticket == null || ticket.getId() == null) {
            throw new ServiceException("工单不存在");
        }
        WaterDtos.DispatchStatusView dispatch = null;
        try {
            if (StringUtils.hasText(ticket.getTicketNo())) {
                dispatch = waterIntegrationService.getDispatch(ticket.getTicketNo(), ticket.getExternalTicketNo());
            }
        } catch (Exception ignored) {
            // ignore
        }

        String fileName = "ticket-" + safe(ticket.getTicketNo(), String.valueOf(ticketId)) + ".pdf";
        byte[] pdfBytes;
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            PDFont font = loadChineseFont(document);
            PageCtx ctx = new PageCtx(document, font);
            ctx.openPage();
            ctx.y = drawHeader(ctx, ticket, dispatch);
            // 客户模版四段：来电信息 / 工单内容 / 办理内容 / 办结内容
            ctx.y = drawSectionTable(ctx, "来电信息", intakeCells(ticket), false);
            ctx.y = drawSectionTable(ctx, "工单内容", contentCells(ticket, dispatch), false);
            if (isFormal(ticket)) {
                if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
                    ctx.y = drawSectionTable(ctx, "办理内容", internalHandleCells(ticket), false);
                    ctx.y = drawAttachmentImages(ctx, ticket);
                    ctx.y = drawSectionTable(ctx, "办结内容", internalCloseCells(ticket), true);
                } else {
                    ctx.y = drawSectionTable(ctx, "办理内容", handleCells(dispatch, ticket), false);
                    ctx.y = drawSectionTable(ctx, "办结内容", closeCells(dispatch), true);
                }
            }
            drawFooter(ctx);
            ctx.closeStream();
            document.save(buffer);
            pdfBytes = buffer.toByteArray();
        } catch (IOException ex) {
            throw new ServiceException("导出工单 PDF 失败：" + ex.getMessage());
        }

        try {
            FileUtils.setAttachmentResponseHeader(response, fileName);
            response.setContentType("application/pdf");
            response.setContentLength(pdfBytes.length);
            try (OutputStream out = response.getOutputStream()) {
                out.write(pdfBytes);
                out.flush();
            }
        } catch (IOException ex) {
            throw new ServiceException("写出工单 PDF 失败：" + ex.getMessage());
        }
    }

    private float drawHeader(PageCtx ctx, TicketResponse ticket, WaterDtos.DispatchStatusView dispatch) throws IOException {
        float pageW = ctx.page.getMediaBox().getWidth();
        float tableW = pageW - MARGIN * 2;
        float yTop = ctx.y;
        float headerH = 50f;
        float yBottom = yTop - headerH;

        ctx.cs.setNonStrokingColor(HEADER_BG);
        ctx.cs.addRect(MARGIN, yBottom, tableW, headerH);
        ctx.cs.fill();
        strokeRect(ctx.cs, MARGIN, yBottom, tableW, headerH);

        // ticket no（模版：工单编号 + 外业工单编号）
        String no = "工单编号：" + safe(ticket.getTicketNo(), "-");
        String external = first(ticket.getExternalTicketNo(),
            dispatch == null ? null : dispatch.getExternalTicketNo());
        if (!"-".equals(external)) {
            no += "        外业工单编号：" + external;
        }
        writeText(ctx, TITLE_SIZE, MARGIN + PAD_X, yTop - 16, no);

        // flow steps
        if (isFormal(ticket)) {
            boolean internal = TicketHandlePaths.isInternal(ticket.getHandlePath());
            String[] steps = internal
                ? TicketHandlePaths.INTERNAL_STEPS.toArray(String[]::new)
                : new String[]{"待签收", "已签收", "派工", "进场", "处理中", "上报", "办结"};
            String dispatchStatus = internal
                ? first(ticket.getCurrentNodeName(), ticket.getDispatchStatus())
                : first(dispatch == null ? null : dispatch.getStatus(), ticket.getDispatchStatus());
            int active = internal ? resolveInternalActiveStep(dispatchStatus) : resolveActiveStep(dispatchStatus);
            if (!internal && active < 0 && !StringUtils.hasText(ticket.getExternalTicketNo())
                && (dispatch == null || !StringUtils.hasText(dispatch.getExternalTicketNo()))) {
                writeText(ctx, FONT_SIZE, MARGIN + 160, yTop - 34, "环节：未推送二级");
            } else {
                float startX = MARGIN + 150;
                float stepW = (tableW - 160) / steps.length;
                float cy = yTop - 20;
                for (int i = 0; i < steps.length; i++) {
                    float cx = startX + stepW * i + stepW / 2f;
                    if (i < steps.length - 1) {
                        float nx = startX + stepW * (i + 1) + stepW / 2f;
                        ctx.cs.setStrokingColor(i < active ? STEP_DONE : STEP_IDLE);
                        ctx.cs.setLineWidth(1.2f);
                        ctx.cs.moveTo(cx + 6, cy);
                        ctx.cs.lineTo(nx - 6, cy);
                        ctx.cs.stroke();
                    }
                    boolean done = active >= 0 && i <= active;
                    boolean current = active >= 0 && i == active;
                    ctx.cs.setNonStrokingColor(done ? STEP_DONE : STEP_IDLE);
                    fillCircle(ctx.cs, cx, cy, current ? 6f : 5f);
                    ctx.cs.setNonStrokingColor(Color.WHITE);
                    fillCircle(ctx.cs, cx, cy, 2.2f);
                    writeText(ctx, internal ? 6.5f : 7.5f, cx - (internal ? 14 : 12), yTop - 40, steps[i]);
                }
            }
        } else {
            writeText(ctx, FONT_SIZE, MARGIN + 160, yTop - 30, "简易/咨询单（不走二级环节）");
        }
        return yBottom - 6;
    }

    private float drawSectionTable(PageCtx ctx, String section, List<CellRow> rows, boolean lastGap) throws IOException {
        if (rows.isEmpty()) {
            return ctx.y;
        }
        float pageW = ctx.page.getMediaBox().getWidth();
        float tableW = pageW - MARGIN * 2;
        float contentW = tableW - SECTION_W;

        float totalH = 0;
        List<Float> heights = new ArrayList<>();
        for (CellRow row : rows) {
            float h = measureRowHeight(ctx.font, row, contentW);
            heights.add(h);
            totalH += h;
        }
        // 竖排标题需要足够高度，避免「工单内容/办理/办结」字体重叠挤在一起
        String sectionSafe = encodeSafe(ctx.font, section == null ? "" : section);
        float minLabelH = Math.max(ROW_H, sectionSafe.length() * (FONT_SIZE + 3f) + 12f);
        if (totalH < minLabelH && !heights.isEmpty()) {
            float extra = minLabelH - totalH;
            int last = heights.size() - 1;
            heights.set(last, heights.get(last) + extra);
            totalH = minLabelH;
        }
        ensureSpace(ctx, totalH + 4);

        float yTop = ctx.y;
        float y = yTop;
        // 左侧分区竖栏（浅灰底 + 竖排标题）
        ctx.cs.setNonStrokingColor(SECTION_BG);
        ctx.cs.addRect(MARGIN, yTop - totalH, SECTION_W, totalH);
        ctx.cs.fill();
        strokeRect(ctx.cs, MARGIN, yTop - totalH, SECTION_W, totalH);
        writeCenteredVertical(ctx, section, MARGIN, yTop - totalH, SECTION_W, totalH);

        for (int i = 0; i < rows.size(); i++) {
            float h = heights.get(i);
            float rowBottom = y - h;
            drawDataRow(ctx, rows.get(i), MARGIN + SECTION_W, rowBottom, contentW, h);
            y = rowBottom;
        }
        strokeRect(ctx.cs, MARGIN + SECTION_W, yTop - totalH, contentW, totalH);
        // 段与段紧挨，整页像一张大表
        return yTop - totalH - (lastGap ? 8 : 0);
    }

    private void drawDataRow(PageCtx ctx, CellRow row, float x, float yBottom, float width, float height) throws IOException {
        float[] ratios = row.ratios;
        float cursor = x;
        for (int i = 0; i < row.cells.length; i++) {
            float w = width * ratios[i];
            boolean label = row.labelFlags != null && i < row.labelFlags.length && row.labelFlags[i];
            if (label) {
                ctx.cs.setNonStrokingColor(SECTION_BG);
                ctx.cs.addRect(cursor, yBottom, w, height);
                ctx.cs.fill();
            }
            strokeRect(ctx.cs, cursor, yBottom, w, height);
            String text = encodeSafe(ctx.font, sanitize(row.cells[i]));
            boolean isLabel = label;
            boolean wrapCell = !isLabel && (row.wideValue || text.length() > 22);
            if (wrapCell) {
                writeWrappedInBox(ctx, text, cursor + PAD_X, yBottom, w - PAD_X * 2, height);
            } else {
                float textY = yBottom + (height - FONT_SIZE) / 2f + 1.5f;
                writeText(ctx, FONT_SIZE, cursor + PAD_X, textY,
                    trimToWidth(ctx.font, FONT_SIZE, text, w - PAD_X * 2));
            }
            cursor += w;
        }
    }

    private float measureRowHeight(PDFont font, CellRow row, float contentW) throws IOException {
        float max = ROW_H;
        for (int i = 0; i < row.cells.length; i++) {
            boolean isLabel = row.labelFlags != null && i < row.labelFlags.length && row.labelFlags[i];
            String cell = row.cells[i] == null ? "" : row.cells[i];
            if (isLabel) {
                continue;
            }
            if (!row.wideValue && cell.length() <= 22) {
                continue;
            }
            float cellW = Math.max(20f, contentW * row.ratios[i] - PAD_X * 2);
            List<String> lines = wrap(font, FONT_SIZE, cell, cellW);
            max = Math.max(max, lines.size() * (FONT_SIZE + 3) + PAD_Y * 2);
        }
        return max;
    }

    private void writeWrappedInBox(PageCtx ctx, String text, float x, float yBottom, float maxW, float height) throws IOException {
        List<String> lines = wrap(ctx.font, FONT_SIZE, text, maxW);
        float y = yBottom + height - FONT_SIZE - PAD_Y;
        for (String line : lines) {
            writeText(ctx, FONT_SIZE, x, y, line);
            y -= FONT_SIZE + 3;
            if (y < yBottom + 2) {
                break;
            }
        }
    }

    private void writeCenteredVertical(PageCtx ctx, String text, float x, float yBottom, float w, float h) throws IOException {
        String safe = encodeSafe(ctx.font, text);
        if (!StringUtils.hasText(safe)) {
            return;
        }
        int n = safe.length();
        // 字距随分区高度自适应，且严格落在本区框内，不溢出叠到上下分区
        float pad = 4f;
        float avail = Math.max(FONT_SIZE, h - pad * 2);
        float charH = Math.min(FONT_SIZE + 3f, avail / n);
        float fontSize = Math.min(FONT_SIZE, Math.max(7.5f, charH - 1.5f));
        float total = n * charH;
        float startY = yBottom + (h + total) / 2f - fontSize;
        float minY = yBottom + pad;
        float maxY = yBottom + h - pad - fontSize;
        if (startY > maxY) {
            startY = maxY;
        }
        float cx = x + (w - fontSize) / 2f;
        for (int i = 0; i < n; i++) {
            float y = startY - i * charH;
            if (y < minY - 0.5f || y > maxY + 0.5f) {
                continue;
            }
            writeText(ctx, fontSize, cx, y, String.valueOf(safe.charAt(i)));
        }
    }

    private void drawFooter(PageCtx ctx) throws IOException {
        ensureSpace(ctx, 42);
        writeText(ctx, 7.5f, MARGIN, ctx.y - 10, encodeSafe(ctx.font, "*号为必填项"));
        writeWrappedInBox(ctx,
            encodeSafe(ctx.font, "虚线框内容可根据实际发生情况进行录入；每次节点都需要有系统自动生成时间；"
                + "进场：由发单时间与系统时间自动生成实际进场时间1小时为节点自动判定；"
                + "超时：按进场时间减派单时间计算，超过1小时记为超时；是否与工时关联待定"),
            MARGIN, ctx.y - 40, ctx.page.getMediaBox().getWidth() - MARGIN * 2, 28);
        ctx.y -= 44;
    }

    private void ensureSpace(PageCtx ctx, float need) throws IOException {
        if (ctx.y - need < MARGIN + 20) {
            ctx.closeStream();
            ctx.openPage();
        }
    }

    // ---- cell builders (模版风格：标签与值分格) ----

    private List<CellRow> intakeCells(TicketResponse ticket) {
        Map<String, Object> form = ticket.getFormData() == null ? Map.of() : ticket.getFormData();
        List<CellRow> rows = new ArrayList<>();
        rows.add(CellRow.quad(
            "工单来源", labelTicketSource(ticket, form),
            "来电号码", safe(ticket.getCallerNumber(), "-"),
            "来电时间", formatTime(ticket.getCreateTime()),
            "户号", first(ticket.getAccountNo(), form, "accountNo")));
        rows.add(CellRow.triple(
            "联系人", first(null, form, "contactName", "customerName"),
            "联系电话", first(ticket.getCallerNumber(), form, "contactPhone", "phone"),
            "地址", first(null, form, "address", "contactAddress")));
        rows.add(CellRow.triple(
            "区域", labelDistrict(first(ticket.getDistrict(), form, "district", "region")),
            "工单类型", first(ticket.getBizCategoryLabel(), ticket.getBizCategory(), form, "bizCategory"),
            "业务主题", first(ticket.getBizTopicLabel(), ticket.getBizTopic(), form, "bizTopic")));
        rows.add(CellRow.full("问题描述", first(ticket.getCallReason(), form, "callReason", "issueDescription")));
        return rows;
    }

    private List<CellRow> contentCells(TicketResponse ticket, WaterDtos.DispatchStatusView dispatch) {
        List<CellRow> rows = new ArrayList<>();
        rows.add(CellRow.triple(
            "发单时间", formatTime(ticket.getCreateTime()),
            "发单人", "-",
            "发送部门", safe(ticket.getAssignDeptName(), safe(ticket.getSuggestedDeptName(), "-"))));
        rows.add(CellRow.pair(
            "紧急程度", safe(ticket.getUrgencyName(), "普通"),
            "当前状态", labelCurrentStatus(ticket, dispatch)));
        return rows;
    }

    /** 办理内容：未签收 → 跟进 → 签收/派工 → 进场 → 上报（对齐客户 PDF 字段名） */
    private List<CellRow> handleCells(WaterDtos.DispatchStatusView d, TicketResponse ticket) {
        List<CellRow> rows = new ArrayList<>();
        if (d == null) {
            rows.add(CellRow.full("说明", "尚未推送二级或暂无回写"));
            return rows;
        }
        String dept = first(d.getPendingSignDept(), first(d.getSignDept(), d.getAssignDept()));
        if ("-".equals(dept)) {
            dept = safe(ticket.getAssignDeptName(), safe(ticket.getSuggestedDeptName(), "-"));
        }
        rows.add(CellRow.banner("【1】" + ("-".equals(dept) ? "办理部门" : dept)));
        rows.add(CellRow.full("未签收(部门)", safe(d.getPendingSignDept(), safe(d.getSignDept(), dept))));

        rows.add(CellRow.followHeader());
        if (d.getFollowUps() != null && !d.getFollowUps().isEmpty()) {
            for (WaterDtos.DispatchFollowUpItem item : d.getFollowUps()) {
                rows.add(CellRow.follow(
                    "跟进",
                    safe(item.getContent(), "-"),
                    safe(item.getOperatedAt(), "-"),
                    safe(item.getAttachments(), "-")));
            }
        } else {
            rows.add(CellRow.follow("跟进", "-", "-", "-"));
        }

        rows.add(CellRow.triple(
            "签收(部门)", safe(d.getSignDept(), "-"),
            "签收人", safe(d.getSignPerson(), "-"),
            "签收时间", safe(d.getSignTime(), "-")));
        rows.add(CellRow.quad(
            "派工(部门)", safe(d.getAssignDept(), safe(d.getSignDept(), "-")),
            "*派工时间", safe(d.getAssignTime(), "-"),
            "责任人", safe(d.getResponsiblePerson(), "-"),
            "*联系电话", safe(d.getResponsiblePhone(), "-")));
        rows.add(CellRow.pair("预计进场时间", safe(d.getExpectedArrivalTime(), "-"),
            "预计进场系统时间", safe(d.getExpectedArrivalSystemTime(), "-")));
        rows.add(CellRow.pair("实际进场时间", safe(d.getActualArrivalTime(), "-"),
            "实际进场时间系统时间", safe(d.getActualArrivalSystemTime(), "-")));
        rows.add(CellRow.full("*事件原因", safe(d.getEventCause(), "-")));
        rows.add(CellRow.full("*处理措施", safe(d.getHandleMeasure(), "-")));
        rows.add(CellRow.full("*处理结果", safe(d.getHandleResult(), "-")));
        rows.add(CellRow.pair(
            "上报时间", safe(d.getReportTime(), "-"),
            "上报人", safe(d.getReporter(), "-")));
        rows.add(CellRow.full("附件", formatAttachments(d.getAttachments())));
        return rows;
    }

    private List<CellRow> closeCells(WaterDtos.DispatchStatusView d) {
        List<CellRow> rows = new ArrayList<>();
        if (d == null) {
            rows.add(CellRow.full("说明", "暂无办结回写"));
            return rows;
        }
        rows.add(CellRow.quad(
            "进场", safe(d.getArrivalOnTime(), "-"),
            "超时", safe(d.getOvertime(), "-"),
            "合格", safe(d.getQualified(), "-"),
            "误判", safe(d.getMisjudged(), "-")));
        rows.add(CellRow.quad(
            "重发", safe(d.getResent(), "-"),
            "终止", safe(d.getTerminated(), "-"),
            "催办", safe(d.getUrged(), "-"),
            "满意", safe(d.getSatisfaction(), "-")));
        rows.add(CellRow.triple(
            "办结时间", safe(d.getCloseTime(), "-"),
            "办结人", safe(d.getCloser(), "-"),
            "责任方", safe(d.getResponsibility(), "-")));
        rows.add(CellRow.full("反馈意见", safe(d.getUserOpinion(), "-")));
        rows.add(CellRow.full("备注", safe(d.getRemark(), "-")));
        return rows;
    }

    /** 内部工单办理内容（对齐二级 PDF 字段） */
    private List<CellRow> internalHandleCells(TicketResponse ticket) {
        List<CellRow> rows = new ArrayList<>();
        String dept = safe(ticket.getAssignDeptName(), safe(ticket.getSuggestedDeptName(), "-"));
        rows.add(CellRow.banner("【1】" + ("-".equals(dept) ? "办理部门" : dept)));
        rows.add(CellRow.full("未签收(部门)", dept));

        rows.add(CellRow.followHeader());
        if (ticket.getInternalFollowUps() != null && !ticket.getInternalFollowUps().isEmpty()) {
            for (TicketResponse.InternalFollowUpItem item : ticket.getInternalFollowUps()) {
                rows.add(CellRow.follow(
                    "跟进",
                    safe(item.getContent(), "-"),
                    safe(item.getOperatedAt(), "-"),
                    formatAttachments(item.getAttachments())));
            }
        } else {
            rows.add(CellRow.follow("跟进", "-", "-", "-"));
        }

        rows.add(CellRow.triple(
            "派单时间", formatTime(ticket.getDispatchAt()),
            "派单人", namePhone(ticket.getDispatchPerson(), ticket.getDispatchPhone()),
            "转办部门", dept));
        rows.add(CellRow.triple(
            "签收(部门)", dept,
            "签收人", namePhone(ticket.getSignPerson(), ticket.getSignPhone()),
            "签收时间", formatTime(ticket.getSignTime())));
        rows.add(CellRow.quad(
            "派工(部门)", dept,
            "*派工时间", formatTime(ticket.getAssignTime()),
            "责任人", namePhone(ticket.getInternalHandlerName(), ticket.getResponsiblePhone()),
            "*联系电话", safe(ticket.getResponsiblePhone(), "-")));
        rows.add(CellRow.pair("预计进场", formatTime(ticket.getExpectedArrivalAt()),
            "预计系统时间", formatTime(ticket.getExpectedArrivalSystemAt())));
        String actualArrival = Boolean.TRUE.equals(ticket.getSkipArrival())
            ? "无需进场"
            : formatTime(ticket.getArrivalAt());
        String actualArrivalSys = Boolean.TRUE.equals(ticket.getSkipArrival())
            ? "-"
            : formatTime(ticket.getActualArrivalSystemAt());
        rows.add(CellRow.triple("实际进场", actualArrival, "进场人",
            namePhone(ticket.getArrivePerson(), ticket.getArrivePhone()),
            "进场及时", safe(ticket.getArrivalOnTime(), "-")));
        rows.add(CellRow.pair("实际系统时间", actualArrivalSys, "进场情况", safe(ticket.getArrivalNote(), "-")));
        rows.add(CellRow.triple(
            "处理中时间", formatTime(ticket.getProcessAt()),
            "处理人", namePhone(ticket.getProcessPerson(), ticket.getProcessPhone()),
            "处理情况", safe(ticket.getHandleResult(), "-")));
        rows.add(CellRow.triple(
            "处理完毕时间", formatTime(ticket.getCompleteAt()),
            "完毕人", namePhone(ticket.getCompletePerson(), ticket.getCompletePhone()),
            "完毕说明", safe(ticket.getCompleteNote(), "-")));
        rows.add(CellRow.full("处理总结", safe(first(ticket.getReportSummary(), ticket.getHandleResult()), "-")));
        rows.add(CellRow.pair("上报时间", formatTime(ticket.getReportTime()),
            "上报人", namePhone(ticket.getReporterName(), ticket.getReportPhone())));
        String attachText = formatAttachments(mergeRawIds(
            mergeRawIds(ticket.getArrivalAttachments(), ticket.getHandleAttachments()),
            ticket.getCompleteAttachments()));
        rows.add(CellRow.full("附件", attachText));
        return rows;
    }

    private static String namePhone(String name, String phone) {
        return org.dromara.customer.ticket.support.InternalTicketStageSupport.namePhone(name, phone);
    }

    private List<CellRow> internalCloseCells(TicketResponse ticket) {
        List<CellRow> rows = new ArrayList<>();
        rows.add(CellRow.quad(
            "进场", safe(ticket.getArrivalOnTime(), "-"),
            "超时", safe(ticket.getOvertimeFlag(), "-"),
            "合格", safe(ticket.getQualifiedFlag(), "-"),
            "误判", safe(ticket.getMisjudgedFlag(), "-")));
        rows.add(CellRow.quad(
            "重发", safe(ticket.getResentFlag(), "-"),
            "终止", safe(ticket.getTerminatedFlag(), "-"),
            "催办", safe(ticket.getUrgedFlag(), "-"),
            "满意", safe(ticket.getCloseSatisfaction(), "-")));
        rows.add(CellRow.triple(
            "办结时间", formatTime(ticket.getClosedAt() != null ? ticket.getClosedAt() : ticket.getResolvedAt()),
            "办结人", namePhone(ticket.getCloserName(), ticket.getCloserPhone()),
            "责任方", safe(ticket.getCloseResponsibility(), "-")));
        rows.add(CellRow.full("反馈意见", safe(ticket.getCloseUserOpinion(), "-")));
        rows.add(CellRow.full("备注", safe(ticket.getCloseRemark(), "-")));
        return rows;
    }

    private static int resolveActiveStep(String status) {
        if (!StringUtils.hasText(status)) {
            return -1;
        }
        if (status.contains("办结")) return 6;
        if (status.contains("上报")) return 5;
        if (status.contains("处理")) return 4;
        if (status.contains("进场")) return 3;
        if (status.contains("派工")) return 2;
        if (status.contains("已签收") || status.contains("签收")) return 1;
        if (status.contains("待签收")) return 0;
        return -1;
    }

    private static int resolveInternalActiveStep(String status) {
        if (!StringUtils.hasText(status)) {
            return 0;
        }
        String node = TicketHandlePaths.normalizeInternalNode(status);
        if (node.contains("办结")) return 8;
        if (node.contains("上报")) return 7;
        if (node.contains("处理完毕") || node.contains("完毕")) return 6;
        if (node.contains("处理")) return 5;
        if (node.contains("进场")) return 4;
        if (node.contains("派工")) return 3;
        if (node.contains("已签收")) return 2;
        if (node.contains("待签收")) return 1;
        if (node.contains("派单")) return 0;
        return 1;
    }

    // ---- drawing helpers ----

    private static void strokeRect(PDPageContentStream cs, float x, float y, float w, float h) throws IOException {
        cs.setStrokingColor(BORDER);
        cs.setLineWidth(0.6f);
        cs.addRect(x, y, w, h);
        cs.stroke();
    }

    private static void fillCircle(PDPageContentStream cs, float cx, float cy, float r) throws IOException {
        final float k = 0.552284749831f;
        cs.moveTo(cx, cy + r);
        cs.curveTo(cx + k * r, cy + r, cx + r, cy + k * r, cx + r, cy);
        cs.curveTo(cx + r, cy - k * r, cx + k * r, cy - r, cx, cy - r);
        cs.curveTo(cx - k * r, cy - r, cx - r, cy - k * r, cx - r, cy);
        cs.curveTo(cx - r, cy + k * r, cx - k * r, cy + r, cx, cy + r);
        cs.closePath();
        cs.fill();
    }

    private void writeText(PageCtx ctx, float size, float x, float y, String text) throws IOException {
        String safe = encodeSafe(ctx.font, sanitize(text));
        ctx.cs.beginText();
        ctx.cs.setNonStrokingColor(Color.BLACK);
        ctx.cs.setFont(ctx.font, size);
        ctx.cs.newLineAtOffset(x, y);
        ctx.cs.showText(safe);
        ctx.cs.endText();
    }

    private PDFont loadChineseFont(PDDocument document) throws IOException {
        IOException last = null;
        // Prefer bundled / mounted fonts so Linux containers work (Windows-only paths fail in Docker).
        String[] classpathFonts = {
            "/fonts/simhei.ttf",
            "/fonts/NotoSansSC-Regular.otf",
            "/fonts/NotoSansSC-Regular.ttf",
            "/fonts/wqy-microhei.ttc"
        };
        for (String resource : classpathFonts) {
            try (InputStream in = TicketPdfExportService.class.getResourceAsStream(resource)) {
                if (in == null) {
                    continue;
                }
                return PDType0Font.load(document, in);
            } catch (IOException ex) {
                last = ex;
            }
        }

        List<String> candidates = new ArrayList<>();
        String envFont = System.getenv("CALLNEXUS_PDF_FONT");
        if (StringUtils.hasText(envFont)) {
            candidates.add(envFont.trim());
        }
        String propFont = System.getProperty("callnexus.pdf.font");
        if (StringUtils.hasText(propFont)) {
            candidates.add(propFont.trim());
        }
        candidates.add("/callnexus/server/fonts/simhei.ttf");
        candidates.add("/usr/share/fonts/callnexus/simhei.ttf");
        candidates.add("/usr/share/fonts/truetype/callnexus/simhei.ttf");
        candidates.add("/usr/share/fonts/truetype/wqy/wqy-microhei.ttc");
        candidates.add("/usr/share/fonts/wqy-microhei/wqy-microhei.ttc");
        candidates.add("/usr/share/fonts/google-noto-cjk/NotoSansCJK-Regular.ttc");
        candidates.add("/usr/share/fonts/noto-cjk/NotoSansCJK-Regular.ttc");
        candidates.add("C:/Windows/Fonts/simhei.ttf");
        candidates.add("C:/Windows/Fonts/simkai.ttf");
        candidates.add("C:/Windows/Fonts/msyh.ttf");
        candidates.add("C:/Windows/Fonts/simsun.ttf");
        candidates.add("C:/Windows/Fonts/msyh.ttc");
        candidates.add("C:/Windows/Fonts/simsun.ttc");

        for (String path : candidates) {
            if (!StringUtils.hasText(path)) {
                continue;
            }
            File file = new File(path);
            if (!file.isFile()) {
                continue;
            }
            try {
                return PDType0Font.load(document, file);
            } catch (IOException ex) {
                last = ex;
            }
        }
        throw new IOException("\u672a\u627e\u5230\u53ef\u7528\u4e2d\u6587\u5b57\u4f53", last);
    }

    private static List<String> wrap(PDFont font, float size, String text, float maxWidth) throws IOException {
        String src = encodeSafe(font, sanitize(text));
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < src.length(); ) {
            int cp = src.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            String trial = line + ch;
            if (font.getStringWidth(trial) / 1000 * size > maxWidth && !line.isEmpty()) {
                lines.add(line.toString());
                line = new StringBuilder(ch);
            } else {
                line.append(ch);
            }
            i += Character.charCount(cp);
        }
        if (!line.isEmpty()) {
            lines.add(line.toString());
        }
        return lines.isEmpty() ? List.of("-") : lines;
    }

    private static String trimToWidth(PDFont font, float size, String text, float maxWidth) throws IOException {
        String src = encodeSafe(font, sanitize(text));
        if (font.getStringWidth(src) / 1000 * size <= maxWidth) {
            return src;
        }
        for (int i = src.length() - 1; i > 0; i--) {
            String trial = src.substring(0, i) + "...";
            if (font.getStringWidth(trial) / 1000 * size <= maxWidth) {
                return trial;
            }
        }
        return "...";
    }

    private static String sanitize(String text) {
        if (text == null) {
            return "";
        }
        return text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }

    private static String encodeSafe(PDFont font, String text) throws IOException {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            try {
                font.getStringWidth(ch);
                out.append(ch);
            } catch (Exception ignored) {
                out.append('?');
            }
            i += Character.charCount(cp);
        }
        return out.length() == 0 ? "-" : out.toString();
    }

    private static boolean isFormal(TicketResponse ticket) {
        String kind = ticket.getTicketKind() == null ? "" : ticket.getTicketKind().trim().toLowerCase();
        return !"simple".equals(kind) && !"feedback".equals(kind);
    }

    private static String labelCallSource(String source) {
        if (!StringUtils.hasText(source)) {
            return "-";
        }
        String key = source.replaceAll("([a-z0-9])([A-Z])", "$1_$2").replaceAll("[\\s-]+", "_").toUpperCase();
        return switch (key) {
            case "USER" -> "用户";
            case "GOV_12345", "GOV" -> "12345转办";
            case "MEDIA" -> "媒体来电";
            case "DEPT" -> "部门反馈";
            case "INTERNAL_STAFF" -> "内部人员";
            default -> source;
        };
    }

    /** 优先表单「工单来源」填写值（如市政府），再回退系统 callSource 码 */
    private static String labelTicketSource(TicketResponse ticket, Map<String, Object> form) {
        String fromForm = first(null, form, "callSource", "sourceChannel", "ticketSource", "工单来源", "来源");
        if (StringUtils.hasText(fromForm) && !"-".equals(fromForm)) {
            String keyed = labelCallSource(fromForm);
            // 能识别为渠道码则用中文渠道名；否则保留表单原文（市政府等）
            return fromForm.equals(keyed) ? fromForm : keyed;
        }
        return labelCallSource(ticket.getCallSource());
    }

    private String labelDistrict(String district) {
        if (!StringUtils.hasText(district) || "-".equals(district.trim())) {
            return "-";
        }
        String raw = district.trim();
        // 已是中文片区名则原样返回
        if (raw.chars().anyMatch(ch -> ch > 127) && !raw.matches(".*[A-Za-z].*")) {
            return WaterDistrictCatalog.exactRoutingRegion(raw);
        }
        try {
            return districtCatalog.normalize(raw);
        } catch (Exception ignored) {
            return WaterDistrictCatalog.exactRoutingRegion(raw);
        }
    }

    private static String labelTicketStatus(TicketStatus status) {
        if (status == null) {
            return "-";
        }
        return switch (status) {
            case OPEN -> "待处理";
            case PROCESSING -> "处理中";
            case RESOLVED -> "已解决";
            case CLOSED -> "已关闭";
        };
    }

    /** 正式单优先展示二级环节；未推送不暴露 OPEN 英文码 */
    private static String labelCurrentStatus(TicketResponse ticket, WaterDtos.DispatchStatusView dispatch) {
        if (dispatch != null && StringUtils.hasText(dispatch.getStatus())) {
            return dispatch.getStatus().trim();
        }
        if (StringUtils.hasText(ticket.getDispatchStatus())) {
            return ticket.getDispatchStatus().trim();
        }
        if (isFormal(ticket)) {
            if (StringUtils.hasText(ticket.getExternalTicketNo())
                || (dispatch != null && StringUtils.hasText(dispatch.getExternalTicketNo()))) {
                return "待签收";
            }
            return "未推送";
        }
        return labelTicketStatus(ticket.getTicketStatus());
    }

    private static String formatTime(java.time.LocalDateTime time) {
        return time == null ? "-" : DT.format(time);
    }

    private static String safe(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private static String mergeRawIds(String... parts) {
        Set<String> ids = new LinkedHashSet<>();
        if (parts != null) {
            for (String part : parts) {
                if (!StringUtils.hasText(part)) {
                    continue;
                }
                for (String token : part.split("[,;\\s]+")) {
                    String id = token.trim();
                    if (StringUtils.hasText(id)) {
                        ids.add(id);
                    }
                }
            }
        }
        return ids.isEmpty() ? "" : String.join(",", ids);
    }

    /** MinIO OSS ID → 文件名 + 访问路径；已是 URL 则原样返回 */
    private String formatAttachments(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "-";
        }
        String text = raw.trim();
        if (text.startsWith("http://") || text.startsWith("https://") || text.contains("/")) {
            return text;
        }
        List<SysOssVo> list = loadOssList(text);
        if (list.isEmpty()) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        for (SysOssVo oss : list) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            String name = first(oss.getOriginalName(), oss.getFileName());
            if (StringUtils.hasText(name) && !"-".equals(name)) {
                sb.append(name);
            }
            if (StringUtils.hasText(oss.getUrl())) {
                if (sb.length() > 0 && !sb.toString().endsWith("；") && sb.charAt(sb.length() - 1) != ' ') {
                    sb.append(' ');
                }
                sb.append(oss.getUrl().trim());
            }
        }
        return sb.length() == 0 ? text : sb.toString();
    }

    private List<SysOssVo> loadOssList(String rawIds) {
        ISysOssService ossService = ossServiceProvider.getIfAvailable();
        if (ossService == null || !StringUtils.hasText(rawIds)) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String token : rawIds.split("[,;\\s]+")) {
            String t = token.trim();
            if (!StringUtils.hasText(t) || t.startsWith("http")) {
                continue;
            }
            try {
                ids.add(Long.parseLong(t));
            } catch (NumberFormatException ignored) {
                // skip non-id
            }
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        try {
            List<SysOssVo> list = ossService.listByIds(ids);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private boolean isImageOss(SysOssVo oss) {
        if (oss == null) {
            return false;
        }
        String suffix = blankLower(oss.getFileSuffix());
        String name = blankLower(first(oss.getOriginalName(), oss.getFileName()));
        String url = blankLower(oss.getUrl());
        return suffix.matches(".*\\.(png|jpe?g|gif|webp|bmp)$")
            || name.matches(".*\\.(png|jpe?g|gif|webp|bmp)$")
            || url.matches(".*\\.(png|jpe?g|gif|webp|bmp)(\\?.*)?$");
    }

    private static String blankLower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** 办理附件图片：缩略嵌入 PDF，并保留可核对路径 */
    private float drawAttachmentImages(PageCtx ctx, TicketResponse ticket) throws IOException {
        String raw = mergeRawIds(mergeRawIds(ticket.getArrivalAttachments(), ticket.getHandleAttachments()),
            ticket.getCompleteAttachments());
        if (ticket.getInternalFollowUps() != null) {
            for (TicketResponse.InternalFollowUpItem item : ticket.getInternalFollowUps()) {
                raw = mergeRawIds(raw, item.getAttachments());
            }
        }
        List<SysOssVo> images = loadOssList(raw).stream().filter(this::isImageOss).limit(6).toList();
        if (images.isEmpty()) {
            return ctx.y;
        }

        float pageW = ctx.page.getMediaBox().getWidth();
        float tableW = pageW - MARGIN * 2;
        float gap = 8f;
        float boxW = (tableW - gap) / 2f;
        float boxH = 118f;
        int rows = (images.size() + 1) / 2;
        float titleH = 18f;
        float blockH = titleH + rows * (boxH + gap) + 4f;
        ensureSpace(ctx, blockH + 6);

        float yTop = ctx.y;
        ctx.cs.setNonStrokingColor(SECTION_BG);
        ctx.cs.addRect(MARGIN, yTop - titleH, tableW, titleH);
        ctx.cs.fill();
        strokeRect(ctx.cs, MARGIN, yTop - titleH, tableW, titleH);
        writeText(ctx, FONT_SIZE, MARGIN + PAD_X, yTop - titleH + 5f, "附件图片（MinIO）");

        float y = yTop - titleH - gap;
        for (int i = 0; i < images.size(); i++) {
            int col = i % 2;
            if (col == 0 && i > 0) {
                y -= boxH + gap;
            }
            float x = MARGIN + col * (boxW + gap);
            SysOssVo oss = images.get(i);
            strokeRect(ctx.cs, x, y - boxH, boxW, boxH);
            String caption = first(oss.getOriginalName(), oss.getFileName());
            String url = safe(oss.getUrl(), "-");
            writeText(ctx, 7.5f, x + 3, y - 11,
                trimToWidth(ctx.font, 7.5f, caption, boxW - 6));
            writeText(ctx, 6.5f, x + 3, y - 21,
                trimToWidth(ctx.font, 6.5f, url, boxW - 6));
            byte[] bytes = downloadBytes(url);
            if (bytes != null && bytes.length > 0) {
                try {
                    PDImageXObject image = PDImageXObject.createFromByteArray(ctx.document, bytes,
                        "att-" + oss.getOssId());
                    float maxW = boxW - 10;
                    float maxH = boxH - 30;
                    float scale = Math.min(maxW / image.getWidth(), maxH / image.getHeight());
                    float drawW = image.getWidth() * scale;
                    float drawH = image.getHeight() * scale;
                    float imgX = x + (boxW - drawW) / 2f;
                    float imgY = y - boxH + 4;
                    ctx.cs.drawImage(image, imgX, imgY, drawW, drawH);
                } catch (Exception ignored) {
                    writeText(ctx, 8f, x + 8, y - boxH / 2f, "图片加载失败");
                }
            } else {
                writeText(ctx, 8f, x + 8, y - boxH / 2f, "无图片数据");
            }
        }
        return y - boxH - 8f;
    }

    private byte[] downloadBytes(String url) {
        if (!StringUtils.hasText(url) || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            return null;
        }
        try {
            URLConnection conn = URI.create(url.trim()).toURL().openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(8000);
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 8 * 1024 * 1024) {
                        break;
                    }
                }
                return out.toByteArray();
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String first(String primary, Map<String, Object> form, String... keys) {
        if (StringUtils.hasText(primary)) {
            return primary.trim();
        }
        return first(null, null, form, keys);
    }

    private static String first(String a, String b, Map<String, Object> form, String... keys) {
        if (StringUtils.hasText(a)) {
            return a.trim();
        }
        if (StringUtils.hasText(b)) {
            return b.trim();
        }
        if (form != null) {
            for (String key : keys) {
                Object val = form.get(key);
                if (val != null && StringUtils.hasText(String.valueOf(val))) {
                    return String.valueOf(val).trim();
                }
            }
        }
        return "-";
    }

    private static String first(String a, String b) {
        if (StringUtils.hasText(a)) {
            return a.trim();
        }
        if (StringUtils.hasText(b)) {
            return b.trim();
        }
        return "-";
    }

    /** 一行表格：cells；labelFlags 标记浅灰标签格；ratios 为列宽占比。 */
    private static final class CellRow {
        private final String[] cells;
        private final float[] ratios;
        private final boolean[] labelFlags;
        private final boolean wideValue;

        private CellRow(String[] cells, float[] ratios, boolean[] labelFlags, boolean wideValue) {
            this.cells = cells;
            this.ratios = ratios;
            this.labelFlags = labelFlags;
            this.wideValue = wideValue;
        }

        static CellRow pair(String l1, String v1, String l2, String v2) {
            return new CellRow(new String[]{l1, v1, l2, v2}, new float[]{0.16f, 0.34f, 0.16f, 0.34f},
                new boolean[]{true, false, true, false}, false);
        }

        static CellRow triple(String l1, String v1, String l2, String v2, String l3, String v3) {
            return new CellRow(new String[]{l1, v1, l2, v2, l3, v3},
                new float[]{0.12f, 0.21f, 0.12f, 0.22f, 0.12f, 0.21f},
                new boolean[]{true, false, true, false, true, false}, false);
        }

        static CellRow quad(String l1, String v1, String l2, String v2, String l3, String v3, String l4, String v4) {
            return new CellRow(new String[]{l1, v1, l2, v2, l3, v3, l4, v4},
                new float[]{0.11f, 0.16f, 0.11f, 0.16f, 0.10f, 0.18f, 0.08f, 0.10f},
                new boolean[]{true, false, true, false, true, false, true, false}, false);
        }

        static CellRow full(String label, String value) {
            return new CellRow(new String[]{label, value}, new float[]{0.16f, 0.84f},
                new boolean[]{true, false}, true);
        }

        static CellRow banner(String text) {
            return new CellRow(new String[]{text}, new float[]{1f}, new boolean[]{true}, false);
        }

        static CellRow followHeader() {
            return new CellRow(new String[]{"跟进", "跟进信息", "跟进时间", "附件"},
                new float[]{0.10f, 0.50f, 0.22f, 0.18f},
                new boolean[]{true, true, true, true}, false);
        }

        static CellRow follow(String tag, String content, String time, String attachment) {
            return new CellRow(new String[]{tag, content, time, attachment},
                new float[]{0.10f, 0.50f, 0.22f, 0.18f},
                new boolean[]{true, false, false, false}, true);
        }
    }

    private static final class PageCtx {
        private final PDDocument document;
        private final PDFont font;
        private PDPage page;
        private PDPageContentStream cs;
        private float y;

        private PageCtx(PDDocument document, PDFont font) {
            this.document = document;
            this.font = font;
        }

        private void openPage() throws IOException {
            page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            cs = new PDPageContentStream(document, page);
            y = page.getMediaBox().getHeight() - MARGIN;
        }

        private void closeStream() throws IOException {
            if (cs != null) {
                cs.close();
                cs = null;
            }
        }
    }
}
