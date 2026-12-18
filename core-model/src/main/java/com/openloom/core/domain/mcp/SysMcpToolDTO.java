package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.dyapi.DyApiCrudEnum;
import com.openloom.core.domain.dyapi.DyApiOriginEnum;
import com.openloom.core.domain.dyapi.DyApiTypeEnum;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Pattern;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * MCP 工具 DTO：工具登记（绑定动态接口）与列表展示共用
 */
@Data
public class SysMcpToolDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 所属 MCP 服务ID
     */
    @NotNull(message = "所属服务不能为空")
    private Long serverId;
    /**
     * 绑定的动态接口ID
     */
    @NotNull(message = "绑定的动态接口不能为空")
    private Long apiId;
    /**
     * 工具名（服务内唯一；对外名称=服务前缀+工具名）
     */
    @NotBlank(message = "工具名不能为空")
    @Length(max = 100, message = "工具名不能超过100个字符")
    @Pattern(value = "^[A-Za-z0-9_-]+$", message = "工具名只能包含字母、数字、下划线与连字符")
    private String toolName;
    /**
     * 工具标题（供客户端展示）
     */
    @Length(max = 100, message = "工具标题不能超过100个字符")
    private String title;
    /**
     * 工具说明（进 MCP 工具 schema，供模型判断何时调用）
     */
    @Length(max = 500, message = "工具说明不能超过500个字符")
    private String description;
    /**
     * 是否只读（默认是）
     */
    private Boolean readonly;
    /**
     * 单次调用最大返回行数
     */
    private Integer maxRows;
    /**
     * 调用超时秒数（空=取接口配置与平台上限的较小值）
     */
    private Integer timeout;
    /**
     * 排序号
     */
    private Integer sort;
    /**
     * 是否启用
     */
    @NotNull(message = "`是否启用`不能为空")
    private Boolean enable;
    /**
     * 绑定接口的名称（列表展示，非库字段）
     */
    @ColumnIgnore
    private String apiName;
    /**
     * 绑定接口的路径（列表展示，非库字段）
     */
    @ColumnIgnore
    private String apiPath;
    /**
     * 绑定接口的类型（列表展示，非库字段）
     */
    @ColumnIgnore
    private DyApiTypeEnum apiType;
    /**
     * 绑定接口的读写类型（列表展示与编辑回显，非库字段；仅表绑定+LIST 时最大行数生效）
     */
    @ColumnIgnore
    private DyApiCrudEnum apiCrudType;
    /**
     * 绑定接口当前生效版本（列表展示，非库字段；0=未发布，工具不可见）
     */
    @ColumnIgnore
    private Integer apiVersion;
    /**
     * 绑定接口来源（列表展示与编辑回显，非库字段）
     */
    @ColumnIgnore
    private DyApiOriginEnum apiOrigin;
    /**
     * 内联接口定义（MCP 内建接口：非空时由 MCP 侧创建/更新并自动发布，非库字段）
     */
    @ColumnIgnore
    private SysDyApiDTO apiDraft;
    /**
     * 绑定接口要求的权限点（工具可见性过滤用，非库字段）
     */
    @ColumnIgnore
    private List<String> apiPerms;
    /**
     * 对外工具名（服务前缀+工具名，非库字段）
     */
    @ColumnIgnore
    private String externalName;
    /**
     * 工具入参 JSON Schema（由接口 params 生成，非库字段）
     */
    @ColumnIgnore
    private Map<String, Object> inputSchema;
    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 转为实体
     *
     * @return 工具实体
     */
    public SysMcpToolEntity toEntity() {
        return BeanUtils.copyProperties(this, SysMcpToolEntity.class);
    }
}