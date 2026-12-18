package com.openloom.core.domain.configSync;

import com.easy.query.core.annotation.Table;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizDesign.SysBizScriptEntity;
import com.openloom.core.domain.bizDesign.SysBizViewEntity;
import com.openloom.core.domain.bizDesign.SysBizViewVersionEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowVersionEntity;
import com.openloom.core.domain.bizModule.SysBizModuleEntity;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryPlanEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryScriptEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryScriptVersionEntity;
import com.openloom.core.domain.dict.SysDictEntity;
import com.openloom.core.domain.dict.SysDictItemEntity;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.dyapi.SysDynamicApiVersionEntity;
import com.openloom.core.domain.mcp.SysMcpServerEntity;
import com.openloom.core.domain.mcp.SysMcpToolEntity;
import com.openloom.core.domain.dypage.SysDynamicPageEntity;
import com.openloom.core.domain.dypage.SysDynamicPageVersionEntity;
import com.openloom.core.domain.onlineComp.SysOnlineCompEntity;
import com.openloom.core.domain.onlineComp.SysOnlineCompVersionEntity;
import lombok.Getter;

/**
 * 配置同步对象类型：测试区 → 正式区的「冻结清单」与「同步清单」同源，声明顺序即落库依赖顺序。
 * <p>
 * 冻结（正式区禁止本地写入）与同步（正式区唯一变更来源）必须同时覆盖同一份清单，
 * 否则某一类对象被冻结却无法同步，正式区将永久无法变更该类配置。
 * <p>
 * 业务键用于同步预检的 ID 占用判定：正式区已存在同 ID 但业务键不同时视为冲突并阻断，
 * 避免把两条不同的配置静默覆盖成一条。
 */
@Getter
public enum SyncObjectKind {
    /**
     * 数据字典（无上级依赖，被模型字段、页面配置等广泛引用）
     */
    DICT("数据字典", SysDictEntity.class, null, null, "code"),
    /**
     * 字典项（从属字典，不可单独作为同步入口：选择字典即整体同步其全部字典项）
     */
    DICT_ITEM("字典项", false, SysDictItemEntity.class, null, null, DICT, "dictId", "dictId", "value"),
    /**
     * 业务模块（无上级依赖）
     */
    BIZ_MODULE("业务模块", SysBizModuleEntity.class, null, null, "name"),
    /**
     * 业务（依赖业务模块）
     */
    BUSINESS("业务", SysBusinessEntity.class, null, null, "name"),
    /**
     * 数据模型（依赖业务）
     */
    DATA_MODEL("数据模型", SysBizDataModelEntity.class, null, null, "code"),
    /**
     * 数据模型字段（从属数据模型，不可单独作为同步入口：选择数据模型即整体同步其全部字段）
     */
    DATA_MODEL_FIELD("模型字段", false, SysBizDataModelFieldEntity.class, null, null,
            DATA_MODEL, "modelId", "modelId", "fieldKey"),
    /**
     * 业务脚本（依赖业务）
     */
    BIZ_SCRIPT("业务脚本", SysBizScriptEntity.class, null, null, "businessId", "name"),
    /**
     * 查询脚本（依赖业务）
     */
    QUERY_SCRIPT("查询脚本", SysBizQueryScriptEntity.class, SysBizQueryScriptVersionEntity.class, "scriptId", "businessId", "scene", "name"),
    /**
     * 查询方案（依赖数据模型与查询脚本）
     */
    QUERY_PLAN("查询方案", SysBizQueryPlanEntity.class, null, null, "modelId", "scene", "name"),
    /**
     * 在线组件（被动态页面/业务视图以 x-online-{code} 引用；无上级依赖）
     */
    ONLINE_COMP("在线组件", SysOnlineCompEntity.class, SysOnlineCompVersionEntity.class, "compId", "code"),
    /**
     * 业务视图（依赖业务与数据模型）
     */
    BIZ_VIEW("业务视图", SysBizViewEntity.class, SysBizViewVersionEntity.class, "viewId", "code"),
    /**
     * 工作流（依赖业务与业务视图）
     */
    BIZ_WORKFLOW("工作流", SysBizWorkflowEntity.class, SysBizWorkflowVersionEntity.class, "workflowId", "businessId", "name"),
    /**
     * 动态页面（依赖业务视图、工作流、数据模型等全部设计对象）
     */
    DYNAMIC_PAGE("动态页面", SysDynamicPageEntity.class, SysDynamicPageVersionEntity.class, "pageId", "parentId", "name"),
    /**
     * 动态接口（依赖数据模型）
     */
    DY_API("动态接口", SysDyApiEntity.class, SysDynamicApiVersionEntity.class, "apiId", "path"),
    /**
     * MCP服务（MCP服务的密钥绑定与调用日志属环境本地资源，不纳入同步）
     */
    MCP_SERVER("MCP服务", SysMcpServerEntity.class, null, null, "serverKey"),
    /**
     * MCP工具（从属MCP服务，随服务整体同步）
     */
    MCP_TOOL("MCP工具", false, SysMcpToolEntity.class, null, null, MCP_SERVER, "serverId", "serverId", "toolName");

