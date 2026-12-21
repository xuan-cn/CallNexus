package org.dromara.customer.ticket.service;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.domain.FormFieldType;
import org.dromara.customer.form.domain.response.FormTemplateResponse;
import org.dromara.customer.form.service.FormTemplateApplicationService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.ByteArrayOutputStream;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class TicketSampleServiceTest {
    @Test
    void batchReviewRollsBackStaleRowAndContinuesWithCurrentRow() {
        var jdbc = mock(JdbcTemplate.class);
        var transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var templates = mock(FormTemplateApplicationService.class);
        when(templates.get(1L)).thenReturn(template());
        var service = new TicketSampleService(jdbc, templates, transactionManager);
        var first = sample("1", 2);
        var second = sample("2", 0);
        doReturn(List.of(first)).when(jdbc).query(contains("FOR UPDATE"), any(RowMapper.class), eq("000000"), eq(1L));
        doReturn(List.of(second)).when(jdbc).query(contains("FOR UPDATE"), any(RowMapper.class), eq("000000"), eq(2L));
        var factory = new DefaultListableBeanFactory();
        factory.registerSingleton("objectMapper", new ObjectMapper());
        new SpringUtils().postProcessBeanFactory(factory);
        try (var tenant = mockStatic(TenantHelper.class); var login = mockStatic(LoginHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            login.when(LoginHelper::getUserId).thenReturn(1L);
            var result = service.reviewBatch(new TicketSampleService.BatchReview("CLASSIFY", true,
                List.of(new TicketSampleService.BatchItem(1L, 0), new TicketSampleService.BatchItem(2L, 0))));
            assertEquals(1, result.success());
            assertEquals(1, result.failed());
            assertTrue(result.rows().get(0).message().contains("已被修改"));
            assertEquals("2", result.rows().get(1).id());
            verify(transactionManager).rollback(any());
            verify(transactionManager).commit(any());
        }
    }

    private static TicketSampleService.Sample sample(String id, int version) {
        return new TicketSampleService.Sample(id, "XLSX:" + id, "1", "category", "topic", "报修", "漏水",
            "", "东区", "用户反映漏水", "repair", "leak", null, false, false, false, version);
    }

    @Test
    void paginationCountsAndReadsTheSameFilteredRows() {
        var jdbc = mock(JdbcTemplate.class);
        var service = new TicketSampleService(jdbc, mock(FormTemplateApplicationService.class), mock(PlatformTransactionManager.class));
        String predicates = " WHERE tenant_id = ? AND template_id = ? AND source_key IN (?, ?)"
            + " AND withdrawn = 0 AND classification_approved = 1 AND department_approved = 0 AND source_key NOT LIKE 'SIMPLE:%'";
        when(jdbc.queryForObject("SELECT COUNT(*) FROM cc_ticket_sample" + predicates,
            Long.class, "000000", 8L, "301", "XLSX:301")).thenReturn(61L);
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            assertEquals(61L, service.page(8L, "301", "PENDING_DEPARTMENT", 3, 20).total());
            verify(jdbc).query(endsWith("FROM cc_ticket_sample" + predicates + " ORDER BY id DESC LIMIT ? OFFSET ?"),
                any(RowMapper.class), eq("000000"), eq(8L), eq("301"), eq("XLSX:301"), eq(20), eq(40L));
        }
    }

    @Test
    void scopePreviewCountsOnlySamplesEligibleForTheRequestedAction() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var service = new TicketSampleService(jdbc, mock(FormTemplateApplicationService.class), mock(PlatformTransactionManager.class));
        var row = mock(ResultSet.class);
        when(row.getLong("total")).thenReturn(4657L);
        when(row.getString("upper_id")).thenReturn("2125119683467247618");
        String sql = "SELECT COUNT(*) AS total, COALESCE(MAX(id), 0) AS upper_id FROM cc_ticket_sample"
            + " WHERE tenant_id = ? AND template_id = ? AND source_key IN (?, ?)"
            + " AND withdrawn = 0 AND classification_approved = 1 AND department_approved = 0 AND source_key NOT LIKE 'SIMPLE:%'";
        when(jdbc.queryForObject(eq(sql), any(RowMapper.class), eq("000000"), eq(8L), eq("301"), eq("XLSX:301")))
            .thenAnswer(call -> call.<RowMapper<?>>getArgument(1).mapRow(row, 0));
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            assertEquals(new TicketSampleService.BatchPreview(4657, "2125119683467247618"),
                service.previewBatchScope(8L, " 301 ", "PENDING_DEPARTMENT", "DEPARTMENT"));
        }
    }

    @Test
    void scopedReviewAdvancesPastFailuresButDoesNotProcessTheLookaheadRow() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var service = new TicketSampleService(jdbc, mock(FormTemplateApplicationService.class), transactionManager);
        long start = 2125119683467247618L;
        long upper = start + 500;
        String predicates = " WHERE tenant_id = ? AND template_id = ? AND withdrawn = 0 AND classification_approved = 0";
        String cursorSql = "SELECT id, version, source_key FROM cc_ticket_sample" + predicates + " AND id > ? AND id <= ? ORDER BY id LIMIT ?";
        when(jdbc.query(eq(cursorSql), any(RowMapper.class), eq("000000"), eq(1L), eq(start), eq(upper), eq(101)))
            .thenAnswer(call -> {
                var rows = new ArrayList<>();
                for (int i = 1; i <= 101; i++) {
                    var row = mock(ResultSet.class);
                    when(row.getLong("id")).thenReturn(start + i);
                    when(row.getString("source_key")).thenReturn("XLSX:" + i);
                    rows.add(call.<RowMapper<?>>getArgument(1).mapRow(row, i - 1));
                }
                return rows;
            });
        when(jdbc.query(eq(cursorSql), any(RowMapper.class), eq("000000"), eq(1L), eq(start + 100), eq(upper), eq(101)))
            .thenReturn(List.of());
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            assertThrows(org.dromara.common.core.exception.ServiceException.class, () ->
                service.reviewBatchScope(new TicketSampleService.ScopedBatchReview(1L, null, null, "CLASSIFY", false, false, upper, start)));
            var first = service.reviewBatchScope(new TicketSampleService.ScopedBatchReview(1L, null, null, "CLASSIFY", true, false, upper, start));
            assertTrue(first.hasMore());
            assertEquals(String.valueOf(start + 100), first.nextId());
            assertEquals(100, first.failed());
            assertEquals("XLSX:100", first.failures().get(99).sourceKey());
            verify(jdbc).query(endsWith(predicates + " AND id = ? FOR UPDATE"), any(RowMapper.class), eq("000000"), eq(1L), eq(start + 100));
            verify(jdbc, never()).query(contains("FOR UPDATE"), any(RowMapper.class), eq("000000"), eq(1L), eq(start + 101));
            var last = service.reviewBatchScope(new TicketSampleService.ScopedBatchReview(1L, null, null, "CLASSIFY", true, false, upper, Long.valueOf(first.nextId())));
            assertFalse(last.hasMore());
            assertEquals(0, last.failed());
            verify(transactionManager, times(100)).rollback(any());
        }
    }

    @Test
    void previewCountsInvalidDuplicateAndUnmappedRowsWithoutWriting() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var templates = mock(FormTemplateApplicationService.class);
        when(templates.get(1L)).thenReturn(template());
        var service = new TicketSampleService(jdbc, templates, mock(PlatformTransactionManager.class));
        try (var tenant = mockStatic(TenantHelper.class); var book = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            var sheet = book.createSheet();
            String[][] cells = {
                {"工单编号", "工单内容", "工单类别", "工单主题", "办理部门", "区域"},
                {"A01", "用户反映附近漏水", "报修", "漏水", "未配置部门", "东区"},
                {"A01", "重复编号", "报修", "漏水", "", "东区"},
                {"", "缺编号", "报修", "", "", "东区"}
            };
            for (int i = 0; i < cells.length; i++) {
                var row = sheet.createRow(i);
                for (int c = 0; c < cells[i].length; c++) row.createCell(c).setCellValue(cells[i][c]);
            }
            book.write(bytes);
            var result = service.preview(new MockMultipartFile("file", "test.xlsx", "", bytes.toByteArray()), 1L, "category", "topic");
            assertEquals(3, result.total());
            assertEquals(1, result.invalid());
            assertEquals(1, result.duplicates());
            assertEquals(1, result.unresolved());
            assertEquals(0, result.inserted());
        }
    }

    @Test
    void sameTopicLabelResolvesOnlyInsideChosenCategory() {
        var repair = option("漏水", "leak_repair", List.of("repair"));
        var complaint = option("漏水", "leak_complaint", List.of("complaint"));
        assertEquals("leak_complaint", TicketSampleService.mapOption(List.of(repair, complaint), "漏水", "complaint"));
        assertNull(TicketSampleService.mapOption(List.of(repair), "漏水", "complaint"));
        assertNull(TicketSampleService.mapOption(List.of(repair, complaint), "漏水", null));
    }

    @Test
    void redactKnownIdentifiersButKeepsServiceFacts() {
        String value = TicketSampleService.redact("户号：1234567890，手机13800138000，附近道路漏水");
        assertFalse(value.contains("13800138000"));
        assertFalse(value.contains("1234567890"));
        assertTrue(value.contains("附近道路漏水"));
    }

    private static FormTemplateResponse template() {
        var result = new FormTemplateResponse();
        result.setBusinessType(FormBusinessType.TICKET);
        result.setEnabled(true);
        var category = new FormTemplateResponse.FieldResponse();
        category.setFieldType(FormFieldType.SELECT);
        category.setFieldCode("category");
        category.setOptions(List.of(option("报修", "repair", List.of())));
        var topic = new FormTemplateResponse.FieldResponse();
        topic.setFieldType(FormFieldType.SELECT);
        topic.setFieldCode("topic");
        topic.setParentFieldCode("category");
        topic.setOptions(List.of(option("漏水", "leak", List.of("repair"))));
        result.setFields(List.of(category, topic));
        return result;
    }

    private static FormTemplateResponse.OptionResponse option(String label, String value, List<String> parents) {
        var option = new FormTemplateResponse.OptionResponse();
        option.setLabel(label);
        option.setValue(value);
        option.setParentOptionValues(parents);
        return option;
    }
}
