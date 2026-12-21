package org.dromara.customer.ticket.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.service.DynamicFormSubmissionService;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class TicketRoutingServiceTest {
    @Test
    void otherRegionKeepsVerifiedCandidatesForReviewWithoutPermittingAutoDispatch() {
        var north = new TicketRoutingService.Department("NORTH", "管网管理部", true, "", "北区", "", "101", true);
        var east = new TicketRoutingService.Department("EAST", "维修部", true, "", "东区", "", "102", true);
        var search = new TicketSampleIndexService.Search("命中", List.of(
            evidence("1", "101", "北区", 0.95), evidence("2", "102", "东区", 0.75)));
        var unknownRegion = TicketRoutingService.rankProduction(List.of(north, east), "漏水", "other", search);
        assertEquals("NORTH", unknownRegion.code());
        assertTrue(unknownRegion.reason().contains("片区待核实"));
        assertFalse(TicketRoutingService.automaticRegionAllowed("district", "其他"));
        assertFalse(TicketRoutingService.automaticRegionAllowed("district", ""));
        assertTrue(TicketRoutingService.automaticRegionAllowed("district", "东区"));
        assertTrue(TicketRoutingService.automaticRegionAllowed("", ""));
        assertEquals("EAST", TicketRoutingService.rankProduction(List.of(north, east), "漏水", "东区", search).code());
    }
    @Test
    void regionAliasesObeySameFiltersInSampleAndRulesRanking() {
        var east = new TicketRoutingService.Department("EAST", "东区维修", true, "漏水", "east", "", "101", true);
        var other = new TicketRoutingService.Department("OTHER", "其他", true, "漏水", "旧城区", "", "102", true);
        var search = new TicketSampleIndexService.Search("命中", List.of(
            evidence("1", "101", "东区", 0.80), evidence("2", "102", "临港区", 0.95)));
        assertEquals("EAST", TicketRoutingService.rank(List.of(east, other), "漏水", "城东区").code());
        assertEquals("EAST", TicketRoutingService.rankProduction(List.of(east, other), "漏水", "城东区", search).code());
        assertNull(TicketRoutingService.rankProduction(List.of(east, other), "漏水", "自定义区", search).code());
        var west = new TicketRoutingService.Department("WEST", "西区维修", true, "漏水", "西区", "", "103", true);
        var westSearch = new TicketSampleIndexService.Search("命中", List.of(evidence("3", "103", "westDistrict", 0.80)));
        assertEquals("WEST", TicketRoutingService.rankProduction(List.of(west), "漏水", "城西区", westSearch).code());
        assertNull(TicketRoutingService.rankProduction(List.of(west), "漏水", "eastDistrict", westSearch).code());
    }
    @Test
    void manualRefreshDoesNotReplaceSavedResultAfterSearchFailure() {
        var failed = new TicketRoutingService.Recommendation(null, List.of(), "样本检索暂不可用，已回退到规则");
        var noMatch = new TicketRoutingService.Recommendation(null, List.of(), "未命中相似样本");
        assertThrows(ServiceException.class, () -> TicketRoutingService.validateManualRefresh(true, failed));
        assertDoesNotThrow(() -> TicketRoutingService.validateManualRefresh(true, noMatch));
        assertDoesNotThrow(() -> TicketRoutingService.validateManualRefresh(false, failed));
    }
    @Test
    void automaticDispatchRequiresHighSimilarityAndClearLead() {
        var best = new TicketRoutingService.Candidate("A", "A", 90, "", 0.92, "XLSX:1", 1);
        var close = new TicketRoutingService.Candidate("B", "B", 88, "", 0.89, "XLSX:2", 1);
        var clear = new TicketRoutingService.Candidate("B", "B", 82, "", 0.87, "XLSX:3", 1);
        assertTrue(TicketRoutingService.automaticEvidence(new TicketRoutingService.Recommendation("A", List.of(best, clear), "")));
        assertFalse(TicketRoutingService.automaticEvidence(new TicketRoutingService.Recommendation("A", List.of(best, close), "")));
        assertFalse(TicketRoutingService.automaticEvidence(new TicketRoutingService.Recommendation("B", List.of(close), "")));
        assertFalse(TicketRoutingService.automaticEvidence(new TicketRoutingService.Recommendation(null, List.of(), "")));
    }

    @Test
    void guidanceOnlyUsesExplicitConfiguredPhrases() {
        assertEquals("路边冒水", TicketRoutingService.matchedGuidance("只处理公区\n关键词：主管道、路边冒水", "小区门口路边冒水"));
        assertNull(TicketRoutingService.matchedGuidance("缩写说明：主管道", "主管道漏水"));
        assertNull(TicketRoutingService.matchedGuidance("关键词:水", "水压偏低"));
    }

    @Test
    void guidanceCanReorderCloseCandidatesWithoutQualifyingForAutomaticDispatch() {
        var a = new TicketRoutingService.Department("A", "A", true, "", "", "", "101", true);
        var b = new TicketRoutingService.Department("B", "B", true, "", "", "关键词：路边冒水", "102", true);
        var search = new TicketSampleIndexService.Search("命中", List.of(
            evidence("1", "101", "", 0.94), evidence("2", "102", "", 0.93)));
        var result = TicketRoutingService.rankProduction(List.of(a, b), "漏水", "", search, false, "现场路边冒水");
        assertEquals("B", result.code());
        assertTrue(result.reason().contains("部门处理说明命中：路边冒水"));
        assertFalse(TicketRoutingService.automaticEvidence(result));
    }
    @Test
    void resultDistinguishesSearchFailureFromNoMatchAndMissingConfiguration() {
        assertEquals(TicketRoutingService.RoutingState.SEARCH_FAILED,
            TicketRoutingService.completedState(null, "样本检索暂不可用，已回退到规则；待人工核验补齐"));
        assertEquals(TicketRoutingService.RoutingState.NO_MATCH,
            TicketRoutingService.completedState(null, "未命中可用样本；待人工核验补齐"));
        assertEquals(TicketRoutingService.RoutingState.INDEX_NOT_READY,
            TicketRoutingService.completedState(null, "样本索引未开启；待人工核验补齐"));
        assertEquals(TicketRoutingService.RoutingState.NO_CONTENT,
            TicketRoutingService.completedState(null, "缺少工单内容；待人工核验补齐"));
    }

    @Test
    void resolutionCapturesFinalDepartmentAndSimpleSamplesOnlyLearnCategories() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var forms = mock(DynamicFormSubmissionService.class);
        var tickets = mock(TicketMapper.class);
        var service = new TicketRoutingService(jdbc, forms, null, tickets, null, null, null);
        assertThrows(ServiceException.class, () -> service.testSample(1L, "LOCAL"));
        verifyNoInteractions(tickets, jdbc, forms);
        var ticket = new Ticket();
        ticket.setId(1L);
        ticket.setTenantId("000000");
        ticket.setTemplateId(2L);
        ticket.setTicketStatus(TicketStatus.OPEN);
        ticket.setTicketKind("formal");
        var row = mock(ResultSet.class);
        when(row.getString(1)).thenReturn("000000");
        when(row.getLong(2)).thenReturn(1L);
        when(row.getString(3)).thenReturn("topic");
        when(row.getString(4)).thenReturn("region");
        when(row.getLong(5)).thenReturn(2L);
        when(row.getString(6)).thenReturn("category");
        when(row.getString(7)).thenReturn("路边漏水，电话123456");
        when(row.getString(8)).thenReturn("123456");
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq("000000"), eq(1L)))
            .thenAnswer(call -> List.of(call.<RowMapper<Object>>getArgument(1).mapRow(row, 0)));
        when(forms.getFormData(FormBusinessType.TICKET, 1L))
            .thenReturn(Map.of("category", "repair", "topic", "pipelineFault", "region", "东区"));
        when(jdbc.queryForList(contains("r.external_department_code"), eq(Long.class), eq("000000"), eq("ACTUAL")))
            .thenReturn(List.of(42L));
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            service.captureResolvedSample(ticket);
            verifyNoInteractions(jdbc, forms);
            ticket.setTicketStatus(TicketStatus.RESOLVED);
            ticket.setResolvedAt(new java.util.Date());
            ticket.setAssignDeptCode("ACTUAL");
            ticket.setAssignDeptName("管网管理部");
            service.captureResolvedSample(ticket);
        }
        verify(jdbc).update(argThat(sql -> sql.contains("ON DUPLICATE KEY UPDATE id = cc_ticket_sample.id")
                && !sql.contains("classification_approved") && !sql.contains("department_approved")),
            eq("000000"), eq("TICKET:1"), eq(2L), eq("category"), eq("topic"), eq("repair"), eq("pipelineFault"),
            eq("管网管理部"), eq("城东区"), org.mockito.ArgumentMatchers.<String>argThat(text -> text.contains("路边漏水") && !text.contains("123456")),
            eq("repair"), eq("pipelineFault"), eq(42L));

        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            ticket.setTicketKind("simple");
            service.captureResolvedSample(ticket);
        }
        verify(jdbc).update(contains("INSERT INTO cc_ticket_sample"),
            eq("000000"), eq("SIMPLE:1"), eq(2L), eq("category"), eq("topic"), eq("repair"), eq("pipelineFault"),
            eq(""), eq("城东区"), anyString(), eq("repair"), eq("pipelineFault"), isNull());
        ticket.setTicketKind("formal");
        ticket.setTicketStatus(TicketStatus.OPEN);
        var enabled = TicketRoutingService.class.getDeclaredField("sampleTestEnabled");
        enabled.setAccessible(true);
        enabled.setBoolean(service, true);
        when(tickets.selectDataScopeById(1L)).thenReturn(ticket);
        when(jdbc.queryForList(contains("p.enabled = 1"), eq(Long.class), eq("000000"), eq(1L))).thenReturn(List.of(1L));
        when(jdbc.query(contains("LEFT JOIN sys_dept"), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq("000000")))
            .thenReturn(List.of(new TicketRoutingService.Department("LOCAL", "本地部门", true, "", "", "", "43", true)));
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");
            assertEquals("TEST_TICKET:1", service.testSample(1L, "LOCAL"));
        }
        verify(jdbc).update(contains("INSERT INTO cc_ticket_sample"),
            eq("000000"), eq("TEST_TICKET:1"), eq(2L), eq("category"), eq("topic"), eq("repair"), eq("pipelineFault"),
            eq("本地部门"), eq("城东区"), anyString(), eq("repair"), eq("pipelineFault"), eq(43L));
    }
    @Test
    void samplePreviewMasksPersonalDataAndRejectsChangedVersionOrDepartment() {
        var candidate = new TicketRoutingService.Candidate("EAST", "东区", 90, "命中", 0.95, "XLSX:1", 2);
        var sample = new TicketRoutingService.SampleText("电话13800138000，北大街三号漏水", 2, "101");
        var preview = TicketRoutingService.visibleSample(candidate, sample, "101");
        assertNotNull(preview);
        assertFalse(preview.content().contains("13800138000"));
        assertTrue(preview.content().contains("漏水"));
        assertFalse(preview.currentVersionOnly());
        assertNull(TicketRoutingService.visibleSample(candidate, sample, "102"));
        assertNull(TicketRoutingService.visibleSample(candidate, new TicketRoutingService.SampleText("新正文", 3, "101"), "101"));
        var legacy = new TicketRoutingService.Candidate("EAST", "东区", 90, "命中", 0.95, "XLSX:1", null);
        assertTrue(TicketRoutingService.visibleSample(legacy, sample, "101").currentVersionOnly());
    }

    @Test
    void productionUsesReviewedEvidenceEvenWithoutTopicRuleAndDeduplicatesDepartments() {
        var departments = IntStream.rangeClosed(1, 7)
            .mapToObj(i -> new TicketRoutingService.Department("D" + i, "部门" + i, true, "", "", "", "" + i, true))
            .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        departments.add(new TicketRoutingService.Department("ALIAS", "别名", true, "", "", "", "1", true));
        var samples = IntStream.rangeClosed(1, 7)
            .mapToObj(i -> evidence("" + i, "" + i, "", i == 1 ? 0.98 : 0.92 - i * 0.02)).toList();
        var result = TicketRoutingService.rankProduction(departments, "漏水", "",
            new TicketSampleIndexService.Search("命中", samples));

        assertEquals("ALIAS", result.code());
        assertEquals(List.of("ALIAS", "D2", "D3", "D4", "D5"), result.candidates().stream().map(TicketRoutingService.Candidate::code).toList());
        assertEquals(0.98, result.candidates().get(0).sampleSimilarity());
        assertEquals("XLSX:1", result.candidates().get(0).sampleSourceKey());
    }

    @Test
    void productionPicksHighestSimilarityEvenWithCloseScoresButNotWithRuleOnlyEvidence() {
        var east = new TicketRoutingService.Department("EAST", "东区", true, "漏水", "东区", "", "101", true);
        var general = department("GENERAL", true, "漏水", "");
        var disabled = new TicketRoutingService.Department("DISABLED", "停用", false, "漏水", "", "", "103", true);
        var ambiguous = TicketRoutingService.rankProduction(List.of(east, general, disabled), "漏水", "东区",
            new TicketSampleIndexService.Search("命中", List.of(evidence("1", "101", "东区", 0.85),
                evidence("2", "102", "东区", 0.91), evidence("3", "103", "", 1.0))));
        assertEquals("GENERAL", ambiguous.code());
        assertEquals(2, ambiguous.candidates().size());

        var weak = TicketRoutingService.rankProduction(List.of(east, general), "漏水", "东区",
            new TicketSampleIndexService.Search("命中", List.of(evidence("1", "101", "西区", 0.99),
                evidence("2", "102", "", 0.7))));
        assertEquals("GENERAL", weak.code());
        assertEquals(0.7, weak.candidates().get(0).sampleSimilarity());
        assertTrue(weak.reason().contains("偏低"));
        var noEvidence = TicketRoutingService.rankProduction(List.of(general), "漏水", "东区",
            new TicketSampleIndexService.Search("命中", List.of(evidence("2", "102", "", 0))));
        assertNull(noEvidence.code());
        assertNull(noEvidence.candidates().get(0).sampleSimilarity());
    }

    @Test
    void productionRedactsKnownContactAndAccountBeforeSearching() {
        String text = TicketRoutingService.productionSearchText("联系电话13800138000，户号AB123，西区北大街三号漏水",
            "13800138000", "AB123");
        assertFalse(text.contains("13800138000"));
        assertFalse(text.contains("AB123"));
        assertTrue(text.contains("漏水"));
    }

    @Test
    void exactRegionWinsAndDisabledOrDifferentDepartmentsAreExcluded() {
        var result = TicketRoutingService.rank(List.of(
            department("GENERAL", true, "管道故障\n抄表收费", ""),
            department("EAST", true, "管道故障", "东区"),
            department("WEST", true, "管道故障", "西区"),
            department("DISABLED", false, "管道故障", "东区")), "管道故障", "东区");

        assertEquals("EAST", result.code());
        assertEquals(List.of("EAST", "GENERAL"), result.candidates().stream().map(TicketRoutingService.Candidate::code).toList());
    }

    @Test
    void unlinkedLegacyRulesAndInactiveSystemDepartmentsAreNotCandidates() {
        var departments = List.of(
            new TicketRoutingService.Department("LEGACY", "未关联部门", true, "漏水", "东区", "", null, false),
            new TicketRoutingService.Department("INACTIVE", "停用部门", true, "漏水", "东区", "", "101", false),
            department("ACTIVE", true, "漏水", ""));

        var result = TicketRoutingService.rank(departments, "漏水", "东区");

        assertEquals("ACTIVE", result.code());
        assertEquals(List.of("ACTIVE"), result.candidates().stream().map(TicketRoutingService.Candidate::code).toList());
    }

    @Test
    void equalPriorityKeepsRecommendationEmptyAndLimitsCandidatesToFive() {
        var departments = IntStream.rangeClosed(1, 8).mapToObj(i -> department("D" + i, true, "户表问题", "")).toList();
        var result = TicketRoutingService.rank(departments, "户表问题", "");

        assertNull(result.code());
        assertEquals(5, result.candidates().size());
    }

    @Test
    void unknownRegionDoesNotAssumeARegionAndContainsIsNotExactMatch() {
        var departments = List.of(department("EAST", true, "漏水", "东区"), department("GENERAL", true, "漏水", ""));
        assertEquals("GENERAL", TicketRoutingService.rank(departments, "漏水", "").code());
        assertTrue(TicketRoutingService.rank(departments, "室内漏水", "东区").candidates().isEmpty());
    }

    @Test
    void sameTopicCanChooseDifferentDepartmentsUsingDifferentVerifiedCases() {
        var departments = List.of(
            new TicketRoutingService.Department("MAINS", "管线维修", true, "漏水", "", "", "101", true),
            new TicketRoutingService.Department("METER", "水表维修", true, "漏水", "", "", "102", true));
        assertNull(TicketRoutingService.rank(departments, "漏水", "").code());
        var mains = TicketRoutingService.rankProduction(departments, "漏水", "",
            new TicketSampleIndexService.Search("命中", List.of(evidence("1", "101", "", 0.91), evidence("2", "102", "", 0.76))));
        var meter = TicketRoutingService.rankProduction(departments, "漏水", "",
            new TicketSampleIndexService.Search("命中", List.of(evidence("1", "101", "", 0.79), evidence("2", "102", "", 0.94))));
        assertEquals("MAINS", mains.code());
        assertEquals("METER", meter.code());
        assertEquals("XLSX:2", meter.candidates().get(0).sampleSourceKey());
    }

    @Test
    void lowAndCloseScoresStillRankWithUnknownTopicAndIgnoreWrongRegion() {
        var general = department("GENERAL", true, "", "");
        var peer = new TicketRoutingService.Department("PEER", "全区维修", true, "漏水", "", "", "101", true);
        var result = TicketRoutingService.rankProduction(List.of(peer, general), "", "东区",
            new TicketSampleIndexService.Search("命中", List.of(evidence("1", "101", "", 0.69), evidence("2", "102", "", 0.70),
                evidence("3", "102", "西区", 0.99), evidence("4", "102", "", 0.68))));
        assertEquals("GENERAL", result.code());
        assertEquals(List.of("GENERAL", "PEER"), result.candidates().stream().map(TicketRoutingService.Candidate::code).toList());
        assertEquals("XLSX:2", result.candidates().get(0).sampleSourceKey());
    }

    private static TicketSampleIndexService.Evidence evidence(String id, String department, String region, double score) {
        return new TicketSampleIndexService.Evidence(id, "XLSX:" + id, "repair", "漏水", region, department, score);
    }

    private TicketRoutingService.Department department(String code, boolean enabled, String topics, String region) {
        return new TicketRoutingService.Department(code, code, enabled, topics, region, "", "102", true);
    }
}
