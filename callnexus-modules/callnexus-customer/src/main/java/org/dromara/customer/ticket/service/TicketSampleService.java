package org.dromara.customer.ticket.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.domain.FormFieldType;
import org.dromara.customer.form.domain.response.FormTemplateResponse;
import org.dromara.customer.form.service.FormTemplateApplicationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class TicketSampleService {
    private static final int BATCH_SIZE = 100;
    private static final String[] HEADERS = {"工单编号", "工单内容", "工单类别", "工单主题", "办理部门", "区域"};
    private static final String COLUMNS = """
        id, source_key, template_id, category_field, topic_field, original_category, original_topic,
        original_department, region, sample_text, category_value, topic_value, department_id,
        classification_approved, department_approved, withdrawn, version
        """;
    private final JdbcTemplate jdbc;
    private final FormTemplateApplicationService templates;
    private final PlatformTransactionManager transactionManager;

    public Page page(Long templateId, String sourceKey, String status, int page, int size) {
        int limit = Math.min(100, Math.max(1, size));
        Scope scope = scope(tenant(), templateId, sourceKey, status);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM cc_ticket_sample" + scope.where(), Long.class, scope.args().toArray());
        return new Page(total == null ? 0 : total, jdbc.query("SELECT " + COLUMNS + " FROM cc_ticket_sample" + scope.where()
            + " ORDER BY id DESC LIMIT ? OFFSET ?", (rs, row) -> read(rs),
            scope.params(limit, (long) (Math.max(1, page) - 1) * limit)));
    }

    private Scope scope(String tenant, Long templateId, String sourceKey, String status) {
        String where = " WHERE tenant_id = ?" + (templateId == null ? "" : " AND template_id = ?");
        List<Object> parameters = new ArrayList<>(List.of(tenant));
        if (templateId != null) parameters.add(templateId);
        String source = blankToNull(sourceKey);
        if (source != null) {
            where += " AND source_key IN (?, ?)";
            parameters.add(source);
            parameters.add("XLSX:" + source);
        }
        return new Scope(where + statusFilter(status), parameters);
    }

    private Scope batchScope(String tenant, Long templateId, String sourceKey, String status, String action) {
        Scope scope = scope(tenant, templateId, sourceKey, status);
        String eligible = switch (Objects.toString(action, "")) {
            case "CLASSIFY" -> "PENDING_CLASSIFICATION";
            case "DEPARTMENT" -> "PENDING_DEPARTMENT";
            default -> throw new ServiceException("未知批量审核操作");
        };
        return eligible.equals(status) ? scope : new Scope(scope.where() + statusFilter(eligible), scope.args());
    }

    public BatchPreview previewBatchScope(Long templateId, String sourceKey, String status, String action) {
        Scope scope = batchScope(tenant(), templateId, sourceKey, status, action);
        return jdbc.queryForObject(
            "SELECT COUNT(*) AS total, COALESCE(MAX(id), 0) AS upper_id FROM cc_ticket_sample" + scope.where(),
            (rs, row) -> new BatchPreview(rs.getLong("total"), rs.getString("upper_id")), scope.args().toArray());
    }

    public BatchSlice reviewBatchScope(ScopedBatchReview request) {
        if (request.afterId() == null || request.upperId() == null || request.afterId() < 0
            || request.upperId() <= 0 || request.afterId() > request.upperId()) {
            throw new ServiceException("批量审核范围无效，请重新预览");
        }
        String tenant = tenant();
        Scope scope = batchScope(tenant, request.templateId(), request.sourceKey(), request.status(), request.action());
        if (("CLASSIFY".equals(request.action()) && !request.redactionChecked())
            || ("DEPARTMENT".equals(request.action()) && !request.departmentChecked())) {
            throw new ServiceException("请确认已核对当前范围内的样本");
        }
        var candidates = jdbc.query("SELECT id, version, source_key FROM cc_ticket_sample" + scope.where()
                + " AND id > ? AND id <= ? ORDER BY id LIMIT ?",
            (rs, row) -> new BatchCandidate(new BatchItem(rs.getLong("id"), rs.getInt("version")), rs.getString("source_key")),
            scope.params(request.afterId(), request.upperId(), BATCH_SIZE + 1));
        boolean hasMore = candidates.size() > BATCH_SIZE;
        var selected = candidates.subList(0, Math.min(BATCH_SIZE, candidates.size()));
        var result = reviewItems(tenant, request.action(), request.redactionChecked(),
            selected.stream().map(BatchCandidate::item).toList(), scope);
        List<ScopedBatchFailure> failures = new ArrayList<>();
        for (int i = 0; i < result.rows().size(); i++) {
            BatchRow row = result.rows().get(i);
            if (!row.success()) failures.add(new ScopedBatchFailure(row.id(), selected.get(i).sourceKey(), row.message()));
        }
        Long nextId = selected.isEmpty() ? request.afterId() : selected.get(selected.size() - 1).item().id();
        return new BatchSlice(nextId.toString(), hasMore, result.success(), result.failed(), failures);
    }

    static String statusFilter(String status) {
        return switch (Objects.toString(status, "")) {
            case "" -> "";
            case "PENDING_CLASSIFICATION" -> " AND withdrawn = 0 AND classification_approved = 0";
            case "PENDING_DEPARTMENT" -> " AND withdrawn = 0 AND classification_approved = 1 AND department_approved = 0 AND source_key NOT LIKE 'SIMPLE:%'";
            case "APPROVED" -> " AND withdrawn = 0 AND classification_approved = 1 AND (department_approved = 1 OR source_key LIKE 'SIMPLE:%')";
            case "WITHDRAWN" -> " AND withdrawn = 1";
            default -> throw new ServiceException("未知的样本审核状态");
        };
    }

    public ImportResult preview(MultipartFile file, Long templateId, String categoryField, String topicField) {
        return scan(file, schema(templateId, categoryField, topicField), false);
    }

    @Transactional(rollbackFor = Exception.class)
    public ImportResult upload(MultipartFile file, Long templateId, String categoryField, String topicField) {
        return scan(file, schema(templateId, categoryField, topicField), true);
    }

    private ImportResult scan(MultipartFile file, Schema schema, boolean insert) {
        if (file.isEmpty() || file.getSize() > 10 * 1024 * 1024L) throw new ServiceException("请选择不超过 10 MB 的 XLSX 文件");
        String tenant = tenant();
        Map<String, String> departments = new HashMap<>();
        for (var dept : departments()) departments.merge(dept.name(), dept.id(), (first, second) -> "");
        int total = 0, invalid = 0, duplicates = 0, unresolved = 0, inserted = 0;
        List<PreviewRow> examples = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try (var input = file.getInputStream(); var book = new XSSFWorkbook(input)) {
            if (book.getNumberOfSheets() == 0) throw new ServiceException("没有可导入的工作表");
            var sheet = book.getSheetAt(0);
            if (sheet.getLastRowNum() > 10000) throw new ServiceException("每次最多导入 10000 行");
            var formatter = new DataFormatter();
            Map<String, Integer> columns = new HashMap<>();
            Row header = sheet.getRow(0);
            if (header == null) throw new ServiceException("首行缺少表头");
            header.forEach(cell -> columns.put(formatter.formatCellValue(cell).strip(), cell.getColumnIndex()));
            for (String column : HEADERS) if (!columns.containsKey(column)) throw new ServiceException("缺少列：" + column);
            List<String> sourceKeys = new ArrayList<>();
            for (Row row : sheet) {
                if (row.getRowNum() == 0) continue;
                String ref = cell(row, columns, formatter, "工单编号");
                if (!ref.isEmpty() && ref.length() <= 112) sourceKeys.add("XLSX:" + ref);
            }
            seen.addAll(existingSources(tenant, sourceKeys));
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;
                String ref = cell(row, columns, formatter, "工单编号");
                String content = cell(row, columns, formatter, "工单内容");
                if (ref.isEmpty() && content.isEmpty()) continue;
                total++;
                if (ref.isEmpty() || ref.length() > 112 || content.isEmpty() || content.length() > 6000) {
                    invalid++;
                    continue;
                }
                String key = "XLSX:" + ref;
                String category = cell(row, columns, formatter, "工单类别");
                String topic = cell(row, columns, formatter, "工单主题");
                String department = cell(row, columns, formatter, "办理部门");
                String region = cell(row, columns, formatter, "区域");
                if (List.of(category, topic, department, region).stream().anyMatch(value -> value.length() > 128)) {
                    invalid++;
                    continue;
                }
                if (!seen.add(key)) {
                    duplicates++;
                    continue;
                }
                String categoryValue = mapOption(schema.category().getOptions(), category, null);
                String topicValue = categoryValue == null ? null : mapOption(schema.topic().getOptions(), topic, categoryValue);
                String dept = departments.get(department);
                boolean needsMapping = categoryValue == null || topicValue == null || dept == null || dept.isBlank();
                if (needsMapping) unresolved++;
                if (examples.size() < 20) examples.add(new PreviewRow(i + 1, category, topic, department, needsMapping));
                if (insert) {
                    jdbc.update("""
                        INSERT INTO cc_ticket_sample (tenant_id, source_key, template_id, category_field, topic_field,
                            original_category, original_topic, original_department, region, sample_text,
                            category_value, topic_value, department_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, tenant, key, schema.templateId(), schema.category().getFieldCode(), schema.topic().getFieldCode(),
                        category, topic, department, region, redact(content), categoryValue, topicValue,
                        dept == null || dept.isBlank() ? null : Long.valueOf(dept));
                    inserted++;
                }
            }
        } catch (IOException | org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException exception) {
            throw new ServiceException("无法读取 XLSX 文件");
        } catch (org.springframework.dao.DuplicateKeyException exception) {
            throw new ServiceException("同一批历史工单正在被导入，请刷新预览后重试");
        }
        return new ImportResult(total, invalid, duplicates, unresolved, inserted, examples);
    }

    private Set<String> existingSources(String tenant, List<String> keys) {
        Set<String> existing = new HashSet<>();
        for (int start = 0; start < keys.size(); start += 500) {
            var chunk = keys.subList(start, Math.min(keys.size(), start + 500));
            List<Object> parameters = new ArrayList<>(List.of(tenant));
            parameters.addAll(chunk);
            existing.addAll(jdbc.queryForList("SELECT source_key FROM cc_ticket_sample WHERE tenant_id = ? AND source_key IN ("
                + String.join(",", Collections.nCopies(chunk.size(), "?")) + ")", String.class, parameters.toArray()));
        }
        return existing;
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, Change change) {
        String tenant = tenant();
        applyChange(tenant, id, lockSample(tenant, id), change);
    }

    public BatchResult reviewBatch(BatchReview request) {
        String action = Objects.toString(request.action(), "");
        if (!Set.of("CLASSIFY", "DEPARTMENT").contains(action)) throw new ServiceException("未知批量审核操作");
        if ("CLASSIFY".equals(action) && !request.redactionChecked()) throw new ServiceException("请先确认所有所选样本已检查脱敏");
        List<BatchItem> items = request.items();
        if (items == null || items.isEmpty() || items.size() > BATCH_SIZE) throw new ServiceException("请选择 1 至 100 条样本");
        Set<Long> ids = new HashSet<>();
        if (items.stream().anyMatch(item -> item == null || item.id() == null || item.id() <= 0
            || item.version() == null || item.version() < 0 || !ids.add(item.id()))) {
            throw new ServiceException("样本编号或版本无效，或有重复选择");
        }
        return reviewItems(tenant(), action, request.redactionChecked(), items, null);
    }

    private BatchResult reviewItems(String tenant, String action, boolean redactionChecked, List<BatchItem> items, Scope scope) {
        var transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        List<BatchRow> results = new ArrayList<>();
        for (BatchItem item : items) {
            String identifier = item.id().toString();
            try {
                transaction.executeWithoutResult(status -> {
                    Sample current = scope == null ? lockSample(tenant, item.id()) : jdbc.query(
                        "SELECT " + COLUMNS + " FROM cc_ticket_sample" + scope.where() + " AND id = ? FOR UPDATE",
                        (rs, row) -> read(rs), scope.params(item.id())).stream().findFirst()
                        .orElseThrow(() -> new ServiceException("样本已不符合审核范围，请刷新后查看"));
                    applyChange(tenant, item.id(), current, new Change(item.version(), action, current.sampleText(),
                        current.categoryValue(), current.topicValue(), current.departmentId(), redactionChecked));
                });
                results.add(new BatchRow(identifier, true, "已审核"));
            } catch (ServiceException exception) {
                results.add(new BatchRow(identifier, false, exception.getMessage()));
            } catch (RuntimeException exception) {
                log.warn("工单样本批量审核失败，sampleId={}，action={}", item.id(), action, exception);
                results.add(new BatchRow(identifier, false, "审核失败，请稍后重试"));
            }
        }
        int success = (int) results.stream().filter(BatchRow::success).count();
        return new BatchResult(success, items.size() - success, results);
    }

    private Sample lockSample(String tenant, Long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM cc_ticket_sample WHERE tenant_id = ? AND id = ? FOR UPDATE",
            (rs, row) -> read(rs), tenant, id).stream().findFirst().orElseThrow(() -> new ServiceException("样本不存在"));
    }

    private void applyChange(String tenant, Long id, Sample before, Change change) {
        if (before.version() != change.version()) throw new ServiceException("样本已被修改，请刷新后重试");
        String action = Objects.toString(change.action(), "");
        boolean withdrawn = "WITHDRAW".equals(action);
        if (before.withdrawn() && !Set.of("REOPEN", "WITHDRAW").contains(action)) throw new ServiceException("请先恢复已撤回样本");
        if ("REOPEN".equals(action) && !before.withdrawn()) throw new ServiceException("只能恢复已撤回的样本");
        if (!Set.of("SAVE", "CLASSIFY", "DEPARTMENT", "WITHDRAW", "REOPEN").contains(action)) throw new ServiceException("未知审核操作");
        boolean statusOnly = withdrawn || "REOPEN".equals(action);
        String body = statusOnly ? before.sampleText() : redact(Objects.toString(change.sampleText(), "").strip());
        String category = statusOnly ? before.categoryValue() : blankToNull(change.categoryValue());
        String topic = statusOnly ? before.topicValue() : blankToNull(change.topicValue());
        String dept = statusOnly ? before.departmentId() : blankToNull(change.departmentId());
        if (before.sourceKey().startsWith("SIMPLE:") && (dept != null || "DEPARTMENT".equals(action))) {
            throw new ServiceException("简易工单样本仅用于分类，不参与部门推荐");
        }
        if (body.isBlank() || body.length() > 6000) throw new ServiceException("请填写不超过 6000 字的脱敏样本内容");
        boolean labelsChanged = !Objects.equals(body, before.sampleText()) || !Objects.equals(category, before.categoryValue())
            || !Objects.equals(topic, before.topicValue());
        boolean classificationApproved = before.classificationApproved() && !labelsChanged && !statusOnly;
        boolean departmentApproved = before.departmentApproved() && classificationApproved && Objects.equals(dept, before.departmentId()) && !statusOnly;
        if (!statusOnly) {
            Schema schema = schema(Long.valueOf(before.templateId()), before.categoryField(), before.topicField());
            if (category != null && !hasValue(schema.category().getOptions(), category, null)
                || topic != null && (category == null || !hasValue(schema.topic().getOptions(), topic, category))) {
                throw new ServiceException("工单类别与主题不符合模板选项");
            }
            if (dept != null && departments().stream().noneMatch(value -> value.id().equals(dept))) {
                throw new ServiceException("请选择当前租户已启用的系统部门");
            }
            if ("CLASSIFY".equals(action)) {
                if (category == null || topic == null || !change.redactionChecked()) throw new ServiceException("请确认脱敏，并补齐类别和主题");
                classificationApproved = true;
            }
            if ("DEPARTMENT".equals(action)) {
                if (!classificationApproved || dept == null) throw new ServiceException("请先审核类别和主题，再确认实际主办部门");
                departmentApproved = true;
            }
        }
        jdbc.update("""
            UPDATE cc_ticket_sample SET sample_text=?, category_value=?, topic_value=?, department_id=?,
                classification_approved=?, department_approved=?, withdrawn=?, version=version+1 WHERE tenant_id=? AND id=?
            """, body, category, topic, dept == null ? null : Long.valueOf(dept), classificationApproved, departmentApproved, withdrawn, tenant, id);
        jdbc.update("""
            INSERT INTO cc_ticket_sample_revision (tenant_id, sample_id, version, action_name, operator_id, snapshot_json)
            VALUES (?, ?, ?, ?, ?, ?)
            """, tenant, id, before.version() + 1, action, LoginHelper.getUserId(), JsonUtils.toJsonString(before));
    }

    public List<Department> departments() {
        return jdbc.query("SELECT dept_id, dept_name FROM sys_dept WHERE tenant_id=? AND del_flag='0' AND status='0' ORDER BY dept_name",
            (rs, row) -> new Department(rs.getString(1), rs.getString(2)), tenant());
    }

    private Schema schema(Long id, String categoryCode, String topicCode) {
        var template = templates.get(id);
        if (template == null || template.getBusinessType() != FormBusinessType.TICKET || !Boolean.TRUE.equals(template.getEnabled())) {
            throw new ServiceException("请选择已启用的工单模板");
        }
        var category = selectField(template, categoryCode);
        var topic = selectField(template, topicCode);
        if (!category.getFieldCode().equals(topic.getParentFieldCode())) throw new ServiceException("主题必须联动所选类别字段");
        return new Schema(id, category, topic);
    }

    private FormTemplateResponse.FieldResponse selectField(FormTemplateResponse template, String code) {
        return template.getFields().stream().filter(field -> field.getFieldCode().equals(code)
            && field.getFieldType() == FormFieldType.SELECT && !Boolean.FALSE.equals(field.getEnabled()))
            .findFirst().orElseThrow(() -> new ServiceException("类别和主题必须是已启用的下拉单选"));
    }

    static String mapOption(List<FormTemplateResponse.OptionResponse> options, String text, String parent) {
        if (text.isBlank()) return null;
        List<String> matched = options.stream().filter(option -> text.equals(option.getLabel()) || text.equals(option.getValue()))
            .filter(option -> allowedParent(option, parent)).map(FormTemplateResponse.OptionResponse::getValue).distinct().toList();
        return matched.size() == 1 ? matched.get(0) : null;
    }

    private static boolean hasValue(List<FormTemplateResponse.OptionResponse> options, String value, String parent) {
        return options.stream().anyMatch(option -> value.equals(option.getValue()) && allowedParent(option, parent));
    }

    private static boolean allowedParent(FormTemplateResponse.OptionResponse option, String parent) {
        return parent == null || option.getParentOptionValues() != null && option.getParentOptionValues().contains(parent);
    }

    static String redact(String text) {
        return text.replaceAll("(?<!\\d)1[3-9]\\d{9}(?!\\d)", "[号码已遮蔽]")
            .replaceAll("(?<!\\d)\\d{17}[0-9Xx](?![0-9Xx])", "[编号已遮蔽]")
            .replaceAll("((?:户号|联系电话|回电号码|手机)[：:]?\\s*)[0-9-]{6,}", "$1[号码已遮蔽]");
    }

    private static String cell(Row row, Map<String, Integer> indexes, DataFormatter format, String name) {
        var cell = row.getCell(indexes.get(name));
        return cell == null || cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA
            ? "" : format.formatCellValue(cell).strip();
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value.strip(); }
    private static String tenant() {
        String tenant = TenantHelper.getTenantId();
        if (tenant == null || tenant.isBlank()) throw new ServiceException("缺少租户上下文");
        return tenant;
    }

    private static Sample read(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Sample(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
            rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13),
            rs.getBoolean(14), rs.getBoolean(15), rs.getBoolean(16), rs.getInt(17));
    }

    private record Schema(Long templateId, FormTemplateResponse.FieldResponse category, FormTemplateResponse.FieldResponse topic) { }
    public record Department(String id, String name) { }
    public record Page(long total, List<Sample> rows) { }
    public record PreviewRow(int row, String category, String topic, String department, boolean needsMapping) { }
    public record ImportResult(int total, int invalid, int duplicates, int unresolved, int inserted, List<PreviewRow> rows) { }
    public record Sample(String id, String sourceKey, String templateId, String categoryField, String topicField,
                         String originalCategory, String originalTopic, String originalDepartment, String region, String sampleText,
                         String categoryValue, String topicValue, String departmentId, boolean classificationApproved,
                         boolean departmentApproved, boolean withdrawn, int version) { }
    public record Change(int version, String action, String sampleText, String categoryValue, String topicValue,
                         String departmentId, boolean redactionChecked) { }
    public record BatchItem(Long id, Integer version) { }
    public record BatchReview(String action, boolean redactionChecked, List<BatchItem> items) { }
    public record BatchRow(String id, boolean success, String message) { }
    public record BatchResult(int success, int failed, List<BatchRow> rows) { }
    private record Scope(String where, List<Object> args) {
        Object[] params(Object... extra) {
            var all = new ArrayList<>(args);
            Collections.addAll(all, extra);
            return all.toArray();
        }
    }
    private record BatchCandidate(BatchItem item, String sourceKey) { }
    public record BatchPreview(long total, String upperId) { }
    public record ScopedBatchReview(Long templateId, String sourceKey, String status, String action,
                                    boolean redactionChecked, boolean departmentChecked, Long upperId, Long afterId) { }
    public record ScopedBatchFailure(String id, String sourceKey, String message) { }
    public record BatchSlice(String nextId, boolean hasMore, int success, int failed, List<ScopedBatchFailure> failures) { }
}
