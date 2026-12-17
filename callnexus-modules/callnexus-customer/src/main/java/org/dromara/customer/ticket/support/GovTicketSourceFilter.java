package org.dromara.customer.ticket.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.customer.form.domain.FormField;
import org.dromara.customer.form.domain.FormFieldOption;
import org.dromara.customer.form.mapper.FormFieldMapper;
import org.dromara.customer.form.mapper.FormFieldOptionMapper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Shared gov-ticket source matching for list + home dashboard.
 * Uses template custom "call source" option labels/values (e.g. municipalGovernment / \u5e02\u653f\u5e9c).
 */
@Component
@RequiredArgsConstructor
public class GovTicketSourceFilter {

    private final FormFieldMapper formFieldMapper;
    private final FormFieldOptionMapper formFieldOptionMapper;
    private final TicketMapper ticketMapper;

    public long countAll() {
        LambdaQueryWrapper<Ticket> wrapper = new LambdaQueryWrapper<>();
        apply(wrapper);
        Long count = ticketMapper.selectCount(wrapper);
        return count == null ? 0L : count;
    }

    public void apply(LambdaQueryWrapper<Ticket> wrapper) {
        Match match = resolveMatch();
        List<String> typeNames = match.typeNames();
        List<String> fieldCodes = match.fieldCodes();
        if (typeNames.isEmpty()) {
            wrapper.and(w -> w.eq(Ticket::getCallSource, "GOV_12345")
                .or().like(Ticket::getCallSource, "12345")
                .or().like(Ticket::getCallSource, "\u5e02\u653f")
                .or().like(Ticket::getCallSource, "\u653f\u5e9c"));
            return;
        }

        wrapper.and(w -> {
            boolean first = true;
            for (String name : typeNames) {
                if (!StringUtils.hasText(name)) {
                    continue;
                }
                if (first) {
                    w.eq(Ticket::getCallSource, name);
                    first = false;
                } else {
                    w.or().eq(Ticket::getCallSource, name);
                }
                w.or().like(Ticket::getCallSource, name);
            }
            if (!fieldCodes.isEmpty()) {
                StringBuilder exists = new StringBuilder("""
                    EXISTS (
                      SELECT 1 FROM cc_form_submission s
                      WHERE s.business_type = 'TICKET'
                        AND s.business_id = cc_ticket.id
                        AND (s.deleted = 0 OR s.deleted IS NULL)
                        AND (
                    """);
                List<Object> params = new ArrayList<>();
                boolean predFirst = true;
                for (String code : fieldCodes) {
                    if (!StringUtils.hasText(code)) {
                        continue;
                    }
                    String jsonPath = "$." + code.trim();
                    for (String name : typeNames) {
                        if (!StringUtils.hasText(name)) {
                            continue;
                        }
                        if (!predFirst) {
                            exists.append(" OR ");
                        }
                        predFirst = false;
                        exists.append("JSON_UNQUOTE(JSON_EXTRACT(s.form_data, {")
                            .append(params.size())
                            .append("})) = {")
                            .append(params.size() + 1)
                            .append('}');
                        params.add(jsonPath);
                        params.add(name);
                    }
                }
                exists.append("))");
                if (!predFirst) {
                    w.or().apply(exists.toString(), params.toArray());
                }
            }
        });
    }

    private Match resolveMatch() {
        Set<String> fieldCodes = new LinkedHashSet<>();
        Set<String> typeNames = new LinkedHashSet<>();
        typeNames.add("\u5e02\u653f\u5e9c");
        typeNames.add("GOV_12345");
        typeNames.add("12345");

        List<FormField> sourceFields = formFieldMapper.selectList(new LambdaQueryWrapper<FormField>()
            .eq(FormField::getEnabled, true)
            .and(w -> w.eq(FormField::getFieldCode, "callSource")
                .or().eq(FormField::getFieldCode, "sourceChannel")
                .or().eq(FormField::getFieldCode, "ticketSource")
                .or().eq(FormField::getFieldName, "\u5de5\u5355\u6765\u6e90")
                .or().likeRight(FormField::getFieldName, "\u6765\u6e90")
                .or().likeLeft(FormField::getFieldName, "\u6765\u6e90")));
        if (sourceFields == null || sourceFields.isEmpty()) {
            return new Match(List.of("callSource"), List.copyOf(typeNames));
        }

        List<Long> fieldIds = new ArrayList<>();
        for (FormField field : sourceFields) {
            if (field == null || !StringUtils.hasText(field.getFieldCode())) {
                continue;
            }
            String code = field.getFieldCode().trim();
            String name = field.getFieldName() == null ? "" : field.getFieldName().trim();
            boolean sourceLike = "callSource".equals(code)
                || "sourceChannel".equals(code)
                || "ticketSource".equals(code)
                || "\u5de5\u5355\u6765\u6e90".equals(name)
                || name.endsWith("\u6765\u6e90")
                || "\u6765\u6e90".equals(name);
            if (!sourceLike) {
                continue;
            }
            fieldCodes.add(code);
            fieldIds.add(field.getId());
        }

        if (!fieldIds.isEmpty()) {
            List<FormFieldOption> options = formFieldOptionMapper.selectList(new LambdaQueryWrapper<FormFieldOption>()
                .in(FormFieldOption::getFieldId, fieldIds)
                .eq(FormFieldOption::getEnabled, true));
            for (FormFieldOption option : options == null ? List.<FormFieldOption>of() : options) {
                String label = option.getOptionLabel() == null ? "" : option.getOptionLabel().trim();
                String value = option.getOptionValue() == null ? "" : option.getOptionValue().trim();
                if (isGovTypeName(label) || isGovTypeName(value)) {
                    if (StringUtils.hasText(label)) {
                        typeNames.add(label);
                    }
                    if (StringUtils.hasText(value)) {
                        typeNames.add(value);
                    }
                }
            }
        }

        if (fieldCodes.isEmpty()) {
            fieldCodes.add("callSource");
        }
        return new Match(List.copyOf(fieldCodes), List.copyOf(typeNames));
    }

    static boolean isGovTypeName(String callSource) {
        if (callSource == null || callSource.isBlank()) {
            return false;
        }
        String raw = callSource.trim();
        String upper = raw.toUpperCase();
        if ("GOV_12345".equals(upper) || "GOV".equals(upper)) {
            return true;
        }
        return raw.contains("12345")
            || raw.contains("\u5e02\u653f")
            || raw.contains("\u653f\u5e9c")
            || upper.contains("GOV")
            || upper.contains("MUNICIPAL")
            || upper.contains("GOVERNMENT");
    }

    private record Match(List<String> fieldCodes, List<String> typeNames) {}
}
