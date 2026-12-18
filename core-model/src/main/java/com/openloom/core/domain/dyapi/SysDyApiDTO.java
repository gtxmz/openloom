package com.openloom.core.domain.dyapi;

import com.easy.query.core.annotation.ColumnIgnore;
import com.easy.query.core.annotation.Encryption;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class SysDyApiDTO {
    private Long id;
    /**
     * 接口名称
     */
    @NotBlank(message = "接口名称不能为空")
    @Length(max = 50, message = "接口名称不能超过50个字符")
    private String name;
    /**
     * 接口路径（最终前端请求的url是/api/dyApi/{path}），开头的/api会被nginx去掉（用于区分请求的是后端接口还是前端网页，因为共用一个端口，如果不共用端口，也可以不需要这么弄）
     * 后端实际的接口是/dyApi/{path}，详见DynamicApiController；动态API各节点均可直接处理，不在/master前置下（不经leader转发）
     * path应以/开头，并且不以/结尾
     */
    @NotBlank(message = "接口路径不能为空")
    @Length(max = 255, message = "接口路径不能超过255个字符")
    private String path;
    /**
     * http请求方法
     */
    @NotEmpty(message = "请求方法不能为空")
    private List<String> methods;

    /**
     * 需要具备权限按钮
     */
    private List<String> perms;
    /**
     * 接口备注说明
     */
    @Length(max = 255, message = "接口备注说明不能超过255个字符")
    private String remark;
    /**
     * 接口的动态脚本（SCRIPT=Java脚本；SQL=手写SQL）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存
    private String script;
    /**
     * 接口来源（HTTP=动态接口；MCP=MCP服务内建接口，默认 HTTP）
     */
    private DyApiOriginEnum origin;
    /**
     * 接口是否启用
     */
    @NotNull(message = "`是否启用`不能为空")
    private Boolean enable;
    /**
     * 是否允许匿名访问（默认否）：开启后未登录请求仅允许只读执行，
     * 写操作（表绑定增删改/手写SQL写语句/脚本）必须登录并按权限执行
     */
    private Boolean anonymous;
    /**
     * 脚本执行超时（秒），空=按场景默认
     */
    @Max(value = 86400, message = "脚本执行超时不能大于86400秒（24小时）")
    @Min(value = 1, message = "脚本执行超时不能小于1秒")
    private Integer timeout;
    /**
     * 接口类型（SCRIPT=Java脚本；TABLE=表绑定；SQL=手写SQL），空按 SCRIPT 处理（存量数据兼容）
     */
    private DyApiTypeEnum apiType;
    /**
     * 数据源名称（空=默认数据源；表绑定/手写SQL 使用）
     */
    @Length(max = 50, message = "数据源名称不能超过50个字符")
    private String dsName;
    /**
     * 绑定的数据库表名（表绑定类使用）
     */
    @Length(max = 100, message = "绑定的数据库表名不能超过100个字符")
    private String tableName;
    /**
     * 表绑定操作的CRUD类型（LIST/DETAIL/ADD/UPDATE/DELETE）
     */
    private DyApiCrudEnum crudType;
    /**
     * 租户列名（可选；配置后增删改查自动附加当前租户条件）
     */
    @Length(max = 100, message = "租户列名不能超过100个字符")
    private String tenantColumn;
    /**
     * 入参定义（JSON数组：名称/类型/位置/必填/说明/默认值/枚举/示例/子结构；HTTP 调试与 MCP inputSchema 同源）
     */
    private List<DyApiParam> params;
    /**
     * 启用字段清单（表绑定=前端勾选子集、保存时按列元数据刷新，裁剪返回列/限制写入列、未勾选列仍可过滤/排序；
     * 新增/修改类保存时自动剔除系统维护列（deleted/审计/租户），id 由系统生成；手写SQL类由前端试运行推算后提交）
     */
    private List<DyApiField> responseFields;
    /**
     * 当前生效版本号（0=从未发布）
     */
    private Integer version;
    /**
     * 最新版本号（展示口径：max(当前生效版本, 版本表现存最大版本)）
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private Integer latestVersion;
    /**
     * 是否存在未发布草稿
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private Boolean hasDraft;
    /**
     * 未发布草稿设计定义（JSON，仅编辑页回填使用，运行时不读）
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private String draftDefinition;
    /**
     * 数据处理流定义（设计 JSON 的 flow 键：nodes/edges/failurePolicy；DATA_FLOW 类型随草稿/版本 JSON 保存）
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private Object flow;
    /**
     * 当前生效的数据处理流定义原文（实体列 flow_definition 的投影，运行时执行/匿名只读校验使用）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，DTO 投影读取必须解密
    private String flowDefinition;
    /**
     * 是否异步执行（立即返回运行实例ID，后台执行；DATA_FLOW 类型可选）
     */
    private Boolean asyncEnabled;
    /**
     * 草稿保存时间
     */
    private LocalDateTime draftUpdateTime;
    /**
     * 是否仅同步元数据并发布已存内容（列表页发布用；true=设计内容取草稿/当前生效版本，忽略本请求的设计字段）
     */
    @ColumnIgnore
    private Boolean metaOnly;

    public SysDyApiEntity toEntity() {
        return BeanUtils.copyProperties(this, SysDyApiEntity.class);
    }
}
