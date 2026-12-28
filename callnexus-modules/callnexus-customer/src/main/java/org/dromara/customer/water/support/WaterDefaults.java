package org.dromara.customer.water.support;

import org.dromara.customer.water.domain.dto.WaterDtos;

import java.util.ArrayList;
import java.util.List;

public final class WaterDefaults {
    private WaterDefaults() {
    }

    public static List<WaterDtos.PlatformConfig> platforms() {
        List<WaterDtos.PlatformConfig> list = new ArrayList<>();
        list.add(revenuePlatform());
        list.add(pipeNetworkPlatform());
        list.add(platform("P2", "平台二", "API_KEY"));
        list.add(platform("P3", "平台三", "BEARER"));
        list.add(gisPlatform());
        return list;
    }

    public static List<WaterDtos.EndpointConfig> endpoints() {
        List<WaterDtos.EndpointConfig> list = new ArrayList<>();
        list.add(endpoint("accountByPhone", "手机号查户号", "/meterInfo", "营收获取用户水表信息", "P1"));
        list.add(endpoint("accountProfile", "用户基础信息", "/userInfo", "平台→客户", "P1"));
        list.add(endpoint("billing", "余额查询", "/bill", "平台→客户", "P1"));
        list.add(endpoint("pay", "缴费记录", "/pay", "平台→客户", "P1"));
        list.add(endpoint("waterBill", "用水信息", "/waterBill", "平台→客户", "P1"));
        list.add(endpoint("outage", "停水信息", "/outage", "平台→客户", null));
        list.add(endpoint("outageMap", "\u8ba1\u5212\u505c\u6c34\u5730\u56fe", "", "legacy map URL fallback", null));
        list.add(endpoint("affectedUsersGis", "affected-users GIS", "/webgis/iframe.html", "Weipigis iframe", "GIS"));
        list.add(endpoint("departments", "转办部门树", "/departments", "平台→客户", null));
        list.add(endpoint("departmentSuggest", "转办部门建议", "/departments/suggest", "平台→客户", null));
        // 管网管理部 → customize-api（西宁智慧水务平台接口说明）
        list.add(endpoint("ticketPush", "二级工单创建",
            "/bpm/customize-api/{processId}/create-order/", "平台→客户", "PIPE"));
        list.add(endpoint("ticketUrge", "工单催办", "/tickets/urge", "平台→客户", null, false));
        list.add(endpoint("ticketResend", "工单重发补充", "/tickets/resend", "平台→客户", null, false));
        list.add(endpoint("ticketTerminate", "工单终止",
            "/bpm/customize-api/{ticketNo}/end", "平台→客户", "PIPE"));
        list.add(endpoint("ticketFollow", "工单跟进/新诉求", "/tickets/follow", "平台→客户", null, false));
        list.add(endpoint("ticketCallback", "工单状态回调(SynOrderState)", "/callback/home/SynOrderState", "客户→平台", null));
        list.add(endpoint("ticketStatus", "工单详情/历史",
            "/bpm/customize-api/instance/history/{ticketNo}", "平台→客户", "PIPE"));
        return list;
    }

    private static WaterDtos.PlatformConfig revenuePlatform() {
        WaterDtos.PlatformConfig item = platform("P1", "营收系统", "PASSWORD_LOGIN");
        item.setBaseUrl("http://192.168.0.6:15687/revenue/api");
        item.setUsername("test");
        item.setPassword("test");
        item.setTokenUrl("/login");
        item.setRemark("POST /login 换票；meterInfo/userInfo/pay/bill/waterBill");
        return item;
    }

    /**
     * 管网二级（customize-api）。
     * remark: adapter/processId/creatorId/creatorName；baseUrl 填 BPM 根地址，如 http://ip:8080。
     */
    private static WaterDtos.PlatformConfig pipeNetworkPlatform() {
        WaterDtos.PlatformConfig item = platform("PIPE", "管网二级", "BEARER");
        item.setBaseUrl("");
        item.setTimeoutMs(15000);
        item.setRemark("{\"adapter\":\"customize\",\"processId\":\"\",\"creatorId\":\"\",\"creatorName\":\"智能客服\"}");
        return item;
    }

    /**
     * GIS platform defaults for water-integration.
     * remark JSON holds paths that have no dedicated columns:
     * publicKeyPath, hashRoute.
     */
    private static WaterDtos.PlatformConfig gisPlatform() {
        WaterDtos.PlatformConfig item = platform("GIS", "Weipigis GIS", "PASSWORD_LOGIN");
        item.setBaseUrl("http://198.40.1.2:8877");
        item.setUsername("xnzhkf");
        item.setPassword("QVsYj@AY,WWcem7c");
        item.setAuthSecret("d2ViZ2lzOmNpdHkxMjM0");
        item.setTokenUrl("/main/auth/oauth/token");
        item.setTimeoutMs(15000);
        item.setRemark("{\"publicKeyPath\":\"/main/auth/token/issuePublicKey\",\"hashRoute\":\"/queryAffectedUsers\"}");
        return item;
    }

    private static WaterDtos.PlatformConfig platform(String code, String name, String authType) {
        WaterDtos.PlatformConfig item = new WaterDtos.PlatformConfig();
        item.setCode(code);
        item.setName(name);
        item.setEnabled(true);
        item.setBaseUrl("");
        item.setTimeoutMs(8000);
        item.setAuthType(authType);
        item.setAuthSecret("");
        item.setUsername("");
        item.setPassword("");
        item.setTokenUrl("");
        item.setRemark("");
        return item;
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

    private static WaterDtos.EndpointConfig endpoint(String key, String name, String path, String direction, String platformCode) {
        return endpoint(key, name, path, direction, platformCode, true);
    }

    private static WaterDtos.EndpointConfig endpoint(String key, String name, String path, String direction,
                                                     String platformCode, boolean enabled) {
        WaterDtos.EndpointConfig item = new WaterDtos.EndpointConfig();
        item.setKey(key);
        item.setName(name);
        item.setEnabled(enabled);
        item.setPath(path);
        item.setDirection(direction);
        item.setPlatformCode(platformCode);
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
