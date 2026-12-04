package org.dromara.ivr.compiler;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.ivr.graph.IvrEdgeDefinition;
import org.dromara.ivr.graph.IvrNodeDefinition;
import org.dromara.ivr.service.IvrCallerNumberListService;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class CallerNumberListNodeCompiler implements IvrNodeCompiler {
    private static final String MATCHED = "CALLER_MATCHED";
    private static final String UNMATCHED = "CALLER_UNMATCHED";
    private final IvrCallerNumberListService lists;

    @Override
    public String nodeType() {
        return "CALLER_NUMBER_LIST";
    }

    @Override
    public void validate(IvrNodeValidationContext context) {
        if (!lists.exists(context.flow().getTenantId(), listId(context.node()))) {
            throw new ServiceException("请选择本租户的来电号码库");
        }
        var branches = context.outgoing().stream().map(IvrEdgeDefinition::condition).collect(Collectors.toSet());
        if (context.outgoing().size() != 2 || !branches.equals(Set.of(MATCHED, UNMATCHED))) {
            throw new ServiceException("来电号码库判断必须配置命中和未命中两个出口");
        }
    }

    @Override
    public void compile(IvrNodeContext context) {
        boolean matched = lists.matches(context.tenantId(), listId(context.node()), context.originalInboundCallerNumber());
        String branch = matched ? MATCHED : UNMATCHED;
        String target = context.graph().outgoing(context.node().id()).stream()
            .filter(edge -> branch.equals(edge.condition()))
            .map(IvrEdgeDefinition::target)
            .findFirst()
            .orElseThrow(() -> new ServiceException("来电号码库节点出口配置不完整"));
        context.renderSupport().appendNodeStart(context.xml(), context.flow().getId(), context.node());
        context.renderSupport().appendTransfer(context.xml(), context.flow().getId(), target);
        context.renderSupport().appendNodeEnd(context.xml());
    }

    private Long listId(IvrNodeDefinition node) {
        try {
            long id = Long.parseLong(node.config().path("callerListId").asText());
            if (id > 0) return id;
        } catch (NumberFormatException ignored) {
            // Report a validation error below.
        }
        throw new ServiceException("请选择来电号码库");
    }
}
