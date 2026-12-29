package org.dromara.customer.water.service;

import cn.idev.excel.FastExcel;
import cn.idev.excel.context.AnalysisContext;
import cn.idev.excel.event.AnalysisEventListener;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.excel.utils.ExcelUtil;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.water.client.WaterGisAffectedUsersClient;
import org.dromara.customer.water.domain.WaterIntegrationConfig;
import org.dromara.customer.water.domain.WaterOutageAccount;
import org.dromara.customer.water.domain.WaterOutageNotice;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.domain.dto.WaterOutageDtos;
import org.dromara.customer.water.mapper.WaterIntegrationConfigMapper;
import org.dromara.customer.water.mapper.WaterOutageAccountMapper;
import org.dromara.customer.water.mapper.WaterOutageNoticeMapper;
import org.dromara.customer.water.support.WaterDefaults;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class WaterOutageService {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final Set<String> TEMPLATES = Set.of("PLANNED", "TEMPORARY");
    private static final Set<String> SUB_TEMPLATES = Set.of("REPAIR_VALVE", "BOOSTER_CLEAN");
    private static final Set<String> EDITABLE = Set.of("DRAFT", "ACTIVE");

    private final WaterOutageNoticeMapper noticeMapper;
    private final WaterOutageAccountMapper accountMapper;
    private final WaterIntegrationConfigMapper configMapper;
    private final WaterGisAffectedUsersClient gisAffectedUsersClient;
    private final WaterArrearsOutageService waterArrearsOutageService;

    public TableDataInfo<WaterOutageDtos.NoticeView> page(WaterOutageDtos.Query query, PageQuery pageQuery) {
        LambdaQueryWrapper<WaterOutageNotice> qw = Wrappers.lambdaQuery();
        if (query != null) {
            if (StringUtils.isNotBlank(query.getTemplateCode())) {
                qw.eq(WaterOutageNotice::getTemplateCode, query.getTemplateCode().trim());
            } else {
                // 欠费已迁独立台账；「全部」只展示计划/临时通知
                qw.in(WaterOutageNotice::getTemplateCode, List.of("PLANNED", "TEMPORARY"));
            }
            Date now = new Date();
            String status = StringUtils.trim(query.getStatus());
            if (Boolean.TRUE.equals(query.getExpired()) || "EXPIRED".equalsIgnoreCase(status)) {
                qw.eq(WaterOutageNotice::getStatus, "ACTIVE")
                    .and(w -> w.isNull(WaterOutageNotice::getStartTime)
                        .or().le(WaterOutageNotice::getStartTime, now))
                    .isNotNull(WaterOutageNotice::getEndTime)
                    .lt(WaterOutageNotice::getEndTime, now);
            } else if ("PENDING".equalsIgnoreCase(status)) {
                qw.eq(WaterOutageNotice::getStatus, "ACTIVE")
                    .isNotNull(WaterOutageNotice::getStartTime)
                    .gt(WaterOutageNotice::getStartTime, now);
            } else if ("ACTIVE".equalsIgnoreCase(status)) {
                qw.eq(WaterOutageNotice::getStatus, "ACTIVE")
                    .and(w -> w.isNull(WaterOutageNotice::getStartTime)
                        .or().le(WaterOutageNotice::getStartTime, now))
                    .and(w -> w.isNull(WaterOutageNotice::getEndTime)
                        .or().ge(WaterOutageNotice::getEndTime, now));
            } else if (StringUtils.isNotBlank(status)) {
                qw.eq(WaterOutageNotice::getStatus, status);
            }
            if (StringUtils.isNotBlank(query.getPublishStatus())) {
                qw.eq(WaterOutageNotice::getPublishStatus, query.getPublishStatus().trim());
            }
            if (StringUtils.isNotBlank(query.getKeyword())) {
                String kw = query.getKeyword().trim();
                qw.and(w -> w.like(WaterOutageNotice::getNoticeNo, kw)
                    .or().like(WaterOutageNotice::getTitle, kw)
                    .or().like(WaterOutageNotice::getReason, kw)
                    .or().like(WaterOutageNotice::getImpactScope, kw));
            }
        }
        qw.orderByDesc(WaterOutageNotice::getUpdateTime).orderByDesc(WaterOutageNotice::getId);
        Page<WaterOutageNotice> page = noticeMapper.selectPage(pageQuery.build(), qw);
        List<WaterOutageDtos.NoticeView> rows = page.getRecords().stream().map(n -> toView(n, false)).toList();
        return new TableDataInfo<>(rows, page.getTotal());
    }

    public WaterOutageDtos.NoticeView get(Long id) {
        WaterOutageNotice entity = require(id);
        if ("RESTORED".equals(entity.getStatus()) && !StringUtils.isNotBlank(entity.getRestoreAnnounceBody())) {
            fillMissingRestoreNotice(entity);
            entity = require(id);
        }
        return toView(entity, true);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView create(WaterOutageDtos.SaveRequest request) {
        WaterOutageNotice entity = new WaterOutageNotice();
        applyRequest(entity, request, true);
        if (!StringUtils.isNotBlank(entity.getStatus())) {
            entity.setStatus("DRAFT");
        }
        boolean activateNow = "ACTIVE".equals(entity.getStatus());
        if (activateNow) {
            entity.setStatus("DRAFT");
        }
        entity.setNoticeNo(nextNoticeNo());
        noticeMapper.insert(entity);
        replaceAccounts(entity.getId(), request == null ? List.of() : request.getAccounts());
        refreshAccountCount(entity.getId());
        if (activateNow) {
            return activate(entity.getId());
        }
        return toView(require(entity.getId()), true);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView update(Long id, WaterOutageDtos.SaveRequest request) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if ("RESTORED".equals(entity.getStatus()) || "VOID".equals(entity.getStatus())) {
            throw new ServiceException("\u5df2\u901a\u6c34/\u4f5c\u5e9f\u901a\u77e5\u4e0d\u53ef\u7f16\u8f91");
        }
        if (request != null && StringUtils.isNotBlank(request.getTemplateCode())
            && !Objects.equals(entity.getTemplateCode(), request.getTemplateCode().trim())) {
            throw new ServiceException("\u505c\u6c34\u7c7b\u578b\u4e0d\u53ef\u66f4\u6539");
        }
        String previousStatus = entity.getStatus();
        applyRequest(entity, request, false);
        boolean activateNow = "ACTIVE".equals(entity.getStatus()) && !"ACTIVE".equals(previousStatus);
        if (activateNow) {
            entity.setStatus(previousStatus == null ? "DRAFT" : previousStatus);
        }
        noticeMapper.updateById(entity);
        if (request != null && request.getAccounts() != null) {
            replaceAccounts(entity.getId(), request.getAccounts());
            refreshAccountCount(entity.getId());
        }
        if (activateNow) {
            return activate(entity.getId());
        }
        if ("ACTIVE".equals(previousStatus) || "ACTIVE".equals(entity.getStatus())) {
            validateForActivate(require(entity.getId()));
        }
        return toView(require(entity.getId()), true);
    }

    @Transactional(rollbackFor = Exception.class)
    public void remove(Long id) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if ("ACTIVE".equals(entity.getStatus())) {
            throw new ServiceException("\u751f\u6548\u4e2d\u7684\u901a\u77e5\u8bf7\u5148\u4f5c\u5e9f\u6216\u6807\u8bb0\u5df2\u901a\u6c34");
        }
        noticeMapper.deleteById(id);
        accountMapper.delete(Wrappers.<WaterOutageAccount>lambdaQuery().eq(WaterOutageAccount::getNoticeId, id));
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView activate(Long id) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if (!"DRAFT".equals(entity.getStatus()) && !"ACTIVE".equals(entity.getStatus())) {
            throw new ServiceException("\u4ec5\u8349\u7a3f\u53ef\u751f\u6548");
        }
        validateForActivate(entity);
        entity.setStatus("ACTIVE");
        noticeMapper.updateById(entity);
        return toView(require(id), true);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView restore(Long id) {
        return restore(id, "MANUAL");
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView restore(Long id, String mode) {
        return restore(id, mode, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView restore(Long id, String mode, WaterOutageDtos.RestoreRequest request) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if (!"ACTIVE".equals(entity.getStatus())) {
            throw new ServiceException("仅已开始且尚未复水的通知可复水");
        }
        if (!started(entity)) {
            throw new ServiceException("停水尚未开始，不能复水");
        }
        boolean manual = !"AUTO".equals(mode);
        Date now = new Date();
        Date restoredAt = now;
        if (manual && request != null && StringUtils.isNotBlank(request.getRestoredAt())) {
            restoredAt = parseDate(request.getRestoredAt());
        }
        if (manual && request != null && request.getImpactScope() != null) {
            entity.setImpactScope(trimToNull(request.getImpactScope()));
        }
        entity.setStatus("RESTORED");
        entity.setRestoredAt(restoredAt);
        entity.setRestoreMode(manual ? "MANUAL" : "AUTO");
        if (entity.getEndTime() == null) {
            entity.setEndTime(restoredAt);
        }
        String body = manual && request != null ? trimToNull(request.getRestoreAnnounceBody()) : null;
        entity.setRestoreAnnounceBody(body == null ? buildRestoreAnnounceBody(entity) : body);
        Date publishAt = restoredAt == null ? now : restoredAt;
        if ("PUBLISHED".equals(entity.getPublishStatus())) {
            entity.setRestorePublishStatus("PUBLISHED");
            entity.setRestorePublishedAt(publishAt);
        } else if ("PLANNED".equals(entity.getTemplateCode())) {
            entity.setRestorePublishStatus("UNPUBLISHED");
            entity.setRestorePublishedAt(null);
        } else {
            entity.setRestorePublishStatus("NONE");
            entity.setRestorePublishedAt(null);
        }
        noticeMapper.updateById(entity);
        return toView(require(id), true);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView postpone(Long id, WaterOutageDtos.PostponeRequest request) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if (!"ACTIVE".equals(entity.getStatus())) {
            throw new ServiceException("仅生效中通知可延后");
        }
        if (request == null || !StringUtils.isNotBlank(request.getEndTime())) {
            throw new ServiceException("请选择延后后的预计恢复时间");
        }
        Date nextEnd = parseDate(request.getEndTime());
        Date now = new Date();
        if (nextEnd == null || !nextEnd.after(now)) {
            throw new ServiceException("延后时间需晚于当前时间");
        }
        if (entity.getEndTime() != null && !nextEnd.after(entity.getEndTime())) {
            throw new ServiceException("延后时间需晚于原预计恢复时间");
        }
        entity.setEndTime(nextEnd);
        String delayReason = trimToNull(request.getReason());
        if (delayReason != null) {
            String current = trimToNull(entity.getReason());
            entity.setReason(current == null ? "延后说明：" + delayReason : current + "\n延后说明：" + delayReason);
        }
        if ("PLANNED".equals(entity.getTemplateCode())) {
            entity.setAnnounceBody(buildAnnounceBody(entity));
        }
        noticeMapper.updateById(entity);
        return toView(require(id), true);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView reOutage(Long id, WaterOutageDtos.ReoutageRequest request) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if (!"RESTORED".equals(entity.getStatus())) {
            throw new ServiceException("仅已复水通知可再次停水");
        }
        if (request == null || !StringUtils.isNotBlank(request.getReason())) {
            throw new ServiceException("请填写再次停水事由");
        }
        if (!StringUtils.isNotBlank(request.getStartTime()) || !StringUtils.isNotBlank(request.getEndTime())) {
            throw new ServiceException("请填写再次停水起止时间");
        }
        Date start = parseDate(request.getStartTime());
        Date end = parseDate(request.getEndTime());
        if (start == null || end == null || !end.after(start)) {
            throw new ServiceException("再次停水结束时间需晚于开始时间");
        }
        if (StringUtils.isNotBlank(request.getTitle())) {
            entity.setTitle(request.getTitle().trim());
        }
        entity.setReason(request.getReason().trim());
        entity.setStartTime(start);
        entity.setEndTime(end);
        entity.setStatus("ACTIVE");
        if ("PLANNED".equals(entity.getTemplateCode())) {
            entity.setAnnounceBody(buildAnnounceBody(entity));
        }
        noticeMapper.updateById(entity);
        return toView(require(id), true);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView archive(Long id) {
        WaterOutageNotice entity = require(id);
        if (!"RESTORED".equals(entity.getStatus())) {
            throw new ServiceException("已复水后才可归档");
        }
        entity.setStatus("ARCHIVED");
        noticeMapper.updateById(entity);
        return toView(require(id), true);
    }

    private void fillMissingRestoreNotice(WaterOutageNotice entity) {
        if (entity.getRestoredAt() == null) {
            entity.setRestoredAt(entity.getEndTime() != null ? entity.getEndTime() : new Date());
        }
        if (!StringUtils.isNotBlank(entity.getRestoreMode())) {
            entity.setRestoreMode("MANUAL");
        }
        entity.setRestoreAnnounceBody(buildRestoreAnnounceBody(entity));
        if (!StringUtils.isNotBlank(entity.getRestorePublishStatus()) || "NONE".equals(entity.getRestorePublishStatus())) {
            if ("PUBLISHED".equals(entity.getPublishStatus())) {
                entity.setRestorePublishStatus("PUBLISHED");
                entity.setRestorePublishedAt(entity.getRestoredAt());
            } else if ("PLANNED".equals(entity.getTemplateCode())) {
                entity.setRestorePublishStatus("UNPUBLISHED");
            } else {
                entity.setRestorePublishStatus("NONE");
            }
        }
        noticeMapper.updateById(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView voidNotice(Long id) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if ("RESTORED".equals(entity.getStatus()) || "VOID".equals(entity.getStatus())) {
            throw new ServiceException("\u5f53\u524d\u72b6\u6001\u4e0d\u53ef\u4f5c\u5e9f");
        }
        entity.setStatus("VOID");
        if ("PLANNED".equals(entity.getTemplateCode())) {
            entity.setPublishStatus("UNPUBLISHED");
        }
        noticeMapper.updateById(entity);
        return toView(require(id), true);
    }

    /** Publish planned outage announcement (external). Temporary/arrears stay internal. */
    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView publish(Long id) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if (!"PLANNED".equals(entity.getTemplateCode())) {
            throw new ServiceException("\u4ec5\u8ba1\u5212\u505c\u6c34\u53ef\u53d1\u5e03\u516c\u544a");
        }
        if (!"ACTIVE".equals(entity.getStatus())) {
            throw new ServiceException("\u8bf7\u5148\u751f\u6548\u540e\u518d\u53d1\u5e03\u516c\u544a");
        }
        if (!StringUtils.isNotBlank(entity.getImpactScope()) && !StringUtils.isNotBlank(entity.getGeomJson())) {
            throw new ServiceException("\u53d1\u5e03\u524d\u9700\u8981\u5f71\u54cd\u8303\u56f4");
        }
        if (!StringUtils.isNotBlank(entity.getAnnounceBody())) {
            entity.setAnnounceBody(buildAnnounceBody(entity));
        }
        if (!StringUtils.isNotBlank(entity.getWarmTipsJson())) {
            entity.setWarmTipsJson(JsonUtils.toJsonString(defaultWarmTips()));
        }
        entity.setPublishStatus("PUBLISHED");
        entity.setPublishedAt(new Date());
        entity.setVisibility("EXTERNAL");
        noticeMapper.updateById(entity);
        return toView(require(id), true);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView unpublish(Long id) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if (!"PLANNED".equals(entity.getTemplateCode())) {
            throw new ServiceException("\u4ec5\u8ba1\u5212\u505c\u6c34\u6709\u53d1\u5e03\u72b6\u6001");
        }
        entity.setPublishStatus("UNPUBLISHED");
        entity.setPublishedAt(null);
        noticeMapper.updateById(entity);
        return toView(require(id), true);
    }

    /** GIS / map callback: save scope geometry and optional account list. */
    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView applyMapCallback(Long id, WaterOutageDtos.MapCallbackRequest request) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if (!EDITABLE.contains(entity.getStatus())) {
            throw new ServiceException("\u5f53\u524d\u72b6\u6001\u4e0d\u53ef\u63a5\u6536\u5730\u56fe\u56de\u4f20");
        }
        if (!"PLANNED".equals(entity.getTemplateCode()) && !"TEMPORARY".equals(entity.getTemplateCode())) {
            throw new ServiceException("\u4ec5\u8ba1\u5212/\u4e34\u65f6\u505c\u6c34\u652f\u6301 GIS \u56de\u4f20");
        }
        if (request == null) {
            throw new ServiceException("\u7f3a\u5c11\u5730\u56fe\u56de\u4f20\u6570\u636e");
        }
        if (StringUtils.isNotBlank(request.getImpactScope())) {
            entity.setImpactScope(request.getImpactScope().trim());
        }
        if (StringUtils.isNotBlank(request.getGeomJson())) {
            entity.setGeomJson(request.getGeomJson().trim());
        }
        if ("PLANNED".equals(entity.getTemplateCode()) && !StringUtils.isNotBlank(entity.getAnnounceBody())) {
            entity.setAnnounceBody(buildAnnounceBody(entity));
        }
        noticeMapper.updateById(entity);
        if (request.getAccounts() != null && !request.getAccounts().isEmpty()) {
            replaceAccounts(id, request.getAccounts());
            refreshAccountCount(id);
        }
        return toView(require(id), true);
    }

    public void downloadImportTemplate(HttpServletResponse response) {
        WaterOutageDtos.TemplateRow sample = new WaterOutageDtos.TemplateRow();
        sample.setAccountNo("1011901");
        sample.setAccountName("\u5f20\u4e09");
        sample.setAddress("10\u680b1\u5355\u51431034\u5ba4");
        sample.setPhone("13800000000");
        sample.setRemark("");
        ExcelUtil.exportExcel(List.of(sample), "\u505c\u6c34\u901a\u77e5\u6237\u53f7\u5bfc\u5165\u6a21\u677f", WaterOutageDtos.TemplateRow.class, response);
    }

    public WaterOutageDtos.ImportResult parseImport(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ServiceException("\u8bf7\u4e0a\u4f20 Excel \u6587\u4ef6");
        }
        // 按表头名映射（勿用 @ExcelProperty 多别名：会被当成多层表头，示例行读成 0 条）
        List<Map<String, String>> rows;
        try {
            rows = readImportRowsByHeader(file);
        } catch (Exception e) {
            throw new ServiceException("\u89e3\u6790 Excel \u5931\u8d25: " + e.getMessage());
        }
        WaterOutageDtos.ImportResult result = new WaterOutageDtos.ImportResult();
        result.setTotalCount(rows.size());
        Set<String> seen = new HashSet<>();
        List<WaterOutageDtos.AccountItem> accounts = new ArrayList<>();
        for (Map<String, String> row : rows) {
            // 同时兼容导入模板、营收导出和 GIS 受影响用户表头
            String no = normalizeExcelText(cellByAliases(row, "户号", "用户编号", "用户号", "用户号码", "客户编号"));
            String name = trimToNull(cellByAliases(row, "用户姓名", "用户名称", "户名", "客户名称", "姓名"));
            String meterNo = normalizeExcelText(cellByAliases(row, "水表编号", "表号", "表身号"));
            String address = trimToNull(cellByAliases(row, "用户地址", "用水地址", "地址"));
            String phone = normalizeExcelText(cellByAliases(row, "联系电话", "手机号码", "手机号", "电话"));
            Integer arrearsMonths = parseInteger(cellByAliases(row, "\u6b20\u8d39\u6708\u4efd", "\u6b20\u8d39\u6708\u6570"));
            String arrearsPeriod = trimToNull(cellByAliases(row, "\u6b20\u8d39\u5468\u671f"));
            BigDecimal arrearsAmount = parseDecimal(cellByAliases(row, "\u6b20\u8d39\u91d1\u989d", "\u6b20\u8d39\u5408\u8ba1"));
            String remark = trimToNull(cellByAliases(row, "\u5907\u6ce8"));
            if (no == null || !seen.add(no)) {
                result.setSkippedCount(result.getSkippedCount() + 1);
                continue;
            }
            WaterOutageDtos.AccountItem item = new WaterOutageDtos.AccountItem();
            item.setAccountNo(no);
            item.setAccountName(name);
            item.setMeterNo(meterNo);
            item.setAddress(address);
            item.setPhone(phone);
            item.setArrearsMonths(arrearsMonths);
            item.setArrearsPeriod(arrearsPeriod);
            item.setArrearsAmount(arrearsAmount);
            item.setRemark(remark);
            accounts.add(item);
        }
        result.setValidCount(accounts.size());
        result.setAccounts(accounts);
        return result;
    }

    private static List<Map<String, String>> readImportRowsByHeader(MultipartFile file) throws Exception {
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
                // no-op
            }
        }).sheet().doRead();
        return rows;
    }

    /** 去掉表头末尾 * / 空白，便于模板「户号*」与营收「户号」互通。 */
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

    private static String cellByAliases(Map<String, String> row, String... aliases) {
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

    @Transactional(rollbackFor = Exception.class)
    public WaterOutageDtos.NoticeView importAccounts(Long id, MultipartFile file) {
        WaterOutageNotice entity = require(id);
        assertMutable(entity);
        if (!EDITABLE.contains(entity.getStatus())) {
            throw new ServiceException("\u5f53\u524d\u72b6\u6001\u4e0d\u53ef\u5bfc\u5165\u6237\u53f7");
        }
        if (!"PLANNED".equals(entity.getTemplateCode()) && !"TEMPORARY".equals(entity.getTemplateCode())) {
            throw new ServiceException("\u4ec5\u8ba1\u5212/\u4e34\u65f6\u505c\u6c34\u53ef\u5bfc\u5165\u6237\u53f7");
        }
        WaterOutageDtos.ImportResult parsed = parseImport(file);
        replaceAccounts(id, parsed.getAccounts());
        refreshAccountCount(id);
        return toView(require(id), true);
    }

    public WaterOutageDtos.MapUrlView mapUrl() {
        WaterOutageDtos.MapUrlView view = new WaterOutageDtos.MapUrlView();
        if (gisAffectedUsersClient.isConfigured()) {
            view.setConfigured(true);
            view.setSource("GIS");
            try {
                String gisUrl = gisAffectedUsersClient.buildIframeUrl();
                if (StringUtils.isNotBlank(gisUrl)) {
                    view.setMapUrl(gisUrl);
                    return view;
                }
                view.setMessage("GIS configured but iframe URL is empty");
                return view;
            } catch (ServiceException ex) {
                // Intranet GIS often unreachable from app host; keep form usable with manual scope/accounts.
                view.setMapUrl("");
                view.setMessage(ex.getMessage());
                return view;
            }
        }
        String url = resolveOutageMapUrl();
        view.setMapUrl(url);
        view.setConfigured(StringUtils.isNotBlank(url));
        view.setSource(StringUtils.isNotBlank(url) ? "LEGACY" : null);
        return view;
    }

    /** Hotline lookup: arrears ledger first, then planned/temporary notices. */
    public WaterDtos.OutageResult findActiveForAccount(String accountNo) {
        if (!StringUtils.isNotBlank(accountNo)) {
            return null;
        }
        String no = accountNo.trim();
        WaterDtos.OutageResult arrears = waterArrearsOutageService.findActiveForAccount(no);
        if (arrears != null && Boolean.TRUE.equals(arrears.getHasOutage())) {
            return arrears;
        }
        List<WaterOutageAccount> hits = accountMapper.selectList(Wrappers.<WaterOutageAccount>lambdaQuery()
            .eq(WaterOutageAccount::getAccountNo, no)
            .orderByDesc(WaterOutageAccount::getId)
            .last("LIMIT 20"));
        for (WaterOutageAccount hit : hits) {
            WaterOutageNotice notice = noticeMapper.selectById(hit.getNoticeId());
            if (notice != null
                && !"ARREARS".equals(notice.getTemplateCode())
                && "ACTIVE".equals(notice.getStatus())
                && started(notice)) {
                return toOutageResult(notice, no);
            }
        }
        return null;
    }

    /** 户号命中已生效但尚未开始的停水通知。 */
    public WaterDtos.OutageResult findUpcomingForAccount(String accountNo) {
        if (!StringUtils.isNotBlank(accountNo)) {
            return null;
        }
        String no = accountNo.trim();
        List<WaterOutageAccount> hits = accountMapper.selectList(Wrappers.<WaterOutageAccount>lambdaQuery()
            .eq(WaterOutageAccount::getAccountNo, no)
            .orderByDesc(WaterOutageAccount::getId)
            .last("LIMIT 20"));
        WaterOutageNotice latest = null;
        for (WaterOutageAccount hit : hits) {
            WaterOutageNotice notice = noticeMapper.selectById(hit.getNoticeId());
            if (notice == null
                || "ARREARS".equals(notice.getTemplateCode())
                || !"ACTIVE".equals(notice.getStatus())
                || started(notice)) {
                continue;
            }
            if (latest == null || (notice.getStartTime() != null
                && (latest.getStartTime() == null || notice.getStartTime().before(latest.getStartTime())))) {
                latest = notice;
            }
        }
        return latest == null ? null : toUpcomingResult(latest, no);
    }

    /** 户号命中已复水通知时返回复水说明，不再按当前停水处理。 */
    public WaterDtos.OutageResult findRestoredForAccount(String accountNo) {
        if (!StringUtils.isNotBlank(accountNo)) {
            return null;
        }
        String no = accountNo.trim();
        List<WaterOutageAccount> hits = accountMapper.selectList(Wrappers.<WaterOutageAccount>lambdaQuery()
            .eq(WaterOutageAccount::getAccountNo, no)
            .orderByDesc(WaterOutageAccount::getId)
            .last("LIMIT 20"));
        WaterOutageNotice latest = null;
        for (WaterOutageAccount hit : hits) {
            WaterOutageNotice notice = noticeMapper.selectById(hit.getNoticeId());
            if (notice == null || "ARREARS".equals(notice.getTemplateCode())
                || (!"RESTORED".equals(notice.getStatus()) && !"ARCHIVED".equals(notice.getStatus()))) {
                continue;
            }
            if (!recentlyRestored(notice)) {
                continue;
            }
            if (latest == null || restoreMoment(notice).after(restoreMoment(latest))) {
                latest = notice;
            }
        }
        if (latest == null) {
            return null;
        }
        if (!StringUtils.isNotBlank(latest.getRestoreAnnounceBody())) {
            latest.setRestoreAnnounceBody(buildRestoreAnnounceBody(latest));
        }
        return toRestoredResult(latest, no);
    }

    private boolean recentlyRestored(WaterOutageNotice notice) {
        Date moment = restoreMoment(notice);
        return moment != null && moment.after(new Date(System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000));
    }

    private Date restoreMoment(WaterOutageNotice notice) {
        if (notice.getRestoredAt() != null) {
            return notice.getRestoredAt();
        }
        if (notice.getUpdateTime() != null) {
            return notice.getUpdateTime();
        }
        return notice.getEndTime();
    }

    private void applyRequest(WaterOutageNotice entity, WaterOutageDtos.SaveRequest request, boolean creating) {
        if (request == null) {
            throw new ServiceException("\u7f3a\u5c11\u505c\u6c34\u901a\u77e5\u5185\u5bb9");
        }
        String template = creating
            ? requireTemplate(request.getTemplateCode())
            : entity.getTemplateCode();
        if (creating) {
            entity.setTemplateCode(template);
            if ("PLANNED".equals(template)) {
                entity.setVisibility("EXTERNAL");
                entity.setPublishStatus("UNPUBLISHED");
            } else {
                entity.setVisibility("INTERNAL");
                entity.setPublishStatus("NONE");
            }
            entity.setRestorePublishStatus("NONE");
        }
        if ("TEMPORARY".equals(template)) {
            String sub = request.getSubTemplate() == null ? null : request.getSubTemplate().trim();
            if (!StringUtils.isNotBlank(sub) || !SUB_TEMPLATES.contains(sub)) {
                throw new ServiceException("\u8bf7\u9009\u62e9\u4e34\u65f6\u505c\u6c34\u5b50\u6a21\u677f");
            }
            entity.setSubTemplate(sub);
        } else if (creating) {
            entity.setSubTemplate(null);
        }
        String title = trimToNull(request.getTitle());
        if (!StringUtils.isNotBlank(title)) {
            title = defaultTitle(template, request.getSubTemplate());
        }
        entity.setTitle(title);
        entity.setReason(trimToNull(request.getReason()));
        entity.setSourceUnit(trimToNull(request.getSourceUnit()));
        entity.setStartTime(parseDate(request.getStartTime()));
        entity.setEndTime(parseDate(request.getEndTime()));
        entity.setExpectedHours(request.getExpectedHours());
        entity.setImpactScope(trimToNull(request.getImpactScope()));
        entity.setGeomJson(trimToNull(request.getGeomJson()));
        entity.setEmergencyPointsJson(JsonUtils.toJsonString(
            request.getEmergencyPoints() == null ? List.of() : request.getEmergencyPoints().stream()
                .filter(StringUtils::isNotBlank).map(String::trim).toList()));
        if ("PLANNED".equals(template)) {
            List<String> tips = request.getWarmTips() == null || request.getWarmTips().isEmpty()
                ? defaultWarmTips()
                : request.getWarmTips().stream().filter(StringUtils::isNotBlank).map(String::trim).toList();
            entity.setWarmTipsJson(JsonUtils.toJsonString(tips));
            String body = trimToNull(request.getAnnounceBody());
            entity.setAnnounceBody(body == null ? buildAnnounceBody(entity) : body);
            if (!StringUtils.isNotBlank(entity.getPublishStatus()) || "NONE".equals(entity.getPublishStatus())) {
                entity.setPublishStatus("UNPUBLISHED");
            }
            entity.setVisibility("EXTERNAL");
        } else {
            entity.setWarmTipsJson(null);
            entity.setAnnounceBody(null);
            entity.setPublishStatus("NONE");
            entity.setVisibility("INTERNAL");
            entity.setPublishedAt(null);
        }
        entity.setExtraJson(request.getExtra() == null ? null : JsonUtils.toJsonString(request.getExtra()));
        if (StringUtils.isNotBlank(request.getStatus())) {
            String st = request.getStatus().trim();
            if (!Set.of("DRAFT", "ACTIVE").contains(st)) {
                throw new ServiceException("\u4fdd\u5b58\u72b6\u6001\u4ec5\u652f\u6301\u8349\u7a3f/\u751f\u6548");
            }
            entity.setStatus(st);
        }
        if (entity.getAccountCount() == null) {
            entity.setAccountCount(0);
        }
    }

    private void validateForActivate(WaterOutageNotice entity) {
        if (!StringUtils.isNotBlank(entity.getTitle())) {
            throw new ServiceException("\u8bf7\u586b\u5199\u6807\u9898");
        }
        if ("PLANNED".equals(entity.getTemplateCode()) && !StringUtils.isNotBlank(entity.getImpactScope())
            && !StringUtils.isNotBlank(entity.getGeomJson())) {
            throw new ServiceException("\u8ba1\u5212\u505c\u6c34\u9700\u8981\u5f71\u54cd\u8303\u56f4\u6216\u5730\u56fe\u51e0\u4f55");
        }
        if ("PLANNED".equals(entity.getTemplateCode()) && countAccounts(entity.getId()) <= 0) {
            throw new ServiceException("\u8ba1\u5212\u505c\u6c34\u751f\u6548\u524d\u9700\u8981\u6237\u53f7\u540d\u5355");
        }
        if ("TEMPORARY".equals(entity.getTemplateCode()) && !StringUtils.isNotBlank(entity.getSubTemplate())) {
            throw new ServiceException("\u4e34\u65f6\u505c\u6c34\u9700\u8981\u5b50\u6a21\u677f");
        }
        if ("ARREARS".equals(entity.getTemplateCode())) {
            if (!StringUtils.isNotBlank(entity.getTitle())) {
                throw new ServiceException("\u8bf7\u586b\u5199\u6807\u9898");
            }
            if (!StringUtils.isNotBlank(entity.getReason())) {
                throw new ServiceException("\u8bf7\u586b\u5199\u6279\u6b21\u5907\u6ce8");
            }
            if (entity.getStartTime() == null) {
                throw new ServiceException("\u8bf7\u9009\u62e9\u505c\u6c34\u5f00\u59cb\u65f6\u95f4");
            }
            Long cnt = accountMapper.selectCount(Wrappers.<WaterOutageAccount>lambdaQuery()
                .eq(WaterOutageAccount::getNoticeId, entity.getId()));
            if (cnt == null || cnt == 0) {
                throw new ServiceException("\u6b20\u8d39\u505c\u6c34\u9700\u8981\u5bfc\u5165\u6237\u53f7");
            }
        }
    }

    private void replaceAccounts(Long noticeId, List<WaterOutageDtos.AccountItem> accounts) {
        accountMapper.delete(Wrappers.<WaterOutageAccount>lambdaQuery().eq(WaterOutageAccount::getNoticeId, noticeId));
        if (accounts == null || accounts.isEmpty()) {
            return;
        }
        Set<String> seen = new HashSet<>();
        List<WaterOutageAccount> rows = new ArrayList<>(accounts.size());
        for (WaterOutageDtos.AccountItem item : accounts) {
            if (item == null || !StringUtils.isNotBlank(item.getAccountNo())) {
                continue;
            }
            String no = item.getAccountNo().trim();
            if (!seen.add(no)) {
                continue;
            }
            WaterOutageAccount row = new WaterOutageAccount();
            row.setNoticeId(noticeId);
            row.setAccountNo(no);
            row.setAccountName(trimToNull(item.getAccountName()));
            row.setMeterNo(trimToNull(item.getMeterNo()));
            row.setAddress(trimToNull(item.getAddress()));
            row.setPhone(trimToNull(item.getPhone()));
            row.setArrearsMonths(item.getArrearsMonths());
            row.setArrearsPeriod(trimToNull(item.getArrearsPeriod()));
            row.setArrearsAmount(item.getArrearsAmount());
            row.setRemark(trimToNull(item.getRemark()));
            rows.add(row);
        }
        // GIS 一次圈选可能上千户，批量写入
        if (!rows.isEmpty()) {
            accountMapper.insertBatch(rows, 500);
        }
    }

    private void refreshAccountCount(Long noticeId) {
        Long cnt = accountMapper.selectCount(Wrappers.<WaterOutageAccount>lambdaQuery()
            .eq(WaterOutageAccount::getNoticeId, noticeId));
        WaterOutageNotice patch = new WaterOutageNotice();
        patch.setId(noticeId);
        patch.setAccountCount(cnt == null ? 0 : cnt.intValue());
        noticeMapper.updateById(patch);
    }

    private WaterOutageNotice require(Long id) {
        WaterOutageNotice entity = noticeMapper.selectById(id);
        if (entity == null) {
            throw new ServiceException("\u505c\u6c34\u901a\u77e5\u4e0d\u5b58\u5728");
        }
        return entity;
    }

    private String nextNoticeNo() {
        String prefix = LocalDate.now(ZONE).format(DateTimeFormatter.BASIC_ISO_DATE);
        String latest = noticeMapper.findLatestNoticeNo(TenantHelper.getTenantId(), prefix);
        int seq = 1;
        if (StringUtils.isNotBlank(latest) && latest.length() > prefix.length()) {
            try {
                seq = Integer.parseInt(latest.substring(prefix.length())) + 1;
            } catch (NumberFormatException ignored) {
                seq = 1;
            }
        }
        return prefix + String.format("%02d", seq);
    }

    private void assertMutable(WaterOutageNotice entity) {
        if (entity != null && "ARCHIVED".equals(entity.getStatus())) {
            throw new ServiceException("已归档通知不可再更改");
        }
    }

    private WaterOutageDtos.NoticeView toView(WaterOutageNotice entity, boolean withAccounts) {
        WaterOutageDtos.NoticeView view = new WaterOutageDtos.NoticeView();
        view.setId(entity.getId());
        view.setNoticeNo(entity.getNoticeNo());
        view.setTemplateCode(entity.getTemplateCode());
        view.setTemplateLabel(templateLabel(entity.getTemplateCode()));
        view.setSubTemplate(entity.getSubTemplate());
        view.setTitle(entity.getTitle());
        view.setReason(entity.getReason());
        view.setSourceUnit(entity.getSourceUnit());
        view.setStartTime(formatDate(entity.getStartTime()));
        view.setEndTime(formatDate(entity.getEndTime()));
        view.setExpectedHours(entity.getExpectedHours());
        view.setImpactScope(entity.getImpactScope());
        view.setGeomJson(entity.getGeomJson());
        view.setEmergencyPoints(readStringList(entity.getEmergencyPointsJson()));
        view.setAnnounceBody(entity.getAnnounceBody());
        List<String> tips = readStringList(entity.getWarmTipsJson());
        if (tips.isEmpty() && "PLANNED".equals(entity.getTemplateCode())) {
            tips = defaultWarmTips();
        }
        view.setWarmTips(tips);
        view.setPublishStatus(entity.getPublishStatus());
        view.setPublishStatusLabel(publishStatusLabel(entity.getPublishStatus()));
        view.setPublishedAt(formatDate(entity.getPublishedAt()));
        view.setVisibility(entity.getVisibility());
        view.setVisibilityLabel(visibilityLabel(entity.getVisibility()));
        view.setCanPublish("PLANNED".equals(entity.getTemplateCode())
            && "ACTIVE".equals(entity.getStatus())
            && !"PUBLISHED".equals(entity.getPublishStatus()));
        view.setStatus(entity.getStatus());
        boolean pending = isPending(entity);
        boolean expired = isExpired(entity);
        view.setPending(pending);
        view.setExpired(expired);
        view.setStatusLabel(displayStatusLabel(entity, pending, expired));
        view.setRestoredAt(formatDate(entity.getRestoredAt()));
        view.setRestoreMode(entity.getRestoreMode());
        view.setRestoreModeLabel(restoreModeLabel(entity.getRestoreMode()));
        view.setRestoreAnnounceBody(entity.getRestoreAnnounceBody());
        view.setRestorePublishStatus(entity.getRestorePublishStatus());
        view.setRestorePublishedAt(formatDate(entity.getRestorePublishedAt()));
        view.setExtra(readMap(entity.getExtraJson()));
        view.setAccountCount(entity.getAccountCount() == null ? 0 : entity.getAccountCount());
        view.setAccountsIncomplete("TEMPORARY".equals(entity.getTemplateCode())
            && "ACTIVE".equals(entity.getStatus())
            && (entity.getAccountCount() == null || entity.getAccountCount() <= 0));
        view.setCreateTime(formatDate(entity.getCreateTime()));
        view.setUpdateTime(formatDate(entity.getUpdateTime()));
        if (withAccounts) {
            List<WaterOutageAccount> rows = accountMapper.selectList(Wrappers.<WaterOutageAccount>lambdaQuery()
                .eq(WaterOutageAccount::getNoticeId, entity.getId())
                .orderByAsc(WaterOutageAccount::getId));
            view.setAccounts(rows.stream().map(r -> {
                WaterOutageDtos.AccountItem item = new WaterOutageDtos.AccountItem();
                item.setAccountNo(r.getAccountNo());
                item.setAccountName(r.getAccountName());
                item.setMeterNo(r.getMeterNo());
                item.setAddress(r.getAddress());
                item.setPhone(r.getPhone());
                item.setArrearsMonths(r.getArrearsMonths());
                item.setArrearsPeriod(r.getArrearsPeriod());
                item.setArrearsAmount(r.getArrearsAmount());
                item.setRemark(r.getRemark());
                return item;
            }).toList());
            view.setAccountCount(view.getAccounts().size());
            view.setAccountsIncomplete("TEMPORARY".equals(entity.getTemplateCode())
                && "ACTIVE".equals(entity.getStatus())
                && view.getAccounts().isEmpty());
        }
        return view;
    }

    private WaterDtos.OutageResult toOutageResult(WaterOutageNotice notice, String accountNo) {
        WaterDtos.OutageResult result = new WaterDtos.OutageResult();
        result.setAccountNo(accountNo);
        result.setHasOutage(true);
        result.setOutageType(templateLabel(notice.getTemplateCode()));
        result.setReason(notice.getReason());
        result.setStartTime(formatDate(notice.getStartTime()));
        result.setExpectedRestoreTime(formatDate(notice.getEndTime()));
        result.setImpactScope(notice.getImpactScope());
        List<String> points = readStringList(notice.getEmergencyPointsJson());
        result.setEmergencyWaterPoints(points.isEmpty() ? null : String.join("\uff1b", points));
        result.setSourceUnit(notice.getSourceUnit());
        result.setVisibility(notice.getVisibility());
        result.setAnnounceBody(notice.getAnnounceBody());
        List<String> tips = readStringList(notice.getWarmTipsJson());
        result.setWarmTips(tips);
        result.setPublished("PUBLISHED".equals(notice.getPublishStatus()));
        result.setRestored(false);
        result.setUpcoming(false);
        return result;
    }

    private WaterDtos.OutageResult toUpcomingResult(WaterOutageNotice notice, String accountNo) {
        WaterDtos.OutageResult result = toOutageResult(notice, accountNo);
        result.setHasOutage(false);
        result.setUpcoming(true);
        return result;
    }

    private WaterDtos.OutageResult toRestoredResult(WaterOutageNotice notice, String accountNo) {
        WaterDtos.OutageResult result = new WaterDtos.OutageResult();
        result.setAccountNo(accountNo);
        result.setHasOutage(false);
        result.setRestored(true);
        result.setOutageType(templateLabel(notice.getTemplateCode()));
        result.setReason(notice.getReason());
        result.setStartTime(formatDate(notice.getStartTime()));
        result.setExpectedRestoreTime(formatDate(notice.getEndTime()));
        result.setRestoredAt(formatDate(notice.getRestoredAt()));
        result.setImpactScope(notice.getImpactScope());
        result.setSourceUnit(notice.getSourceUnit());
        result.setVisibility(notice.getVisibility());
        result.setAnnounceBody(notice.getRestoreAnnounceBody());
        result.setRestoreAnnounceBody(notice.getRestoreAnnounceBody());
        result.setPublished("PUBLISHED".equals(notice.getRestorePublishStatus()));
        return result;
    }

    private String buildRestoreAnnounceBody(WaterOutageNotice entity) {
        StringBuilder sb = new StringBuilder();
        sb.append("尊敬的自来水用户：\n");
        sb.append(StringUtils.isNotBlank(entity.getTitle()) ? entity.getTitle().trim() : "停水");
        sb.append("已恢复供水。\n");
        if (entity.getRestoredAt() != null) {
            sb.append("复水时间：").append(formatDate(entity.getRestoredAt())).append('\n');
        }
        if (StringUtils.isNotBlank(entity.getImpactScope())) {
            sb.append("复水区域：").append(entity.getImpactScope().trim()).append('\n');
        }
        sb.append("请先打开水龙头排放管内空气和杂质，确认水质正常后再使用。");
        if (StringUtils.isNotBlank(entity.getSourceUnit())) {
            sb.append('\n').append(entity.getSourceUnit().trim());
        }
        return sb.toString().trim();
    }

    private static String restoreModeLabel(String mode) {
        return switch (mode == null ? "" : mode) {
            case "AUTO" -> "超时自动复水";
            case "MANUAL" -> "人工复水";
            default -> mode;
        };
    }

    private static List<String> defaultWarmTips() {
        List<String> tips = new ArrayList<>();
        tips.add("\u505c\u6c34\u533a\u57df\u5185\u7528\u6237\u8bf7\u63d0\u524d\u50a8\u6c34\uff0c\u5907\u8db3\u751f\u6d3b\u7528\u6c34\u3002");
        tips.add("\u516c\u544a\u65f6\u95f4\u4e3a\u516c\u53f8\u542f\u95ed\u4e3b\u7ba1\u9600\u95e8\u65f6\u95f4\uff1b\u6709\u4e8c\u6b21\u52a0\u538b\u8bbe\u65bd\u7684\u697c\u5b87\u5b9e\u9645\u901a\u505c\u6c34\u65f6\u95f4\u53ef\u80fd\u6709\u6240\u4e0d\u540c\u3002");
        tips.add("\u505c\u6c34\u671f\u95f4\u8bf7\u5173\u95ed\u5404\u7c7b\u6c34\u9f99\u5934\u53ca\u7528\u6c34\u8bbe\u65bd\uff0c\u4ee5\u514d\u901a\u6c34\u540e\u8dd1\u5192\u6ef4\u6f0f\u3002");
        tips.add("\u5e02\u653f\u3001\u7eff\u5316\u7b49\u5355\u4f4d\u8bf7\u505c\u6b62\u4f7f\u7528\u5e02\u653f\u6d88\u706b\u6813\u53d6\u6c34\uff0c\u6700\u5927\u9650\u5ea6\u51cf\u5c11\u5bf9\u7528\u6237\u5f71\u54cd\u3002");
        tips.add("\u5982\u6709\u7591\u95ee\u8bf7\u62e8\u6253\u670d\u52a1\u70ed\u7ebf 0971-8112112\u3002");
        tips.add("\u4e3a\u4fdd\u969c\u57fa\u672c\u751f\u6d3b\u9700\u6c42\uff0c\u516c\u53f8\u5c06\u8bbe\u7f6e\u56fa\u5b9a\u5e94\u6025\u53d6\u6c34\u70b9\u3002");
        return tips;
    }

    private String buildAnnounceBody(WaterOutageNotice entity) {
        StringBuilder sb = new StringBuilder();
        sb.append("\u5c0a\u656c\u7684\u81ea\u6765\u6c34\u7528\u6237\uff1a\n");
        if (StringUtils.isNotBlank(entity.getReason())) {
            sb.append(entity.getReason().trim());
        } else {
            sb.append("\u4e3a\u63d0\u9ad8\u4f9b\u6c34\u7a33\u5b9a\u6027\u53ca\u8c03\u538b\u80fd\u529b\uff0c\u6211\u516c\u53f8\u5c06\u5b9e\u65bd\u8ba1\u5212\u505c\u6c34\u4f5c\u4e1a\u3002");
        }
        sb.append('\n');
        if (entity.getStartTime() != null || entity.getEndTime() != null) {
            sb.append("\u505c\u6c34\u65f6\u6bb5\uff1a")
                .append(formatDate(entity.getStartTime()) == null ? "-" : formatDate(entity.getStartTime()))
                .append(" \u2014 ")
                .append(formatDate(entity.getEndTime()) == null ? "-" : formatDate(entity.getEndTime()))
                .append('\n');
        }
        if (StringUtils.isNotBlank(entity.getImpactScope())) {
            sb.append("\u505c\u6c34\u533a\u57df\uff1a").append(entity.getImpactScope().trim()).append('\n');
        }
        return sb.toString().trim();
    }

    private static String publishStatusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "PUBLISHED" -> "\u5df2\u53d1\u5e03";
            case "UNPUBLISHED" -> "\u672a\u53d1\u5e03";
            case "NONE" -> "\u4e0d\u5bf9\u5916";
            default -> status;
        };
    }

    private static String visibilityLabel(String visibility) {
        return switch (visibility == null ? "" : visibility) {
            case "EXTERNAL" -> "\u53ef\u5bf9\u5916";
            case "INTERNAL" -> "\u4ec5\u5bf9\u5185";
            default -> visibility;
        };
    }

    /** 已开始且尚未复水/作废，即仍按停水处理；预计恢复时间过后仍待人工复水。 */
    private boolean started(WaterOutageNotice notice) {
        Date now = new Date();
        return notice.getStartTime() == null || !notice.getStartTime().after(now);
    }

    private boolean isPending(WaterOutageNotice notice) {
        return notice != null
            && "ACTIVE".equals(notice.getStatus())
            && notice.getStartTime() != null
            && notice.getStartTime().after(new Date());
    }

    private boolean isExpired(WaterOutageNotice notice) {
        return notice != null
            && "ACTIVE".equals(notice.getStatus())
            && started(notice)
            && notice.getEndTime() != null
            && notice.getEndTime().before(new Date());
    }

    private String displayStatusLabel(WaterOutageNotice entity, boolean pending, boolean expired) {
        if (pending) {
            return "待开始";
        }
        if (expired) {
            return "待复水";
        }
        return statusLabel(entity.getStatus());
    }

    private long countAccounts(Long noticeId) {
        if (noticeId == null) {
            return 0;
        }
        Long cnt = accountMapper.selectCount(Wrappers.<WaterOutageAccount>lambdaQuery()
            .eq(WaterOutageAccount::getNoticeId, noticeId));
        return cnt == null ? 0 : cnt;
    }

    private String resolveOutageMapUrl() {
        WaterIntegrationConfig config = configMapper.selectOne(Wrappers.<WaterIntegrationConfig>lambdaQuery().last("LIMIT 1"));
        List<WaterDtos.EndpointConfig> endpoints = WaterDefaults.endpoints();
        if (config != null && StringUtils.isNotBlank(config.getEndpointsJson())) {
            try {
                List<WaterDtos.EndpointConfig> stored = JsonUtils.parseObject(config.getEndpointsJson(),
                    new TypeReference<List<WaterDtos.EndpointConfig>>() {
                    });
                if (stored != null && !stored.isEmpty()) {
                    Map<String, WaterDtos.EndpointConfig> map = new LinkedHashMap<>();
                    for (WaterDtos.EndpointConfig item : endpoints) {
                        map.put(item.getKey(), item);
                    }
                    for (WaterDtos.EndpointConfig item : stored) {
                        if (item != null && StringUtils.isNotBlank(item.getKey())) {
                            map.put(item.getKey(), item);
                        }
                    }
                    endpoints = new ArrayList<>(map.values());
                }
            } catch (Exception ignored) {
                // keep defaults
            }
        }
        for (WaterDtos.EndpointConfig item : endpoints) {
            if (item != null && "outageMap".equals(item.getKey()) && StringUtils.isNotBlank(item.getPath())) {
                return item.getPath().trim();
            }
        }
        return "";
    }

    private static String requireTemplate(String code) {
        if ("ARREARS".equals(code == null ? null : code.trim())) {
            throw new ServiceException("欠费停水请使用独立名单台账维护，不再通过停水通知录入");
        }
        if (!StringUtils.isNotBlank(code) || !TEMPLATES.contains(code.trim())) {
            throw new ServiceException("\u8bf7\u9009\u62e9\u505c\u6c34\u7c7b\u578b");
        }
        return code.trim();
    }

    private static String defaultTitle(String template, String sub) {
        return switch (template) {
            case "PLANNED" -> "\u8ba1\u5212\u505c\u6c34";
            case "TEMPORARY" -> "REPAIR_VALVE".equals(sub)
                ? "\u4e34\u65f6\u505c\u6c34-\u7ef4\u4fee\u5173\u9600"
                : "\u4e34\u65f6\u505c\u6c34-\u52a0\u538b\u7ad9\u6e05\u6d17";
            case "ARREARS" -> "\u6b20\u8d39\u505c\u6c34";
            default -> "\u505c\u6c34\u901a\u77e5";
        };
    }

    private static String templateLabel(String code) {
        return switch (code == null ? "" : code) {
            case "PLANNED" -> "\u8ba1\u5212\u505c\u6c34";
            case "TEMPORARY" -> "\u4e34\u65f6\u505c\u6c34";
            case "ARREARS" -> "\u6b20\u8d39\u505c\u6c34";
            default -> code;
        };
    }

    private static String statusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "DRAFT" -> "\u8349\u7a3f";
            case "ACTIVE" -> "\u751f\u6548\u4e2d";
            case "RESTORED" -> "已复水";
            case "ARCHIVED" -> "已归档";
            case "VOID" -> "\u5df2\u4f5c\u5e9f";
            default -> status;
        };
    }

    private static Date parseDate(String text) {
        if (!StringUtils.isNotBlank(text)) {
            return null;
        }
        try {
            LocalDateTime ldt = LocalDateTime.parse(text.trim(), DT);
            return Date.from(ldt.atZone(ZONE).toInstant());
        } catch (Exception e) {
            throw new ServiceException("\u65f6\u95f4\u683c\u5f0f\u9700\u4e3a yyyy-MM-dd HH:mm:ss");
        }
    }

    private static String formatDate(Date date) {
        if (date == null) {
            return null;
        }
        return DT.format(LocalDateTime.ofInstant(date.toInstant(), ZONE));
    }

    private static String trimToNull(String value) {
        if (!StringUtils.isNotBlank(value)) {
            return null;
        }
        return value.trim();
    }

    /** 户号/水表/电话：去掉 Excel 数值尾 .0，科学计数法还原为整数字符串。 */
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
            return new BigDecimal(text.replace(",", "").replace("\uffe5", "").replace("\u5143", "").trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static List<String> readStringList(String json) {
        if (!StringUtils.isNotBlank(json)) {
            return new ArrayList<>();
        }
        try {
            List<String> list = JsonUtils.parseObject(json, new TypeReference<List<String>>() {
            });
            return list == null ? new ArrayList<>() : new ArrayList<>(list);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static Map<String, Object> readMap(String json) {
        if (!StringUtils.isNotBlank(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> map = JsonUtils.parseObject(json, new TypeReference<Map<String, Object>>() {
            });
            return map == null ? new LinkedHashMap<>() : new LinkedHashMap<>(map);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }
}
