package org.dromara.customer.water.domain.dto;

import cn.idev.excel.annotation.ExcelProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public final class WaterArrearsOutageDtos {
    private WaterArrearsOutageDtos() {
    }

    @Data
    public static class Query {
        private String keyword;
        private String status;
        private String accountNo;
    }

    @Data
    public static class SaveRequest {
        @NotBlank
        private String accountNo;
        @NotBlank
        private String accountName;
        @NotBlank
        private String meterNo;
        @NotNull
        private Integer arrearsMonths;
        @NotBlank
        private String arrearsPeriod;
        @NotNull
        private BigDecimal arrearsAmount;
        @NotBlank
        private String address;
        @NotBlank
        private String phone;
        private String remark;
        /** 可选留痕；不填则新建时记当前时间 */
        private String startTime;
        /** 通水时由系统写入，不必手填 */
        private String endTime;
        /** ACTIVE | RESTORED | VOID；新建默认 ACTIVE */
        private String status;
    }

    @Data
    public static class View {
        private Long id;
        private String accountNo;
        private String accountName;
        private String meterNo;
        private Integer arrearsMonths;
        private String arrearsPeriod;
        private BigDecimal arrearsAmount;
        private String address;
        private String phone;
        private String remark;
        private String startTime;
        private String endTime;
        private String status;
        private String statusLabel;
        private String createTime;
        private String updateTime;
    }

    @Data
    public static class TemplateRow {
        @ExcelProperty("户号*")
        private String accountNo;
        @ExcelProperty("用户姓名*")
        private String accountName;
        @ExcelProperty("水表编号*")
        private String meterNo;
        @ExcelProperty("欠费月份*")
        private String arrearsMonths;
        @ExcelProperty("欠费周期*")
        private String arrearsPeriod;
        @ExcelProperty("欠费金额*")
        private String arrearsAmount;
        @ExcelProperty("用户地址*")
        private String address;
        @ExcelProperty("联系电话*")
        private String phone;
        @ExcelProperty("备注")
        private String remark;
    }

    @Data
    public static class ImportResult {
        private int totalCount;
        private int validCount;
        private int skippedCount;
        private List<SaveRequest> rows = new ArrayList<>();
    }

    @Data
    public static class ImportCommitRequest {
        /** append | replace */
        private String mode = "append";
        private List<SaveRequest> rows = new ArrayList<>();
    }
}
