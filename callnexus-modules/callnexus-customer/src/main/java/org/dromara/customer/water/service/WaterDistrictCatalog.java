package org.dromara.customer.water.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.dto.DictDataDTO;
import org.dromara.common.core.service.DictService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 供水服务片区目录：优先读字典 water_district，未配置时回退内置清单。
 * 字典备注格式：scope=traffic,detail;lat=36.584;lng=101.832
 */
@Component
@RequiredArgsConstructor
public class WaterDistrictCatalog {

    public static final String DICT_TYPE = "water_district";

    private static final Pattern LAT = Pattern.compile("lat=([-+]?\\d+(?:\\.\\d+)?)");
    private static final Pattern LNG = Pattern.compile("lng=([-+]?\\d+(?:\\.\\d+)?)");

    private static final List<DistrictDef> FALLBACK = List.of(
        def("east", "城东区", true, true, 36.584, 101.832),
        def("west", "城西区", true, true, 36.632, 101.724),
        def("north", "城北区", true, true, 36.678, 101.766),
        def("south", "城南新区", true, true, 36.528, 101.732),
        def("jk", "经开区", true, true, 36.546, 101.868),
        def("hh", "海湖新区", true, true, 36.652, 101.682),
        def("sw", "生物园区", true, true, 36.724, 101.792),
        def("zb", "装备园区", true, false, 36.498, 101.668),
        def("db", "多巴", true, true, 36.662, 101.522),
        def("other", "其他", true, true, 36.708, 101.548)
    );

    private final ObjectProvider<DictService> dictServiceProvider;

    public List<DistrictDef> listAll() {
        List<DistrictDef> fromDict = loadFromDict();
        return fromDict.isEmpty() ? FALLBACK : fromDict;
    }

    public List<DistrictDef> listForTraffic() {
        return listAll().stream().filter(DistrictDef::traffic).toList();
    }

    public List<DistrictDef> listForDetail() {
        return listAll().stream().filter(DistrictDef::detail).toList();
    }

    public List<String> labels() {
        return listAll().stream().map(DistrictDef::label).toList();
    }

    public Map<String, String> labelToProp() {
        Map<String, String> map = new LinkedHashMap<>();
        for (DistrictDef d : listAll()) {
            map.put(d.label(), d.prop());
        }
        return map;
    }

    /** 客户 Excel / 旧表单常用简称 → 标准片区名 */
    private static final Map<String, String> ALIASES = Map.ofEntries(
        Map.entry("东区", "城东区"),
        Map.entry("西区", "城西区"),
        Map.entry("北区", "城北区"),
        Map.entry("南区", "城南新区"),
        Map.entry("城西新区", "城西区"),
        Map.entry("城东", "城东区"),
        Map.entry("城西", "城西区"),
        Map.entry("城北", "城北区"),
        Map.entry("eastDistrict", "城东区"),
        Map.entry("westDistrict", "城西区"),
        Map.entry("chengxiNewDistrict", "城西区"),
        Map.entry("northDistrict", "城北区"),
        Map.entry("southDistrict", "城南新区"),
        Map.entry("southNewDistrict", "城南新区"),
        Map.entry("haihuNewDistrict", "海湖新区"),
        Map.entry("economicDevelopmentZone", "经开区"),
        Map.entry("biotechPark", "生物园区"),
        Map.entry("equipmentPark", "装备园区"),
        Map.entry("duoba", "多巴"),
        Map.entry("other", "其他")
    );

    public static String exactRoutingRegion(String value) {
        if (!StringUtils.hasText(value)) return "";
        String text = value.strip();
        for (DistrictDef district : FALLBACK) {
            if (!"other".equals(district.prop()) && text.equalsIgnoreCase(district.prop())) return district.label();
        }
        return ALIASES.getOrDefault(text, text);
    }

    public String normalize(String district) {
        if (!StringUtils.hasText(district)) {
            return "其他";
        }
        String text = district.trim();
        String aliased = ALIASES.get(text);
        if (aliased != null) {
            text = aliased;
        }
        List<DistrictDef> all = listAll();
        for (DistrictDef d : all) {
            if (text.equalsIgnoreCase(d.label()) || text.equalsIgnoreCase(d.prop())) {
                return d.label();
            }
        }
        for (DistrictDef d : all) {
            String shortName = d.label().replace("区", "").replace("新区", "");
            if (text.contains(d.label()) || (StringUtils.hasText(shortName) && text.contains(shortName))) {
                return d.label();
            }
        }
        return "其他";
    }

    public String toProp(String district) {
        String label = normalize(district);
        return labelToProp().getOrDefault(label, "other");
    }

    /** 列表筛选：同一片区的中文名、字典码、历史表单码都要命中。 */
    public List<String> matchValues(String district) {
        if (!StringUtils.hasText(district)) {
            return List.of();
        }
        String raw = district.trim();
        String label = normalize(raw);
        LinkedHashSet<String> values = new LinkedHashSet<>();
        values.add(raw);
        values.add(label);
        for (DistrictDef item : listAll()) {
            if (label.equals(item.label()) || raw.equalsIgnoreCase(item.prop()) || raw.equalsIgnoreCase(item.label())) {
                values.add(item.prop());
                values.add(item.label());
            }
        }
        for (Map.Entry<String, String> alias : ALIASES.entrySet()) {
            if (label.equals(alias.getValue()) || raw.equalsIgnoreCase(alias.getKey())) {
                values.add(alias.getKey());
                values.add(alias.getValue());
            }
        }
        values.removeIf(value -> value == null || value.isBlank());
        return new ArrayList<>(values);
    }

    public String toPropForDetail(String district) {
        String prop = toProp(district);
        boolean allowed = listForDetail().stream().anyMatch(d -> d.prop().equals(prop));
        return allowed ? prop : "other";
    }

    private List<DistrictDef> loadFromDict() {
        DictService dictService = dictServiceProvider.getIfAvailable();
        if (dictService == null) {
            return List.of();
        }
        List<DictDataDTO> rows;
        try {
            rows = dictService.getDictData(DICT_TYPE);
        } catch (Exception ex) {
            return List.of();
        }
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<DistrictDef> result = new ArrayList<>();
        for (DictDataDTO row : rows) {
            if (row == null || !StringUtils.hasText(row.getDictValue()) || !StringUtils.hasText(row.getDictLabel())) {
                continue;
            }
            String remark = row.getRemark() == null ? "" : row.getRemark();
            boolean traffic = !remark.contains("scope=") || remark.toLowerCase(Locale.ROOT).contains("traffic");
            boolean detail = !remark.contains("scope=") || remark.toLowerCase(Locale.ROOT).contains("detail");
            Double lat = parseDouble(LAT, remark);
            Double lng = parseDouble(LNG, remark);
            result.add(new DistrictDef(
                row.getDictValue().trim(),
                row.getDictLabel().trim(),
                traffic,
                detail,
                lat,
                lng
            ));
        }
        return result;
    }

    private static Double parseDouble(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            return null;
        }
        try {
            return Double.parseDouble(m.group(1));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static DistrictDef def(String prop, String label, boolean traffic, boolean detail, double lat, double lng) {
        return new DistrictDef(prop, label, traffic, detail, lat, lng);
    }

    public record DistrictDef(String prop, String label, boolean traffic, boolean detail, Double lat, Double lng) {
    }
}
