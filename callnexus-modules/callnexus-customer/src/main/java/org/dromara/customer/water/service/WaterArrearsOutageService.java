package org.dromara.customer.water.service;

import cn.idev.excel.FastExcel;
import cn.idev.excel.context.AnalysisContext;
import cn.idev.excel.event.AnalysisEventListener;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.excel.utils.ExcelUtil;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.customer.water.domain.WaterArrearsOutage;
import org.dromara.customer.water.domain.dto.WaterArrearsOutageDtos;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.mapper.WaterArrearsOutageMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class WaterArrearsOutageService {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final Set<String> STATUSES = Set.of("ACTIVE", "RESTORED", "VOID");

    private final WaterArrearsOutageMapper mapper;

    public TableDataInfo<WaterArrearsOutageDtos.View> page(WaterArrearsOutageDtos.Query query, PageQuery pageQuery) {
        LambdaQueryWrapper<WaterArrearsOutage> qw = Wrappers.lambdaQuery();
        if (query != null) {
            if (StringUtils.isNotBlank(query.getStatus())) {
                qw.eq(WaterArrearsOutage::getStatus, query.getStatus().trim());
            }
            if (StringUtils.isNotBlank(query.getAccountNo())) {
                qw.eq(WaterArrearsOutage::getAccountNo, query.getAccountNo().trim());
            }
            if (StringUtils.isNotBlank(query.getKeyword())) {
                String kw = query.getKeyword().trim();
                qw.and(w -> w.like(WaterArrearsOutage::getAccountNo, kw)
                    .or().like(WaterArrearsOutage::getAccountName, kw)
                    .or().like(WaterArrearsOutage::getPhone, kw)
                    .or().like(WaterArrearsOutage::getAddress, kw));
            }
        }
        qw.orderByDesc(WaterArrearsOutage::getUpdateTime).orderByDesc(WaterArrearsOutage::getId);
        Page<WaterArrearsOutage> page = mapper.selectPage(pageQuery.build(), qw);
        List<WaterArrearsOutageDtos.View> rows = page.getRecords().stream().map(this::toView).toList();
        return new TableDataInfo<>(rows, page.getTotal());
    }

    public WaterArrearsOutageDtos.View get(Long id) {
        return toView(require(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterArrearsOutageDtos.View create(WaterArrearsOutageDtos.SaveRequest request) {
        WaterArrearsOutage entity = new WaterArrearsOutage();
        apply(entity, request, true);
        mapper.insert(entity);
        return toView(require(entity.getId()));
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterArrearsOutageDtos.View update(Long id, WaterArrearsOutageDtos.SaveRequest request) {
        WaterArrearsOutage entity = require(id);
        apply(entity, request, false);
        mapper.updateById(entity);
        return toView(require(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public void remove(Long id) {
        require(id);
        mapper.deleteById(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void removeBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        for (Long id : ids) {
            if (id != null) {
                mapper.deleteById(id);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterArrearsOutageDtos.View restore(Long id) {
        WaterArrearsOutage entity = require(id);
        if (!"ACTIVE".equals(entity.getStatus())) {
            throw new ServiceException("仅生效中记录可通水");
        }
        entity.setStatus("RESTORED");
        if (entity.getEndTime() == null) {
            entity.setEndTime(new Date());
        }
        mapper.updateById(entity);
        return toView(require(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public int restoreBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new ServiceException("请选择要通水的户");
        }
        int restored = 0;
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            WaterArrearsOutage entity = mapper.selectById(id);
            if (entity == null || !"ACTIVE".equals(entity.getStatus())) {
                continue;
            }
            entity.setStatus("RESTORED");
            if (entity.getEndTime() == null) {
                entity.setEndTime(new Date());
            }
            mapper.updateById(entity);
            restored++;
        }
        if (restored == 0) {
            throw new ServiceException("所选记录中没有可通水的生效户");
        }
        return restored;
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterArrearsOutageDtos.View voidRow(Long id) {
        WaterArrearsOutage entity = require(id);
        entity.setStatus("VOID");
        mapper.updateById(entity);
        return toView(require(id));
    }

    public void downloadImportTemplate(HttpServletResponse response) {
        WaterArrearsOutageDtos.TemplateRow sample = new WaterArrearsOutageDtos.TemplateRow();
        sample.setAccountNo("12345678");
        sample.setAccountName("张三");
        sample.setMeterNo("1403020001");
        sample.setArrearsMonths("3");
        sample.setArrearsPeriod("202606-202608");
        sample.setArrearsAmount("152.08");
        sample.setAddress("10栋1单元1034室");
        sample.setPhone("13800000001");
        sample.setRemark("");
        ExcelUtil.exportExcel(List.of(sample), "欠费停水户号导入模板", WaterArrearsOutageDtos.TemplateRow.class, response);
    }

    public WaterArrearsOutageDtos.ImportResult parseImport(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ServiceException("请上传 Excel 文件");
        }
        List<Map<String, String>> rows;
        try {
            rows = readRowsByHeader(file);
        } catch (Exception e) {
            throw new ServiceException("解析 Excel 失败: " + e.getMessage());
        }
        WaterArrearsOutageDtos.ImportResult result = new WaterArrearsOutageDtos.ImportResult();
        result.setTotalCount(rows.size());
        Set<String> seen = new HashSet<>();
        List<WaterArrearsOutageDtos.SaveRequest> valid = new ArrayList<>();
        for (Map<String, String> row : rows) {
            WaterArrearsOutageDtos.SaveRequest item = new WaterArrearsOutageDtos.SaveRequest();
            item.setAccountNo(normalizeExcelText(cell(row, "户号")));
            item.setAccountName(trimToNull(cell(row, "用户姓名", "用户名称", "户名")));
            item.setMeterNo(normalizeExcelText(cell(row, "水表编号")));
            item.setArrearsMonths(parseInteger(cell(row, "欠费月份", "欠费月数")));
            item.setArrearsPeriod(trimToNull(cell(row, "欠费周期")));
            item.setArrearsAmount(parseDecimal(cell(row, "欠费金额", "欠费合计")));
            item.setAddress(trimToNull(cell(row, "用户地址")));
            item.setPhone(normalizeExcelText(cell(row, "联系电话")));
            item.setRemark(trimToNull(cell(row, "备注")));
            item.setStatus("ACTIVE");
            if (!isComplete(item) || item.getAccountNo() == null || !seen.add(item.getAccountNo())) {
                result.setSkippedCount(result.getSkippedCount() + 1);
                continue;
            }
            valid.add(item);
        }
        result.setValidCount(valid.size());
        result.setRows(valid);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public int commitImport(WaterArrearsOutageDtos.ImportCommitRequest request) {
        if (request == null || request.getRows() == null || request.getRows().isEmpty()) {
            return 0;
        }
        String mode = StringUtils.isNotBlank(request.getMode()) ? request.getMode().trim() : "append";
        if ("replace".equalsIgnoreCase(mode)) {
            List<WaterArrearsOutage> actives = mapper.selectList(Wrappers.<WaterArrearsOutage>lambdaQuery()
                .eq(WaterArrearsOutage::getStatus, "ACTIVE"));
            for (WaterArrearsOutage row : actives) {
                row.setStatus("VOID");
                mapper.updateById(row);
            }
        }
        int saved = 0;
        for (WaterArrearsOutageDtos.SaveRequest row : request.getRows()) {
            if (row == null || !isComplete(row)) {
                continue;
            }
            ensureNoActiveDuplicate(row.getAccountNo().trim(), null);
            WaterArrearsOutage entity = new WaterArrearsOutage();
            apply(entity, row, true);
            mapper.insert(entity);
            saved++;
        }
        return saved;
    }

    /** Hotline/AI lookup: ACTIVE = still cut off until restore after payment. */
    public WaterDtos.OutageResult findActiveForAccount(String accountNo) {
        WaterArrearsOutage hit = findActiveEntity(accountNo);
        return hit == null ? null : toOutageResult(hit);
    }

    /** ACTIVE ledger row for account, or null. */
    public WaterArrearsOutageDtos.View findActiveView(String accountNo) {
        WaterArrearsOutage hit = findActiveEntity(accountNo);
        return hit == null ? null : toView(hit);
    }

    private WaterArrearsOutage findActiveEntity(String accountNo) {
        if (!StringUtils.isNotBlank(accountNo)) {
            return null;
        }
        return mapper.selectOne(Wrappers.<WaterArrearsOutage>lambdaQuery()
            .eq(WaterArrearsOutage::getAccountNo, accountNo.trim())
            .eq(WaterArrearsOutage::getStatus, "ACTIVE")
            .orderByDesc(WaterArrearsOutage::getId)
            .last("LIMIT 1"));
    }

    private void apply(WaterArrearsOutage entity, WaterArrearsOutageDtos.SaveRequest request, boolean creating) {
        if (request == null) {
            throw new ServiceException("缺少欠费停水内容");
        }
        String no = normalizeExcelText(request.getAccountNo());
        if (no == null) {
            throw new ServiceException("请填写户号");
        }
        if (!isComplete(request)) {
            throw new ServiceException("请完整填写必填字段");
        }
        String status = creating
            ? "ACTIVE"
            : (StringUtils.isNotBlank(request.getStatus()) ? request.getStatus().trim() : entity.getStatus());
        if (!STATUSES.contains(status)) {
            throw new ServiceException("状态仅支持 ACTIVE/RESTORED/VOID");
        }
        if ("ACTIVE".equals(status)) {
            ensureNoActiveDuplicate(no, entity.getId());
        }
        entity.setAccountNo(no);
        entity.setAccountName(request.getAccountName().trim());
        entity.setMeterNo(normalizeExcelText(request.getMeterNo()));
        entity.setArrearsMonths(request.getArrearsMonths());
        entity.setArrearsPeriod(request.getArrearsPeriod().trim());
        entity.setArrearsAmount(request.getArrearsAmount());
        entity.setAddress(request.getAddress().trim());
        entity.setPhone(normalizeExcelText(request.getPhone()));
        entity.setRemark(trimToNull(request.getRemark()));
        // 欠费停水按状态生效：时间仅留痕。未传开始时间时，新建记当前时刻。
        Date start = parseDate(request.getStartTime());
        if (start != null) {
            entity.setStartTime(start);
        } else if (creating || entity.getStartTime() == null) {
            entity.setStartTime(new Date());
        }
        // 预计恢复不手填；通水接口写 end_time
        if (!creating && parseDate(request.getEndTime()) != null) {
            entity.setEndTime(parseDate(request.getEndTime()));
        } else if (creating) {
            entity.setEndTime(null);
        }
        entity.setStatus(status);
    }

    private void ensureNoActiveDuplicate(String accountNo, Long excludeId) {
        Long cnt = mapper.selectCount(Wrappers.<WaterArrearsOutage>lambdaQuery()
            .eq(WaterArrearsOutage::getAccountNo, accountNo)
            .eq(WaterArrearsOutage::getStatus, "ACTIVE")
            .ne(excludeId != null, WaterArrearsOutage::getId, excludeId));
        if (cnt != null && cnt > 0) {
            throw new ServiceException("户号 " + accountNo + " 已有生效中的欠费停水记录");
        }
    }

    private boolean isComplete(WaterArrearsOutageDtos.SaveRequest item) {
        return item != null
            && StringUtils.isNotBlank(item.getAccountNo())
            && StringUtils.isNotBlank(item.getAccountName())
            && StringUtils.isNotBlank(item.getMeterNo())
            && item.getArrearsMonths() != null
            && StringUtils.isNotBlank(item.getArrearsPeriod())
            && item.getArrearsAmount() != null
            && StringUtils.isNotBlank(item.getAddress())
            && StringUtils.isNotBlank(item.getPhone());
    }

    private WaterArrearsOutage require(Long id) {
        WaterArrearsOutage entity = mapper.selectById(id);
        if (entity == null) {
            throw new ServiceException("欠费停水记录不存在");
        }
        return entity;
    }

    private WaterArrearsOutageDtos.View toView(WaterArrearsOutage entity) {
        WaterArrearsOutageDtos.View view = new WaterArrearsOutageDtos.View();
        view.setId(entity.getId());
        view.setAccountNo(entity.getAccountNo());
        view.setAccountName(entity.getAccountName());
        view.setMeterNo(entity.getMeterNo());
        view.setArrearsMonths(entity.getArrearsMonths());
        view.setArrearsPeriod(entity.getArrearsPeriod());
        view.setArrearsAmount(entity.getArrearsAmount());
        view.setAddress(entity.getAddress());
        view.setPhone(entity.getPhone());
        view.setRemark(entity.getRemark());
        view.setStartTime(formatDate(entity.getStartTime()));
        view.setEndTime(formatDate(entity.getEndTime()));
        view.setStatus(entity.getStatus());
        view.setStatusLabel(statusLabel(entity.getStatus()));
        view.setCreateTime(formatDate(entity.getCreateTime()));
        view.setUpdateTime(formatDate(entity.getUpdateTime()));
        return view;
    }

    private WaterDtos.OutageResult toOutageResult(WaterArrearsOutage row) {
        WaterDtos.OutageResult result = new WaterDtos.OutageResult();
        result.setAccountNo(row.getAccountNo());
        result.setHasOutage(true);
        result.setOutageType("欠费停水");
        String reason = "欠费停水";
        if (row.getArrearsAmount() != null) {
            reason = reason + "，欠费合计" + row.getArrearsAmount().toPlainString() + "元";
        }
        if (StringUtils.isNotBlank(row.getArrearsPeriod())) {
            reason = reason + "，周期" + row.getArrearsPeriod();
        }
        if (StringUtils.isNotBlank(row.getRemark())) {
            reason = reason + "。" + row.getRemark().trim();
        }
        result.setReason(reason);
        result.setStartTime(formatDate(row.getStartTime() != null ? row.getStartTime() : row.getCreateTime()));
        // 欠费停水无「预计恢复」：缴费后点通水即恢复
        result.setExpectedRestoreTime(null);
        result.setImpactScope(row.getAddress());
        result.setVisibility("INTERNAL");
        result.setPublished(false);
        return result;
    }

    private static String statusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "ACTIVE" -> "生效中";
            case "RESTORED" -> "已通水";
            case "VOID" -> "已作废";
            default -> status;
        };
    }

    private static List<Map<String, String>> readRowsByHeader(MultipartFile file) throws Exception {
        List<Map<String, String>> rows = new ArrayList<>();
        FastExcel.read(file.getInputStream(), new AnalysisEventListener<Map<Integer, String>>() {
            private Map<Integer, String> headMap = Map.of();

            @Override
            public void invokeHeadMap(Map<Integer, String> headMap, AnalysisContext context) {
                this.headMap = headMap == null ? Map.of() : headMap;
            }

            @Override
            public void invoke(Map<Integer, String> data, AnalysisContext context) {
                if (data == null || data.isEmpty()) {
                    return;
                }
                Map<String, String> row = new LinkedHashMap<>();
                for (Map.Entry<Integer, String> entry : data.entrySet()) {
                    String header = normalizeHeader(headMap.get(entry.getKey()));
                    if (header == null) {
                        continue;
                    }
                    row.put(header, entry.getValue() == null ? null : String.valueOf(entry.getValue()).trim());
                }
                if (!row.isEmpty()) {
                    rows.add(row);
                }
            }

            @Override
            public void doAfterAllAnalysed(AnalysisContext context) {
            }
        }).sheet().doRead();
        return rows;
    }

    private static String normalizeHeader(String header) {
        String text = trimToNull(header);
        if (text == null) {
            return null;
        }
        while (text.endsWith("*")) {
            text = text.substring(0, text.length() - 1).trim();
        }
        return text.isEmpty() ? null : text;
    }

    private static String cell(Map<String, String> row, String... aliases) {
        if (row == null || aliases == null) {
            return null;
        }
        for (String alias : aliases) {
            String key = normalizeHeader(alias);
            if (key == null) {
                continue;
            }
            String value = row.get(key);
            if (StringUtils.isNotBlank(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static String trimToNull(String value) {
        if (!StringUtils.isNotBlank(value)) {
            return null;
        }
        return value.trim();
    }

    private static String normalizeExcelText(String value) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        if (text.matches("^-?\\d+\\.0+$")) {
            return text.substring(0, text.indexOf('.'));
        }
        if (text.matches("^-?\\d+(\\.\\d+)?[Ee][+-]?\\d+$")) {
            try {
                return new BigDecimal(text).toPlainString().replaceAll("\\.0+$", "");
            } catch (Exception ignored) {
                return text;
            }
        }
        return text;
    }

    private static Integer parseInteger(String value) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        try {
            if (text.contains(".")) {
                return (int) Double.parseDouble(text);
            }
            return Integer.parseInt(text);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static BigDecimal parseDecimal(String value) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        try {
            return new BigDecimal(text.replace(",", "").replace("￥", "").replace("元", "").trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Date parseDate(String value) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        try {
            LocalDateTime ldt = LocalDateTime.parse(text, DT);
            return Date.from(ldt.atZone(ZONE).toInstant());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String formatDate(Date value) {
        if (value == null) {
            return null;
        }
        return DT.format(LocalDateTime.ofInstant(value.toInstant(), ZONE));
    }
}
