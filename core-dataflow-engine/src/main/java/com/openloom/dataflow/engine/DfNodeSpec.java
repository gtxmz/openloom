package com.openloom.dataflow.engine;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 定义中的节点：id 为图内唯一标识，type 对应 NodeHandler 类型，properties 为节点配置。
 *
 * @since 0.0.1
 */
@Data
public class DfNodeSpec {
    /**
     * 节点ID（图内唯一）
     */
    private String id;
    /**
     * 节点类型（builtin:* / biz:*）
     */
    private String type;
    /**
     * 节点显示名称
     */
    private String name;
    /**
     * 画布横坐标
     */
    private Double x;
    /**
     * 画布纵坐标
     */
    private Double y;
    /**
     * 节点配置
     */
    private Map<String, Object> properties = new LinkedHashMap<>();
}
