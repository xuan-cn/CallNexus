package org.dromara.customer.ticket.service;

import org.dromara.ai.domain.AiModel;
import org.dromara.ai.domain.AiModelProvider;
import org.dromara.ai.mapper.AiModelMapper;
import org.dromara.ai.mapper.AiModelProviderMapper;
import org.dromara.ai.provider.EmbeddingProviderRegistry;
import org.dromara.ai.provider.EmbeddingProvider;
import org.dromara.ai.provider.EmbeddingResult;
import org.dromara.ai.vector.VectorPoint;
import org.dromara.ai.vector.VectorSearchHit;
import org.dromara.ai.vector.VectorStore;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.redisson.api.RLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class TicketSampleIndexServiceTest {
    @Test
    void searchRechecksCurrentVersionAndDoesNotTrustDepartmentInVectorPayload() {
        var hits = List.of(hit("1", 1), hit("2", 3), hit("3", 1), hit("4", 1));
        var samples = List.of(
            new TicketSampleIndexService.Current("1", 2, "OLD", "repair", "leak", "", "201"),
            new TicketSampleIndexService.Current("2", 3, "CURRENT", "repair", "leak", "", "202"),
            new TicketSampleIndexService.Current("4", 1, "DIFFERENT", "complaint", "leak", "", "204"));
        var result = TicketSampleIndexService.verifiedHits(hits, samples, "repair", "leak");
        assertEquals(List.of("CURRENT"), result.stream().map(TicketSampleIndexService.Evidence::sourceKey).toList());
        assertEquals("202", result.get(0).departmentId());
    }

    @Test
    void changedDefaultModelNeverReceivesUnapprovedCaseContent() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var models = mock(AiModelMapper.class);
        var providers = mock(AiModelProviderMapper.class);
        var embedding = mock(EmbeddingProviderRegistry.class);
        var vectors = mock(VectorStore.class);
        var row = mock(ResultSet.class);
        when(row.getBoolean("enabled")).thenReturn(true);
        when(row.getString("generation")).thenReturn("existing_generation");
        when(row.getString("approved_model_key")).thenReturn("previous_model");
        when(jdbc.query(contains("FROM cc_ticket_sample_index_config"), any(RowMapper.class), eq("000000"), eq(1L)))
            .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(row, 0)));
        var model = new AiModel();
        model.setId(1L);
        model.setProviderId(2L);
        model.setVectorDimension(1024);
        when(models.selectOne(any())).thenReturn(model);
        var provider = new AiModelProvider();
        provider.setId(2L);
        when(providers.selectOne(any())).thenReturn(provider);
        var service = new TicketSampleIndexService(jdbc, models, providers, embedding, vectors, mock(RedissonClient.class));
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            var result = service.find(1L, "某处出现漏水", "repair", "leak", "topic");
            assertTrue(result.message().contains("重新确认"));
            assertTrue(result.evidence().isEmpty());
            verifyNoInteractions(embedding, vectors);
        }
    }

    @Test
    void obviousPersonalFieldsAreMaskedWithoutRemovingIssueDescription() {
        String safe = TicketSampleIndexService.embeddingText("联系人：张三，手机号13800138000，阳光小区11号楼2单元222室，水表接头滴漏");
        assertFalse(safe.contains("张三"));
        assertFalse(safe.contains("13800138000"));
        assertFalse(safe.contains("222"));
        assertTrue(safe.contains("水表接头滴漏"));
    }

    @Test
    void scheduledIndexWritesOnlySafeVectorMetadataAndRetiresWithdrawnPoints() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var models = mock(AiModelMapper.class);
        var providers = mock(AiModelProviderMapper.class);
        var embedding = mock(EmbeddingProviderRegistry.class);
        var embeddingProvider = mock(EmbeddingProvider.class);
        var vectors = mock(VectorStore.class);
        var redis = mock(RedissonClient.class);
        var lock = mock(RLock.class);
        when(redis.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        when(jdbc.update(contains("SET last_run_at"), eq("000000"), eq(1L))).thenReturn(1);
        var scope = mock(ResultSet.class);
        when(scope.getString("tenant_id")).thenReturn("000000");
        when(scope.getLong("template_id")).thenReturn(1L);
        when(jdbc.query(contains("ORDER BY last_run_at"), any(RowMapper.class)))
            .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(scope, 0)));

        var model = new AiModel();
        model.setId(1L);
        model.setProviderId(2L);
        model.setVectorDimension(2);
        model.setMaxBatchSize(16);
        when(models.selectOne(any())).thenReturn(model);
        var provider = new AiModelProvider();
        provider.setId(2L);
        provider.setProviderType("test");
        when(providers.selectOne(any())).thenReturn(provider);
        when(embedding.get("test")).thenReturn(embeddingProvider);
        when(embeddingProvider.embed(any())).thenAnswer(call -> {
            var input = call.<org.dromara.ai.provider.EmbeddingRequest>getArgument(0).inputs().get(0);
            assertFalse(input.contains("13800138000"));
            assertTrue(input.contains("表井漏水"));
            return new EmbeddingResult(List.of(List.of(0.2, 0.4)), null);
        });

        var config = mock(ResultSet.class);
        when(config.getBoolean("enabled")).thenReturn(true);
        when(jdbc.queryForObject(contains("FROM cc_form_template"), eq(Long.class), eq("000000"), eq(1L), eq("TICKET"))).thenReturn(1L);
        when(jdbc.update(contains("INSERT INTO cc_ticket_sample_index_config"), eq("000000"), eq(1L), eq(true), anyString()))
            .thenAnswer(call -> {
                when(config.getString("approved_model_key")).thenReturn(call.getArgument(4, String.class));
                return 1;
            });
        when(jdbc.query(contains("SELECT enabled, generation"), any(RowMapper.class), eq("000000"), eq(1L)))
            .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(config, 0)));
        doAnswer(call -> {
            when(config.getString("generation")).thenReturn(call.getArgument(1, String.class));
            when(config.getString("model_key")).thenReturn(call.getArgument(2, String.class));
            return 1;
        }).when(jdbc).update(contains("SET generation"), anyString(), anyString(), eq("000000"), eq(1L));
        var pending = mock(ResultSet.class);
        when(pending.getString("id")).thenReturn("90");
        when(pending.getInt("version")).thenReturn(7);
        when(pending.getString("sample_text")).thenReturn("表井漏水，电话13800138000");
        when(pending.getString("category_value")).thenReturn("repair");
        when(pending.getString("topic_value")).thenReturn("leak");
        when(pending.getString("department_id")).thenReturn("3");
        when(pending.getBoolean("department_approved")).thenReturn(true);
        when(jdbc.query(contains("indexed_version <> version"), any(RowMapper.class), eq("000000"), eq(1L), anyString(), eq(16)))
            .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(pending, 0))).thenReturn(List.of());
        when(jdbc.queryForList(contains("AND NOT (classification_approved"), eq(String.class), eq("000000"), eq(1L), anyString(), eq(24)))
            .thenReturn(List.of(), List.of("90"));

        var service = new TicketSampleIndexService(jdbc, models, providers, embedding, vectors, redis);
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            tenant.when(() -> TenantHelper.dynamic(eq("000000"), any(Supplier.class)))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
            service.configure(1L, true, true);
            service.reconcileNext();
            String collection = "cnx_ticket_sample_" + config.getString("generation");
            verify(vectors).ensureCollection(collection, 2);
            verify(vectors).upsert(eq(collection), argThat(points -> {
                VectorPoint point = points.get(0);
                return point.payload().equals(Map.of("sampleId", "90", "version", 7, "category", "repair", "topic", "leak", "departmentId", "3"));
            }));
            service.reconcileNext();
            verify(vectors).deleteByFilter(collection, Map.of("sampleId", List.of("90")));
        }
    }

    private static VectorSearchHit hit(String id, int version) {
        return new VectorSearchHit(id, 0.91, Map.of("sampleId", id, "version", version, "departmentId", "untrusted"));
    }
}
