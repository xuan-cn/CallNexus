package org.dromara.customer.water.domain.dto;

import cn.idev.excel.annotation.ExcelProperty;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class WaterOutageDtos {
    private WaterOutageDtos() {
    }

    @Data
    public static class Query {
        private String templateCode;
        private String status;
        private String keyword;
        private String publishStatus;
    }

    @Data
    public static class SaveRequest {
        @NotBlank
        private String templateCode;
        private String subTemplate;
        private String title;
        private String reason;
        private String sourceUnit;
        private String startTime;
        private String endTime;
        private BigDecimal expectedHours;
        private String impactScope;
        private String geomJson;
        private List<String> emergencyPoints = new ArrayList<>();
        private String announceBody;
        private List<String> warmTips = new ArrayList<>();
        private Map<String, Object> extra;
        private List<AccountItem> accounts = new ArrayList<>();
        /** DRAFT | ACTIVE */
        private String status;
    }

    @Data
    public static class AccountItem {
        @NotBlank
        private String accountNo;
        private String accountName;
        private String meterNo;
        private String address;
        private String phone;
        private Integer arrearsMonths;
        private String arrearsPeriod;
        private BigDecimal arrearsAmount;
        private String remark;
    }

    @Data
    public static class NoticeView {
        private Long id;
        private String templateCode;
        private String templateLabel;
        private String subTemplate;
        private String title;
        private String reason;
        private String sourceUnit;
        private String startTime;
        private String endTime;
        private BigDecimal expectedHours;
        private String impactScope;
        private String geomJson;
        private List<String> emergencyPoints = new ArrayList<>();
        private String announceBody;
        private List<String> warmTips = new ArrayList<>();
        private String publishStatus;
        private String publishStatusLabel;
        private String publishedAt;
        private String visibility;
        private String visibilityLabel;
        private Boolean canPublish;
        private String status;
        private String statusLabel;
        private Map<String, Object> extra;
        private Integer accountCount;
        private List<AccountItem> accounts = new ArrayList<>();
        private String createTime;
        private String updateTime;
    }

    /**
     * 下载模板用：单行表头（* 为必填；备注可选）。
     */
    @Data
    public static class TemplateRow {
        @ExcelProperty("\u6237\u53f7*")
        private String accountNo;
        @ExcelProperty("\u7528\u6237\u59d3\u540d*")
        private String accountName;
        @ExcelProperty("\u6c34\u8868\u7f16\u53f7*")
        private String meterNo;
        @ExcelProperty("\u6b20\u8d39\u6708\u4efd*")
        private String arrearsMonths;
        @ExcelProperty("\u6b20\u8d39\u5468\u671f*")
        private String arrearsPeriod;
        @ExcelProperty("\u6b20\u8d39\u91d1\u989d*")
        private String arrearsAmount;
        @ExcelProperty("\u7528\u6237\u5730\u5740*")
        private String address;
        @ExcelProperty("\u8054\u7cfb\u7535\u8bdd*")
        private String phone;
        @ExcelProperty("\u5907\u6ce8")
        private String remark;
    }

    @Data
    public static class ImportResult {
        private int totalCount;
        private int validCount;
        private int skippedCount;
        private List<AccountItem> accounts = new ArrayList<>();
    }

    @Data
    public static class MapUrlView {
        private String mapUrl;
        private Boolean configured;
        /** GIS=威派格受影响用户；LEGACY=二级天地图静态入口 */
        private String source;
        /** When configured but mapUrl empty: unreachable intranet / token error detail */
        private String message;
    }

    @Data
    public static class MapCallbackRequest {
        private String impactScope;
        private String geomJson;
        private List<AccountItem> accounts = new ArrayList<>();
    }
}
