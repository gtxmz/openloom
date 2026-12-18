package com.openloom.core.domain.dyapi;

import lombok.Data;

import java.util.Map;

/**
 * 动态接口调试/字段推算请求：调试执行的是当前编辑内容（未保存的草稿），与保存后行为可能存在差异
 */
@Data
public class DyApiDebugDTO {
    /**
     * 调试的接口草稿（当前编辑内容，未保存；必填，草稿允许字段不完整）
     */
    private SysDyApiDTO api;
    /**
     * 模拟的请求方法（调试面板请求描述用，调试不校验方法与接口配置的匹配）
     */
    private String method;
    /**
     * 模拟的请求内容类型（json/x-www-form-urlencoded/form-data/text，调试面板请求描述用）
     */
    private String contentType;
    /**
     * URL/表单参数（键→值）
     */
    private Map<String, String> query;
    /**
     * 请求头（键→值）
     */
    private Map<String, String> header;
    /**
     * 请求体原文
     */
    private String body;
}
