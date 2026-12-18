package com.openloom.core.domain.dyapi;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.Encryption;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.dyapi.proxy.SysDyApiEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dynamic_api", comment = "动态API")
@TableIndex(name = "idx_dapi_path", fields = {"path"}, comment = "动态API请求解析热路径")
@EasyAlias("dyApi")
@EntityFileProxy
@FieldNameConstants
public class SysDyApiEntity extends Entity implements ProxyEntityAvailable<SysDyApiEntity, SysDyApiEntityProxy> {
    /**
     * 接口名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "接口名称")
    private String name;
    /**
     * 接口路径（最终前端请求的url是/api/dyApi/{path}），开头的/api会被nginx去掉（用于区分请求的是后端接口还是前端网页，因为共用一个端口，如果不共用端口，也可以不需要这么弄）
     * 后端实际的接口是/dyApi/{path}，详见DynamicApiController；动态API各节点均可直接处理，不在/master前置下（不经leader转发）
     * path应以/开头，并且不以/结尾
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "接口路径（最终前端请求的url是/api/dyApi/{path}），开头的/api会被nginx去掉（用于区分请求的是后端接口还是前端网页，因为共用一个端口，如果不共用端口，也可以不需要这么弄）")
    private String path;
    /**
     * http请求方法
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "http请求方法")
    private List<String> methods;
    /**
     * 需要具备权限按钮
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000, comment = "需要具备权限按钮")
    private List<String> perms;
    /**
     * 接口备注说明
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "接口备注说明")
    private String remark;
    /**
     * 接口的动态脚本
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "接口的动态脚本")
    private String script;
    /**
     * 接口来源（HTTP=动态接口；MCP=MCP服务内建接口，默认 HTTP）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, defaultValue = "'HTTP'", comment = "接口来源（HTTP=动态接口；MCP=MCP服务内建接口）")
    private DyApiOriginEnum origin;
    /**
     * 接口是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "接口是否启用")
    private Boolean enable;
    /**
     * 是否允许匿名访问（默认否）：开启后未登录请求仅允许只读执行，
     * 写操作（表绑定增删改/手写SQL写语句/脚本）必须登录并按权限执行
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否允许匿名访问（默认否；开启后匿名仅允许只读）")
    private Boolean anonymous;
    /**
     * 脚本执行超时（秒），空=按场景默认
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "脚本执行超时（秒），空=按场景默认")
    private Integer timeout;
    /**
     * 接口类型（SCRIPT=Java脚本；TABLE=表绑定；SQL=手写SQL），空按 SCRIPT 处理（存量数据兼容）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "接口类型（SCRIPT=Java脚本；TABLE=表绑定；SQL=手写SQL），空按SCRIPT处理")
    private DyApiTypeEnum apiType;
    /**
     * 数据源名称（空=默认数据源；表绑定/手写SQL 使用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "数据源名称（空=默认数据源；表绑定/手写SQL使用）")
    private String dsName;
    /**
     * 绑定的数据库表名（表绑定类使用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "绑定的数据库表名（表绑定类使用）")
    private String tableName;
    /**
     * 表绑定操作的CRUD类型
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "表绑定操作的CRUD类型（LIST/DETAIL/ADD/UPDATE/DELETE）")
    private DyApiCrudEnum crudType;
    /**
     * 租户列名（可选；配置后增删改查自动附加当前租户条件，如 comp_id）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "租户列名（可选，配置后增删改查自动附加当前租户条件）")
    private String tenantColumn;
    /**
     * 入参定义（JSON数组：名称/类型/位置/必填/说明/默认值/枚举/示例/子结构；HTTP 调试与 MCP inputSchema 同源）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "入参定义（JSON数组，供HTTP调试预填与MCP工具inputSchema）")
    private List<DyApiParam> params;
    /**
     * 启用字段清单（表绑定=前端勾选子集，裁剪返回列/限制写入列、未勾选列仍可过滤/排序；
     * 新增/修改类保存时自动剔除系统维护列（deleted/审计/租户），id 由系统生成；手写SQL 由保存前试运行的结果集元数据推算）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "启用字段清单（JSON数组，供动态页面设计器组件自动绑定；表绑定为勾选子集）")
    private List<DyApiField> responseFields;
    /**
     * 当前生效版本号（0=从未发布）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "当前生效版本号（0=从未发布）")
    private Integer version;
    /**
     * 历史最大版本号（仅用于取号，不回退）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "历史最大版本号（仅用于取号，不回退）")
    private Integer maxVersion;
    /**
     * 未发布草稿设计定义（JSON，含脚本，整列加密）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "未发布草稿设计定义（JSON，含脚本）")
    private String draftDefinition;
    /**
     * 草稿保存时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "草稿保存时间")
    private LocalDateTime draftUpdateTime;
    /**
     * 当前生效的数据处理流定义（JSON：nodes/edges/failurePolicy，DATA_FLOW 类型使用，整列加密）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "当前生效的数据处理流定义（JSON，DATA_FLOW 类型使用）")
    private String flowDefinition;
    /**
     * 是否异步执行（立即返回运行实例ID，后台执行；DATA_FLOW 类型可选）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否异步执行（立即返回运行实例ID，后台执行）")
    private Boolean asyncEnabled;

    public SysDyApiDTO toVo() {
        return BeanUtils.copyProperties(this, SysDyApiDTO.class);
    }
}
