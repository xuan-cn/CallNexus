package org.dromara.ai.service.model;

/**
 * 计划停水地图入口。
 * 路径取自供水对接配置 outageMap，换地址只改配置即可。
 */
public record WaterOutageMapResult(
    boolean ok,
    boolean configured,
    String mapUrl,
    String speakableSummary,
    String message
) {
}
