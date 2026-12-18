package com.openloom.core.domain.bizQuery;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * 查询脚本详情（编辑、发布、执行共用）。
 */
@Data
public class BizQueryScriptDTO {
    /**
     * 脚本ID
     */
    private Long id;
    /**
     * 所属业务ID
     */
    @NotNull(message = "所属业务不能为空")
    private Long businessId;
    /**
     * 脚本类型：QUERY_PAGE/QUERY_BY_IDS/LOOKUP/AGGREGATE/HOOK_BEFORE/HOOK_AFTER/CALC
     */
    @NotBlank(message = "脚本类型不能为空")
    private String scene;
    /**
     * 脚本名称
     */
    @NotBlank(message = "脚本名称不能为空")
    private String name;
    /**
     * 脚本说明
     */
    private String description;
    /**
     * 脚本内容
     */
    @NotNull(message = "脚本内容不能为空")
    private String content;
    /**
     * 执行超时（秒，空=按场景默认）
     */
    private Integer timeout;
    /**
     * 脚本可跨模型访问的模型编码清单
     */
    private List<String> resources;
    /**
     * 声明返回列
     */
    private List<String> declaredColumns;
    /**
     * 声明能力：filter/sort/exactTotal/export/keyword
     */
    private List<String> declaredCaps;
    /**
     * 当前生效版本号
     */
    private Integer currentVersion;
    /**
     * 状态：DRAFT/PUBLISHED/DISABLED
     */
    private String status;
}
