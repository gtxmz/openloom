package com.openloom.core.dataflow.notify;

import com.openloom.dataflow.engine.node.PropertyField;

import java.util.List;

/**
 * 渠道类型元数据：渠道管理弹窗按 params 动态渲染参数表单。
 *
 * @param typeCode    类型编码
 * @param displayName 类型显示名
 * @param params      参数表单字段
 * @since 0.0.1
 */
public record NotifyChannelTypeMeta(String typeCode, String displayName, List<PropertyField> params) {
    public NotifyChannelTypeMeta {
        params = params == null ? List.of() : List.copyOf(params);
    }
}
