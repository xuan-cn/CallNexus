package org.dromara.customer.ticket.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiModel;
import org.dromara.ai.domain.AiModelProvider;
import org.dromara.ai.mapper.AiModelMapper;
import org.dromara.ai.mapper.AiModelProviderMapper;
import org.dromara.ai.provider.EmbeddingProviderRegistry;
import org.dromara.ai.provider.EmbeddingRequest;
import org.dromara.ai.service.AiTicketBusinessContextProvider.ClassificationFields;
import org.dromara.ai.service.AiTicketBusinessContextProvider.ClassificationMatches;
import org.dromara.ai.service.AiTicketBusinessContextProvider.ClassificationSample;
import org.dromara.ai.vector.VectorPoint;
import org.dromara.ai.vector.VectorSearchHit;
import org.dromara.ai.vector.VectorStore;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.form.domain.FormBusinessType;
import org.redisson.api.RedissonClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class TicketSampleIndexService {
    private static final String ELIGIBLE = "classification_approved = 1 AND withdrawn = 0"
        + " AND category_value IS NOT NULL AND topic_value IS NOT NULL AND LEFT(source_key, 12) <> 'TEST_TICKET:'";
    private static final String SCOPED = " WHERE tenant_id = ? AND template_id = ?";
    private static final int INDEX_BATCH = 24;
    private static final int SEARCH_LIMIT = 40;
    private static final String INDEX_FORMAT = "1";
    private static final String APPROVAL_REQUIRED = "默认向量模型或服务商已变更，请重新确认数据使用范围";
    private static final String DUE = """
        (last_run_at IS NULL OR last_run_at < CURRENT_TIMESTAMP(3) - INTERVAL 30 SECOND
          OR (last_error IS NULL AND last_run_at < CURRENT_TIMESTAMP(3) - INTERVAL 3 SECOND))
        """;

    private final JdbcTemplate jdbc;
    private final AiModelMapper models;
    private final AiModelProviderMapper providers;
    private final EmbeddingProviderRegistry embeddings;
    private final VectorStore vectors;
    private final RedissonClient redis;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        new SynchronousQueue<>(), task -> {
            var thread = new Thread(task, "ticket-sample-index");
            thread.setDaemon(true);
            return thread;
        });

    public IndexStatus status(Long templateId) {
        String tenant = tenant();
        requireTemplate(templateId);
        Config config = config(tenant, templateId);
        ClassificationFields classification = config.enabled() ? classificationFields(templateId) : null;
        return jdbc.queryForObject("""
            SELECT COUNT(*) AS eligible,
                COALESCE(SUM(index_generation = ? AND indexed_version = version), 0) AS indexed
            FROM cc_ticket_sample
            """ + SCOPED + " AND " + ELIGIBLE,
            (rs, row) -> new IndexStatus(config.enabled(), rs.getLong("eligible"), rs.getLong("indexed"), config.error(),
                APPROVAL_REQUIRED.equals(config.error()), classification),
            config.generation(), tenant, templateId);
    }

    public ClassificationFields classificationFields(Long templateId) {
        if (templateId == null) return null;
        return jdbc.query("""
            SELECT draft_category_field, draft_topic_field FROM cc_ticket_sample_index_config
            """ + SCOPED + " AND enabled = 1 AND draft_category_field IS NOT NULL AND draft_topic_field IS NOT NULL",
            (rs, row) -> new ClassificationFields(rs.getString(1), rs.getString(2)), tenant(), templateId)
            .stream().findFirst().orElse(null);
    }

    public void configureClassification(Long templateId, boolean enabled, String category, String topic, boolean dataReviewed) {
        requireTemplate(templateId);
        String tenant = tenant();
        if (enabled) {
            if (!dataReviewed) throw new ServiceException("请确认允许使用配置的模型处理脱敏草稿摘要");
            Long valid = jdbc.queryForObject("""
                SELECT COUNT(*) FROM cc_form_field c
                JOIN cc_form_field t ON t.tenant_id = c.tenant_id AND t.template_id = c.template_id AND t.parent_field_code = c.field_code
                WHERE c.tenant_id = ? AND c.template_id = ? AND c.field_code = ? AND t.field_code = ?
                  AND c.field_type = 'SELECT' AND t.field_type = 'SELECT' AND c.parent_field_code IS NULL
                  AND c.enabled = 1 AND t.enabled = 1 AND c.ai_fill_enabled = 1 AND t.ai_fill_enabled = 1
                  AND c.deleted = 0 AND t.deleted = 0
                """, Long.class, tenant, templateId, category, topic);
            if (valid == null || valid == 0) throw new ServiceException("请选择允许 AI 填写且具备联动关系的类别及子主题字段");
        }
        int updated = jdbc.update("UPDATE cc_ticket_sample_index_config SET draft_category_field = ?, draft_topic_field = ?"
            + SCOPED + " AND enabled = 1", enabled ? category : null, enabled ? topic : null, tenant, templateId);
        if (enabled && updated == 0 && !new ClassificationFields(category, topic).equals(classificationFields(templateId))) {
            throw new ServiceException("请先开启样本索引");
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ClassificationMatches classificationSamples(Long templateId, ClassificationFields fields, String text) {
        if (!fields.equals(classificationFields(templateId))) return new ClassificationMatches("自动分类已关闭或字段配置已更改", List.of());
        var matches = find(templateId, text, "", "", fields.topicField(), fields.categoryField());
        if (!fields.equals(classificationFields(templateId))) return new ClassificationMatches("自动分类已关闭或字段配置已更改", List.of());
        return new ClassificationMatches(matches.message(), matches.evidence().stream()
            .map(row -> new ClassificationSample(row.sampleId(), row.sourceKey(), row.category(), row.topic(), row.similarity())).toList());
    }

    public void configure(Long templateId, boolean enabled, boolean dataReviewed) {
        String tenant = tenant();
        requireTemplate(templateId);
        String approvedKey = null;
        if (enabled) {
            if (!dataReviewed) throw new ServiceException("请先确认样本脱敏及默认向量模型的数据使用范围");
            approvedKey = modelKey(model(tenant));
        }
        jdbc.update("""
            INSERT INTO cc_ticket_sample_index_config (tenant_id, template_id, enabled, approved_model_key)
            VALUES (?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE enabled = VALUES(enabled), approved_model_key = VALUES(approved_model_key),
                last_error = NULL, last_run_at = NULL,
                draft_category_field = IF(VALUES(enabled) = 0, NULL, draft_category_field),
                draft_topic_field = IF(VALUES(enabled) = 0, NULL, draft_topic_field)
            """, tenant, templateId, enabled, approvedKey);
    }

    @Scheduled(fixedDelay = 4000, initialDelay = 18000)
    public void scheduleReconciliation() {
        try {
            worker.execute(() -> {
                try {
                    reconcileNext();
                } catch (RuntimeException e) {
                    log.warn("Ticket sample index scan failed: type={}", e.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException ignored) {
            // A batch is already running or the application is shutting down.
        }
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }

    void reconcileNext() {
        var scopes = jdbc.query("""
            SELECT tenant_id, template_id FROM cc_ticket_sample_index_config
            WHERE (enabled = 1 OR generation IS NOT NULL)
              AND
            """ + DUE + " ORDER BY last_run_at, tenant_id, template_id LIMIT 8",
            (rs, row) -> new Scope(rs.getString("tenant_id"), rs.getLong("template_id")));
        for (Scope scope : scopes) {
            var lock = redis.getLock("cnx:ticket-sample:index:" + scope.tenant() + ":" + scope.template());
            if (!lock.tryLock()) continue;
            try {
                int claimed = jdbc.update("""
                    UPDATE cc_ticket_sample_index_config SET last_run_at = CURRENT_TIMESTAMP(3)
                    """ + SCOPED + " AND " + DUE,
                    scope.tenant(), scope.template());
                if (claimed == 0) continue;
                saveError(scope, TenantHelper.dynamic(scope.tenant(), () -> reconcile(scope)));
            } catch (RuntimeException e) {
                saveError(scope, "同步未完成，请检查默认 Embedding 模型、Qdrant 和服务日志，系统会重试");
                log.warn("Ticket sample index sync failed: tenant={}, template={}, type={}",
                    scope.tenant(), scope.template(), e.getClass().getSimpleName());
            } finally {
                lock.unlock();
            }
            return;
        }
    }

    private String reconcile(Scope scope) {
        Config config = config(scope.tenant(), scope.template());
        boolean enabled = config.enabled() && templateAvailable(scope);
        Model current = enabled ? model(scope.tenant()) : null;
        String modelKey = current == null ? null : modelKey(current);
        if (current != null && !modelKey.equals(config.approvedModelKey())) return APPROVAL_REQUIRED;
        String generation = config.generation();
        if (!Objects.equals(config.modelKey(), modelKey)) {
            if (config.generation() != null) vectors.deleteCollection(collection(config.generation()));
            generation = current == null ? null : UUID.randomUUID().toString().replace("-", "");
            jdbc.update("UPDATE cc_ticket_sample_index_config SET generation = ?, model_key = ?" + SCOPED,
                generation, modelKey, scope.tenant(), scope.template());
        }
        if (current != null) indexBatch(scope, current, generation);
        return null;
    }

    private void indexBatch(Scope scope, Model current, String generation) {
        String collection = collection(generation);
        var removed = jdbc.queryForList("SELECT id FROM cc_ticket_sample" + SCOPED
            + " AND index_generation = ? AND NOT (" + ELIGIBLE + ") ORDER BY id LIMIT ?",
            String.class, scope.tenant(), scope.template(), generation, INDEX_BATCH);
        if (!removed.isEmpty()) {
            vectors.deleteByFilter(collection, Map.of("sampleId", removed));
            jdbc.batchUpdate("UPDATE cc_ticket_sample SET index_generation = NULL, indexed_version = NULL" + SCOPED + " AND id = ?",
                removed.stream().map(id -> new Object[]{scope.tenant(), scope.template(), Long.valueOf(id)}).toList());
        }
        int size = Math.max(1, Math.min(INDEX_BATCH, Objects.requireNonNullElse(current.model().getMaxBatchSize(), 16)));
        var pending = jdbc.query("""
            SELECT id, version, sample_text, category_value, topic_value, department_id, department_approved
            FROM cc_ticket_sample
            """ + SCOPED + " AND " + ELIGIBLE
            + " AND (NOT(index_generation <=> ?) OR indexed_version IS NULL OR indexed_version <> version) ORDER BY id LIMIT ?",
            (rs, row) -> new Pending(rs.getString("id"), rs.getInt("version"), rs.getString("sample_text"),
                rs.getString("category_value"), rs.getString("topic_value"),
                rs.getBoolean("department_approved") ? rs.getString("department_id") : null),
            scope.tenant(), scope.template(), generation, size);
        if (pending.isEmpty()) return;

        var batch = embed(current, pending.stream().map(Pending::text).toList());
        vectors.ensureCollection(collection, current.model().getVectorDimension());
        // Mark potential remote writes before sending them so a lost response does not prevent later removal.
        jdbc.batchUpdate("UPDATE cc_ticket_sample SET index_generation = ?, indexed_version = NULL" + SCOPED + " AND id = ?",
            pending.stream().map(row -> new Object[]{generation, scope.tenant(), scope.template(), Long.valueOf(row.id())}).toList());
        List<VectorPoint> points = new ArrayList<>();
        for (int i = 0; i < pending.size(); i++) {
            Pending row = pending.get(i);
            Map<String, Object> payload = new HashMap<>(Map.of("sampleId", row.id(), "version", row.version(),
                "category", row.category(), "topic", row.topic()));
            if (row.department() != null) payload.put("departmentId", row.department());
            points.add(new VectorPoint(uuid(row.id()).toString(), batch.get(i), payload));
        }
        vectors.upsert(collection, points);
        jdbc.batchUpdate("UPDATE cc_ticket_sample SET indexed_version = ?" + SCOPED + " AND id = ? AND index_generation = ?",
            pending.stream().map(row -> new Object[]{row.version(), scope.tenant(), scope.template(), Long.valueOf(row.id()), generation}).toList());
    }

    Search find(Long templateId, String text, String category, String topic, String topicField) {
        return find(templateId, text, category, topic, topicField, null);
    }

    private Search find(Long templateId, String text, String category, String topic, String topicField, String categoryField) {
        String tenant = tenant();
        Config config = config(tenant, templateId);
        if (!config.enabled()) return new Search("样本索引未开启", List.of());
        try {
            Model current = model(tenant);
            String modelKey = modelKey(current);
            if (!modelKey.equals(config.approvedModelKey())) return new Search(APPROVAL_REQUIRED, List.of());
            String generation = config.generation();
            if (generation == null || !modelKey.equals(config.modelKey())) return new Search("索引等待建立或重建", List.of());
            Long indexed = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT 1 FROM cc_ticket_sample
                """ + SCOPED + " AND " + ELIGIBLE
                + " AND index_generation = ? AND indexed_version = version AND topic_field = ? LIMIT 1) matched",
                Long.class, tenant, templateId, generation, topicField);
            if (indexed == null || indexed == 0) return new Search("暂无可检索的审核样本", List.of());
            var filters = new HashMap<String, Object>();
            if (!topic.isBlank()) filters.put("topic", topic);
            if (!category.isBlank()) filters.put("category", category);
            var hits = vectors.search(collection(generation), embed(current, List.of(text)).get(0), filters, SEARCH_LIMIT);
            if (hits.isEmpty()) return new Search("未命中相似样本", List.of());
            var ids = hits.stream().map(hit -> hit.payload().get("sampleId")).filter(String.class::isInstance)
                .map(String.class::cast).filter(id -> id.matches("[1-9][0-9]{0,18}")).distinct().toList();
            if (ids.isEmpty()) return new Search("未命中可用样本", List.of());
            List<Object> params = new ArrayList<>(List.of(tenant, templateId, generation, topicField, generation, modelKey));
            if (categoryField != null) params.add(categoryField);
            params.addAll(ids);
            var rows = jdbc.query("""
                SELECT id, version, source_key, category_value, topic_value, region, department_id, department_approved
                FROM cc_ticket_sample
                """ + SCOPED + " AND " + ELIGIBLE + " AND index_generation = ? AND indexed_version = version AND topic_field = ?"
                + " AND EXISTS (SELECT 1 FROM cc_ticket_sample_index_config c WHERE c.tenant_id = cc_ticket_sample.tenant_id"
                + " AND c.template_id = cc_ticket_sample.template_id AND c.enabled = 1 AND c.generation = ? AND c.approved_model_key = ?)"
                + (categoryField == null ? "" : " AND category_field = ?")
                + " AND id IN (" + String.join(",", Collections.nCopies(ids.size(), "?")) + ")",
                (rs, row) -> new Current(rs.getString("id"), rs.getInt("version"), rs.getString("source_key"),
                    rs.getString("category_value"), rs.getString("topic_value"), rs.getString("region"),
                    rs.getBoolean("department_approved") ? rs.getString("department_id") : null), params.toArray());
            var matches = verifiedHits(hits, rows, category, topic);
            return new Search(matches.isEmpty() ? "未命中可用样本" : "已检索审核样本", matches);
        } catch (RuntimeException e) {
            log.warn("Ticket sample search failed: tenant={}, template={}, type={}", tenant, templateId, e.getClass().getSimpleName());
            return new Search("样本检索暂不可用，已回退到规则", List.of());
        }
    }

    static List<Evidence> verifiedHits(List<VectorSearchHit> hits, List<Current> rows, String category, String topic) {
        var byId = new HashMap<String, Current>();
        rows.forEach(row -> byId.put(row.id(), row));
        var matches = new ArrayList<Evidence>();
        for (var hit : hits) {
            Current row = byId.get(hit.payload().get("sampleId"));
            if (row == null || !(hit.payload().get("version") instanceof Number version) || version.longValue() != row.version()
                || !Double.isFinite(hit.score()) || hit.score() < -1 || hit.score() > 1
                || !category.isBlank() && !category.equals(row.category()) || !topic.isBlank() && !topic.equals(row.topic())) continue;
            matches.add(new Evidence(row.id(), row.sourceKey(), row.category(), row.topic(), row.region(), row.department(), hit.score(), row.version()));
        }
        return matches;
    }

    private Model model(String tenant) {
        AiModel model = models.selectOne(Wrappers.<AiModel>lambdaQuery()
            .eq(AiModel::getTenantId, tenant).eq(AiModel::getCapability, "EMBEDDING")
            .eq(AiModel::getDefaultModel, true).eq(AiModel::getEnabled, true).orderByAsc(AiModel::getId).last("LIMIT 1"));
        if (model == null || model.getVectorDimension() == null || model.getVectorDimension() <= 0) {
            throw new ServiceException("请先配置并测试当前租户的默认 Embedding 模型");
        }
        AiModelProvider provider = providers.selectOne(Wrappers.<AiModelProvider>lambdaQuery()
            .eq(AiModelProvider::getTenantId, tenant).eq(AiModelProvider::getId, model.getProviderId())
            .eq(AiModelProvider::getEnabled, true));
        if (provider == null) throw new ServiceException("默认 Embedding 模型的服务商未启用");
        return new Model(model, provider);
    }

    private List<List<Double>> embed(Model model, List<String> texts) {
        int max = Math.max(1, Math.min(1500, Objects.requireNonNullElse(model.model().getMaxInputTokens(), 1500)));
        List<String> inputs = texts.stream().map(TicketSampleIndexService::embeddingText)
            .map(text -> text.substring(0, text.offsetByCodePoints(0, Math.min(max, text.codePointCount(0, text.length()))))).toList();
        var result = embeddings.get(model.provider().getProviderType()).embed(new EmbeddingRequest(model.provider(), model.model(), inputs));
        if (result == null || result.vectors() == null || result.vectors().size() != texts.size()
            || result.vectors().stream().anyMatch(vector -> vector == null || vector.size() != model.model().getVectorDimension()
                || vector.stream().anyMatch(value -> value == null || !Double.isFinite(value)))) {
            throw new ServiceException("Embedding 模型返回数量或维度不正确");
        }
        return result.vectors();
    }

    static String embeddingText(String text) {
        return TicketSampleService.redact(text)
            .replaceAll("(?:联系人|客户姓名|报修人|户名)\\s*[:：]\\s*[^\\s，,。；;]{1,24}", "联系人：[已遮蔽]")
            .replaceAll("[\\d零一二三四五六七八九十百千-]+\\s*(?:号楼|栋|单元|室|号房|号)", "[门牌已遮蔽]")
            .replaceAll("(?<!\\d)[\\d-]{6,}(?!\\d)", "[编号已遮蔽]");
    }

    private Config config(String tenant, Long templateId) {
        return jdbc.query("SELECT enabled, generation, model_key, approved_model_key, last_error FROM cc_ticket_sample_index_config" + SCOPED,
            (rs, row) -> new Config(rs.getBoolean("enabled"), rs.getString("generation"), rs.getString("model_key"),
                rs.getString("approved_model_key"), rs.getString("last_error")), tenant, templateId)
            .stream().findFirst().orElse(new Config(false, null, null, null, null));
    }

    private void saveError(Scope scope, String error) {
        jdbc.update("UPDATE cc_ticket_sample_index_config SET last_error = ?" + SCOPED, error, scope.tenant(), scope.template());
    }

    private void requireTemplate(Long templateId) {
        if (templateId == null || !templateAvailable(new Scope(tenant(), templateId))) throw new ServiceException("请选择已启用的工单模板");
    }

    private boolean templateAvailable(Scope scope) {
        Long present = jdbc.queryForObject("""
            SELECT COUNT(*) FROM cc_form_template WHERE tenant_id = ? AND id = ?
                AND business_type = ? AND enabled = 1 AND deleted = 0
            """, Long.class, scope.tenant(), scope.template(), FormBusinessType.TICKET.name());
        return present != null && present > 0;
    }

    private static String modelKey(Model model) {
        return uuid(String.join("|", INDEX_FORMAT, model.model().getId().toString(),
            Objects.toString(model.model().getVersion()), model.model().getVectorDimension().toString(),
            model.provider().getId().toString(), Objects.toString(model.provider().getVersion()))).toString().replace("-", "");
    }

    private static UUID uuid(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String collection(String generation) { return "cnx_ticket_sample_" + generation; }

    private static String tenant() {
        String tenant = TenantHelper.getTenantId();
        if (tenant == null || tenant.isBlank()) throw new ServiceException("缺少租户上下文");
        return tenant;
    }

    private record Scope(String tenant, Long template) { }
    private record Config(boolean enabled, String generation, String modelKey, String approvedModelKey, String error) { }
    private record Model(AiModel model, AiModelProvider provider) { }
    private record Pending(String id, int version, String text, String category, String topic, String department) { }
    record Current(String id, int version, String sourceKey, String category, String topic, String region, String department) { }
    public record IndexStatus(boolean enabled, long eligible, long indexed, String lastError, boolean requiresApproval,
                              ClassificationFields classification) { }
    public record Evidence(String sampleId, String sourceKey, String category, String topic, String region, String departmentId,
                           double similarity, Integer sampleVersion) {
        public Evidence(String sampleId, String sourceKey, String category, String topic, String region, String departmentId, double similarity) {
            this(sampleId, sourceKey, category, topic, region, departmentId, similarity, null);
        }
    }
    record Search(String message, List<Evidence> evidence) { }
}
