package org.dromara.customer.water.support;

import org.dromara.customer.water.domain.dto.WaterDtos;

import java.util.ArrayList;
import java.util.List;

public final class WaterDefaults {
    private WaterDefaults() {
    }

    public static List<WaterDtos.EndpointConfig> endpoints() {
        List<WaterDtos.EndpointConfig> list = new ArrayList<>();
        list.add(endpoint("accountByPhone", "手机号查户号", "/account-by-phone", "平台→客户"));
        list.add(endpoint("billing", "水费查询", "/billing", "平台→客户"));
        list.add(endpoint("outage", "停水信息", "/outage", "平台→客户"));
        list.add(endpoint("outageMap", "计划停水地图", "", "二级天地图入口"));
        list.add(endpoint("accountProfile", "用户基础信息", "/account-profile", "平台→客户"));
        list.add(endpoint("departments", "转办部门树", "/departments", "平台→客户"));
        list.add(endpoint("departmentSuggest", "转办部门建议", "/departments/suggest", "平台→客户"));
        list.add(endpoint("ticketPush", "二级工单推送", "/tickets/push", "平台→客户"));
        list.add(endpoint("ticketUrge", "工单催办", "/tickets/urge", "平台→客户"));
        list.add(endpoint("ticketResend", "工单重发补充", "/tickets/resend", "平台→客户"));
        list.add(endpoint("ticketTerminate", "工单终止", "/tickets/terminate", "平台→客户"));
        list.add(endpoint("ticketFollow", "工单跟进/新诉求", "/tickets/follow", "平台→客户"));
        list.add(endpoint("ticketCallback", "工单状态回调", "/tickets/callback", "客户→平台"));
        list.add(endpoint("ticketStatus", "工单状态查询", "/tickets/status", "平台→客户"));
        return list;
    }

    /** 默认：12345 / 媒体相关号码强制走人工（需配合呼入路由到人工队列） */
    public static List<WaterDtos.ForceHumanRule> forceHumanRules() {
        List<WaterDtos.ForceHumanRule> list = new ArrayList<>();
        list.add(rule(true, "ANY", "12345", "GOV_12345", "12345转办",
            "12345 来电应直达人工坐席，不走智能问答；请在呼入路由将该号码指到人工队列。"));
        list.add(rule(true, "ANY", "regex:(媒体|记者|报社|电台|电视台)", "MEDIA", "媒体来电",
            "媒体来电应直达人工坐席；请配置对应 DID/主叫识别并路由到人工队列。"));
        return list;
    }

    private static WaterDtos.EndpointConfig endpoint(String key, String name, String path, String direction) {
        WaterDtos.EndpointConfig item = new WaterDtos.EndpointConfig();
        item.setKey(key);
        item.setName(name);
        item.setEnabled(true);
        item.setPath(path);
        item.setDirection(direction);
        return item;
    }

    private static WaterDtos.ForceHumanRule rule(boolean enabled, String matchField, String pattern,
                                                 String callSource, String label, String hint) {
        WaterDtos.ForceHumanRule item = new WaterDtos.ForceHumanRule();
        item.setEnabled(enabled);
        item.setMatchField(matchField);
        item.setPattern(pattern);
        item.setCallSource(callSource);
        item.setLabel(label);
        item.setHint(hint);
        return item;
    }
}
