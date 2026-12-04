package org.dromara.ivr.compiler;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.ivr.domain.IvrFlow;
import org.dromara.ivr.graph.IvrEdgeDefinition;
import org.dromara.ivr.graph.IvrGraphDefinition;
import org.dromara.ivr.graph.IvrNodeDefinition;
import org.dromara.ivr.service.IvrCallerNumberListService;
import org.dromara.ivr.support.IvrCallerNumbers;
import org.dromara.ivr.support.IvrDialplanRenderSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CallerNumberListNodeCompilerTest {
    private final IvrCallerNumberListService lists = mock(IvrCallerNumberListService.class);
    private final CallerNumberListNodeCompiler compiler = new CallerNumberListNodeCompiler(lists);
    private final IvrFlow flow = new IvrFlow();
    private final IvrNodeDefinition node = new IvrNodeDefinition("judge", "CALLER_NUMBER_LIST", "号码判断",
        JsonNodeFactory.instance.objectNode().put("callerListId", "12"));
    private final IvrEdgeDefinition matched = new IvrEdgeDefinition("m", "judge", "queue", "CALLER_MATCHED");
    private final IvrEdgeDefinition unmatched = new IvrEdgeDefinition("u", "judge", "ai", "CALLER_UNMATCHED");

    @Test
    void requiresTenantListAndBothOutlets() {
        flow.setTenantId("000000");
        var branches = graph(matched, unmatched);
        assertThrows(ServiceException.class, () -> compiler.validate(new IvrNodeValidationContext(flow, branches, node, null)));
        when(lists.exists("000000", 12L)).thenReturn(true);
        assertThrows(ServiceException.class, () -> compiler.validate(new IvrNodeValidationContext(flow, graph(matched), node, null)));
        assertDoesNotThrow(() -> compiler.validate(new IvrNodeValidationContext(flow, branches, node, null)));
    }

    @Test
    void rendersOnlySelectedBranchAndNeverWritesPhoneIntoDialplan() {
        flow.setId(99L);
        when(lists.matches("000000", 12L, "13900001234")).thenReturn(true);
        String hit = render("13900001234");
        assertTrue(hit.contains("callnexus_ivr_99_queue XML"));
        assertFalse(hit.contains("callnexus_ivr_99_ai XML"));
        assertFalse(hit.contains("13900001234"));
        assertTrue(render(null).contains("callnexus_ivr_99_ai XML"));
        assertTrue(render("13900005678").contains("callnexus_ivr_99_ai XML"));
    }

    @Test
    void normalizesSupportedFormatsWithoutSuffixOrWildcardMatching() {
        String numbers = IvrCallerNumbers.normalizeList("+86 139-0000-1234\n13900001234；0971-1234567");
        assertEquals("13900001234\n09711234567", numbers);
        assertTrue(IvrCallerNumbers.matches(numbers, "008613900001234"));
        assertTrue(IvrCallerNumbers.matches(numbers, "(0971) 1234567"));
        assertFalse(IvrCallerNumbers.matches(numbers, "900001234"));
        assertFalse(IvrCallerNumbers.matches(numbers, "anonymous"));
        assertThrows(ServiceException.class, () -> IvrCallerNumbers.normalizeList("139*"));
    }

    private String render(String caller) {
        var xml = new StringBuilder();
        compiler.compile(new IvrNodeContext("000000", flow, 1L, null, "1001", caller,
            graph(matched, unmatched), node, xml, new IvrDialplanRenderSupport(), null));
        return xml.toString();
    }

    private IvrGraphDefinition graph(IvrEdgeDefinition... edges) {
        return new IvrGraphDefinition(List.of(node), List.of(edges), Map.of("judge", node), Map.of("judge", List.of(edges)));
    }
}
