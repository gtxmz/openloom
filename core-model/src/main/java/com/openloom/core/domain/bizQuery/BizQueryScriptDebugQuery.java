package com.openloom.core.domain.bizQuery;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 查询脚本试运行参数：可传未保存的脚本内容，也可按脚本ID取主表草稿内容。
 */
@Data
public class BizQueryScriptDebugQuery {
    /**
     * 脚本ID（内容为空时按此ID取主表工作副本）
     */
    private Long scriptId;
    /**
     * 脚本内容（优先于脚本ID对应的主表内容，用于编辑器未保存即试运行）
     */
    private String content;
    /**
     * 脚本类型（为空时取脚本ID对应记录的类型）
     */
    private String scene;
    /**
     * 试运行所用数据模型ID
     */
    @NotNull(message = "数据模型ID不能为空")
    private Long modelId;
    /**
     * 声明返回列（编辑器当前值，非 null 时优先于脚本ID对应记录）
     */
    private List<String> declaredColumns;
    /**
     * 能力声明（编辑器当前值，非 null 时优先于脚本ID对应记录）
     */
    private List<String> declaredCaps;
    /**
     * 可跨模型访问的模型编码（编辑器当前值，非 null 时优先于脚本ID对应记录）
     */
    private List<String> resources;
    /**
     * 试运行参数（脚本内通过 params 读取）
     */
    private Map<String, Object> params;
    /**
     * 页码（空按1）
     */
    private Integer pageNum;
    /**
     * 每页行数（空按20，上限500）
     */
    private Integer pageSize;
}