    /**
     * 中文名称（预览报表与前端展示使用）
     */
    private final String label;
    /**
     * 是否可作为同步入口：从属对象随父对象整体搬运，不出现在候选清单里
     */
    private final boolean selectable;
    /**
     * 从属的父对象类型，独立对象为 null
     */
    private final SyncObjectKind owner;
    /**
     * 从属对象指向父对象的属性名，独立对象为 null
     */
    private final String ownerForeignKey;
    /**
     * 主表实体类型
     */
    private final Class<?> entityClass;
    /**
     * 版本表实体类型，无版本管理的对象为 null
     */
    private final Class<?> versionEntityClass;
    /**
     * 版本表指向主表的外键属性名，无版本管理时为 null
     */
    private final String versionForeignKey;
    /**
     * 业务键属性（按声明顺序拼接成业务键字符串，用于同 ID 冲突判定）
     */
    private final String[] businessKeyFields;

    SyncObjectKind(String label, Class<?> entityClass, Class<?> versionEntityClass, String versionForeignKey,
                   String... businessKeyFields) {
        this(label, true, entityClass, versionEntityClass, versionForeignKey, null, null, businessKeyFields);
    }

    SyncObjectKind(String label, boolean selectable, Class<?> entityClass, Class<?> versionEntityClass,
                   String versionForeignKey, SyncObjectKind owner, String ownerForeignKey,
                   String... businessKeyFields) {
        this.label = label;
        this.selectable = selectable;
        this.owner = owner;
        this.ownerForeignKey = ownerForeignKey;
        this.entityClass = entityClass;
        this.versionEntityClass = versionEntityClass;
        this.versionForeignKey = versionForeignKey;
        this.businessKeyFields = businessKeyFields;
    }

    /**
     * 是否从属对象（随父对象整体同步，不单独选择）
     *
     * @return 从属对象返回 true
     */
    public boolean isOwned() {
        return owner != null;
    }

    /**
     * 主表物理表名（取自实体上的 {@code @Table} 注解）
     *
     * @return 物理表名
     */
    public String getTableName() {
        var table = entityClass.getAnnotation(Table.class);
        return table == null ? entityClass.getSimpleName() : table.value();
    }

    /**
     * 版本表物理表名（取自版本实体上的 {@code @Table} 注解）
     *
     * @return 物理表名，无版本管理的对象返回 null
     */
    public String getVersionTableName() {
        if (versionEntityClass == null) {
            return null;
        }
        var table = versionEntityClass.getAnnotation(Table.class);
        return table == null ? versionEntityClass.getSimpleName() : table.value();
    }

    /**
     * 是否含版本表（业务视图、工作流、动态页面、动态接口、查询脚本有版本链）
     *
     * @return 含版本表返回 true
     */
    public boolean hasVersions() {
        return versionEntityClass != null;
    }

    /**
     * 按实体类型定位对象种类（主表与版本表都归属同一对象种类，冻结校验共用）
     *
     * @param entityClass 实体类型，可为 null
     * @return 命中的对象种类，不属于同步范围返回 null
     */
    public static SyncObjectKind of(Class<?> entityClass) {
        if (entityClass == null) {
            return null;
        }
        for (var kind : values()) {
            if (kind.entityClass == entityClass || kind.versionEntityClass == entityClass) {
                return kind;
            }
        }
        return null;
    }
}
