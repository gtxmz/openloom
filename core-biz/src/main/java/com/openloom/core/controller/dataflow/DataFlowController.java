package com.openloom.core.controller.dataflow;

import com.openloom.common.annotation.Log;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.dataflow.engine.DefinitionValidator;
import com.openloom.dataflow.engine.MaterializeBudget;
import com.openloom.dataflow.engine.node.NodeRegistry;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.NodeTypeMeta;
import com.openloom.core.dataflow.engine.node.builtin.DbWriteDdlHelper;
import com.openloom.dataflow.engine.node.builtin.TableRefs;
import com.openloom.core.domain.dataflow.SysDataFlowPreviewDTO;
import com.openloom.core.domain.dataflow.SysDataFlowRunQuery;
import com.openloom.core.domain.dataflow.SysDataFlowSyncColumnsDTO;
import com.openloom.core.domain.dataflow.SysDataFlowTestRunDTO;
import com.openloom.core.domain.dataflow.SysDataFlowValidateDTO;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.dataflow.IDataFlowRunService;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.easy.query.core.api.client.EasyQueryClient;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 数据处理流设计/运行辅助接口：节点元数据、定义校验、试运行、取消与运行记录（按宿主归属查询）。
 * <p>流程定义的保存与发布由宿主完成（动态接口 / 定时任务），本控制器不持有流实体。</p>
 *
 * @since 0.0.1
 */
@Controller
@Slf4j
@Valid
@SuperAdmin
public class DataFlowController {
    /**
     * 运行服务
     */
    @Inject
    private IDataFlowRunService dataFlowRunService;
    /**
     * 定义校验器
     */
    @Inject
    private DefinitionValidator validator;
    /**
     * 节点注册表
     */
    @Inject
    private NodeRegistry registry;
    /**
     * 参数配置（物化预算上限）
     */
    @Inject
    private IConfigService configService;

    /**
     * 节点类型元数据（按宿主场景过滤，缺省 API）
     *
     * @param scene 场景（API/TASK）
     * @return 节点类型清单
     */
    @Mapping("/dataflow/nodeTypes")
    public Object nodeTypes(String scene) {
        return registry.metas(parseScene(scene)).stream().map(NodeTypeMeta::toView).toList();
    }

    /**
     * 物化预算上限（界面展示与运行同源读取，未配置或非正数回退内置默认）
     *
     * @return 上限行数与字节数
     */
    @Mapping("/dataflow/materializeBudget")
    public Object materializeBudget() {
        var budget = MaterializeBudget.ofMb(configService.getLong(ConfigKey.DATAFLOW_MATERIALIZE_MAX_ROWS),
                configService.getDouble(ConfigKey.DATAFLOW_MATERIALIZE_MAX_MB));
        return Map.of("maxRows", budget.maxRows(), "maxBytes", budget.maxBytes());
    }

    /**
     * 校验内联定义（结构 + 场景规则）：返回阻断问题清单与不阻断保存的写入串行警告
     * <p>结构化返回，不再抛异常：前端按 nodeId/field 定位到具体节点与配置项。</p>
     *
     * @param dto 校验请求
     * @return 校验通过标记、问题清单与警告清单
     */
    @Mapping("/dataflow/validate")
    public Object validate(@NotNull(message = "请求参数不能为null") SysDataFlowValidateDTO dto) {
        var report = validator.validateReport(dto.getDefinition(), parseScene(dto.getScene()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", report.issues().isEmpty());
        result.put("warnings", report.warnings());
        result.put("issues", report.issues());
        return result;
    }

    /**
     * 试运行（内联定义，dry-run，不落运行实例）
     *
     * @param dto 试运行请求
     * @return 试运行结果
     */
    @Mapping("/dataflow/testRun")
    @Log(module = "数据处理流", businessType = BusinessType.OTHER)
    public Object testRun(@NotNull(message = "请求参数不能为null") SysDataFlowTestRunDTO dto) {
        return dataFlowRunService.testRun(dto);
    }

    /**
     * 请求取消运行（批次边界生效）
     *
     * @param runId 运行实例ID
     * @return 是否发出取消
     */
    @Mapping("/dataflow/cancel")
    @SuperAdmin
    @Log(module = "数据处理流", businessType = BusinessType.OTHER)
    public Object cancel(@NotNull(message = "运行实例ID不能为空") Long runId) {
        return dataFlowRunService.cancel(runId);
    }

    /**
     * 运行记录分页（按宿主过滤）
     *
     * @param query 查询条件
     * @return 分页结果
     */
    @Mapping("/dataflow/runList")
    @SuperAdmin
    public Object runList(SysDataFlowRunQuery query) {
        return dataFlowRunService.getPageList(query);
    }

    /**
     * 运行记录详情
     *
     * @param id 运行实例ID
     * @return 详情
     */
    @Mapping("/dataflow/runDetail")
    @SuperAdmin
    public Object runDetail(@NotNull(message = "运行实例ID不能为空") Long id) {
        return dataFlowRunService.getById(id);
    }

    /**
     * 运行实例的节点级记录
     *
     * @param runId 运行实例ID
     * @return 节点记录清单
     */
    @Mapping("/dataflow/runNodes")
    @SuperAdmin
    public Object runNodes(@NotNull(message = "运行实例ID不能为空") Long runId) {
        return dataFlowRunService.getNodes(runId);
    }

    /**
     * 运行日志（支持按日志ID游标增量拉取）
     *
     * @param runId   运行实例ID
     * @param afterId 日志ID游标（返回该ID之后的日志；为空返回全量上限内日志）
     * @return 日志清单
     */
    @Mapping("/dataflow/runLogs")
    @SuperAdmin
    public Object runLogs(@NotNull(message = "运行实例ID不能为空") Long runId, Long afterId) {
        return dataFlowRunService.getLogs(runId, afterId);
    }

    /**
     * 读取节点样例数据正文
     *
     * @param nodeRecordId 节点级记录ID
     * @return 样例 JSON 文本
     */
    @Mapping("/dataflow/readSample")
    @SuperAdmin
    public Object readSample(@NotNull(message = "节点运行记录ID不能为空") Long nodeRecordId) {
        return dataFlowRunService.readSample(nodeRecordId);
    }

    /**
     * 可选命名空间清单（选表控件第一级；目录 + 模式组合）
     *
     * @param dsName 数据源名称，可空（空=默认数据源）
     * @return 命名空间清单
     */
    @Mapping("/dataflow/meta/namespaces")
    @SuperAdmin
    public Object metaNamespaces(String dsName) {
        return DynamicTableFacade.metaNamespaces(dsName);
    }

    /**
     * 命名空间内的表/视图清单（选表控件第二级）
     *
     * @param dsName  数据源名称，可空（空=默认数据源）
     * @param catalog 目录名，可空
     * @param schema  模式名，可空
     * @param keyword 名称关键字，可空
     * @return 表/视图元数据清单
     */
    @Mapping("/dataflow/meta/tables")
    @SuperAdmin
    public Object metaTables(String dsName, String catalog, String schema, String keyword) {
        return DynamicTableFacade.metaTables(dsName, catalog, schema, keyword);
    }

    /**
     * 表的真实列清单（选表模式列勾选用）
     *
     * @param dsName  数据源名称，可空（空=默认数据源）
     * @param catalog 目录名，可空
     * @param schema  模式名，可空
     * @param table   表名
     * @return 列元数据清单（按列序）
     */
    @Mapping("/dataflow/meta/columns")
    @SuperAdmin
    public Object metaColumns(String dsName, String catalog, String schema, String table) {
        AssertUtils.notEmpty(table, "表名不能为空");
        return DynamicTableFacade.importColumns(dsName, catalog, schema, table);
    }

    /**
     * 更新目标表：按列定义建表（可选）或补列，只新增列、不修改/删除既有列
     *
     * @param dto 建表/补列请求
     * @return 新增列、已存在列与警告清单
     */
    @Mapping("/dataflow/meta/syncTableColumns")
    @SuperAdmin
    @Log(module = "数据处理流", businessType = BusinessType.UPDATE)
    public Object syncTableColumns(@NotNull(message = "请求参数不能为null") SysDataFlowSyncColumnsDTO dto) {
        String dsName = dto.getDsName() == null ? "" : dto.getDsName().trim();
        String dsRef = StringUtils.isEmpty(dsName) ? null : dsName;
        String table = dto.getTable().trim();
        AssertUtils.isTrue(TableRefs.validIdentifier(table), "表名不合法: " + table);
        DbWriteDdlHelper.assertNotPlatformBizWrite(table);
        AssertUtils.isTrue(StringUtils.isEmpty(dto.getCatalog()) && StringUtils.isEmpty(dto.getSchema()),
                "更新目标表暂仅支持连接默认模式，请将目录与模式留空");
        List<DynamicColumn> columns = new ArrayList<>();
        List<String> primaryKeyColumns = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (SysDataFlowSyncColumnsDTO.Column item : dto.getColumns()) {
            AssertUtils.notNull(item, "列定义不能为空");
            String name = item.getName() == null ? "" : item.getName().trim();
            AssertUtils.notEmpty(name, "列名不能为空");
            AssertUtils.isTrue(seen.add(name.toLowerCase(Locale.ROOT)), "列名重复: " + name);
            columns.add(DbWriteDdlHelper.column(name, item.getKind(), item.getNotNull(),
                    item.getLength(), item.getScale(), item.getComment()));
            if (Boolean.TRUE.equals(item.getPrimaryKey())) {
                primaryKeyColumns.add(name);
            }
        }
        DynamicDatabase dialect = dialectOf(dsRef);
        var db = DbUtils.getEasyEntityQuery(dsRef);
        List<Map<String, Object>> added = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (!DynamicTableFacade.exists(db, table)) {
            AssertUtils.isTrue(Boolean.TRUE.equals(dto.getCreateIfAbsent()),
                    "目标表[" + table + "]不存在");
            DynamicTableFacade.createTable(db, table, null, columns);
            if (!primaryKeyColumns.isEmpty()) {
                String pkSql = dialect.addPrimaryKeySql(table, primaryKeyColumns);
                if (pkSql == null) {
                    warnings.add("当前数据库不支持建表后补建主键，未创建主键：" + primaryKeyColumns);
                } else {
                    DynamicTableFacade.executeDdl(db, pkSql);
                }
            }
            for (DynamicColumn column : columns) {
                added.add(addedColumn(column, dialect));
            }
        } else {
            Map<String, PhysicalTableColumn> existing = new HashMap<>();
            for (PhysicalTableColumn item : DynamicTableFacade.importColumns(dsRef, null, null, table)) {
                existing.put(item.name().toLowerCase(Locale.ROOT), item);
            }
            List<DynamicColumn> missing = new ArrayList<>();
            for (DynamicColumn column : columns) {
                PhysicalTableColumn current = existing.get(column.getName().toLowerCase(Locale.ROOT));
                if (current == null) {
                    missing.add(column);
                    continue;
                }
                skipped.add(column.getName());
                if (!sameType(current.typeName(), dialect.columnType(column))) {
                    warnings.add("列[" + column.getName() + "]类型不一致（现有 " + current.typeName()
                            + "，期望 " + dialect.columnType(column) + "），未修改既有列");
                }
                if (column.isNotNull() && current.nullable()) {
                    warnings.add("列[" + column.getName() + "]当前可空，未修改既有列的非空约束");
                }
            }
            if (!missing.isEmpty()) {
                List<String> created = DynamicTableFacade.syncColumns(db, table, missing);
                for (DynamicColumn column : missing) {
                    if (created.stream().noneMatch(name -> name.equalsIgnoreCase(column.getName()))) {
                        continue;
                    }
                    added.add(addedColumn(column, dialect));
                    if (column.isNotNull()) {
                        warnings.add("列[" + column.getName() + "]补列时未创建非空约束（避免存量行校验失败）");
                    }
                }
            }
        }
        log.info("[dataflow][syncTableColumns] 表={} 数据源={} 新增={} 跳过={} 警告={}",
                table, dsRef, added, skipped, warnings);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("added", added);
        result.put("skipped", skipped);
        result.put("warnings", warnings);
        return result;
    }

    /**
     * 节点预览：按单节点当前配置取少量数据（限行/限时、只读、缺变量按 NULL 绑定并回告）
     *
     * @param dto 预览请求
     * @return 预览结果
     */
    @Mapping("/dataflow/preview")
    public Object preview(@NotNull(message = "请求参数不能为null") SysDataFlowPreviewDTO dto) {
        return dataFlowRunService.preview(dto);
    }

    /**
     * 解析数据源方言（空=默认数据源；数据源不存在或被禁用时报错）
     *
     * @param dsRef 数据源名，可空
     * @return 方言
     */
    private static DynamicDatabase dialectOf(String dsRef) {
        EasyQueryClient client = StringUtils.isEmpty(dsRef)
                ? DbUtils.getEasyQueryClientNotNull() : DbUtils.getEasyQueryClient(dsRef);
        AssertUtils.notNull(client, "数据源[" + dsRef + "]不存在或未启用");
        return DynamicDatabase.from(DbUtils.getDbType(client));
    }

    /**
     * 新增列结果项（列名与物理类型）
     *
     * @param column  列定义
     * @param dialect 方言
     * @return 结果项
     */
    private static Map<String, Object> addedColumn(DynamicColumn column, DynamicDatabase dialect) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("column", column.getName());
        item.put("type", dialect.columnType(column));
        return item;
    }

    /**
     * 类型名粗比对（忽略大小写与空白，仅用于提示既有列类型差异）
     *
     * @param existing 现有类型
     * @param expected 期望类型
     * @return 一致返回 true
     */
    private static boolean sameType(String existing, String expected) {
        return normalizeType(existing).equals(normalizeType(expected));
    }

    /**
     * 类型名归一（去空白 + 小写）
     *
     * @param type 类型名
     * @return 归一文本
     */
    private static String normalizeType(String type) {
        return type == null ? "" : type.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /**
     * 解析场景参数（空=API）
     *
     * @param scene 场景文本
     * @return 场景
     */
    private NodeScene parseScene(String scene) {
        if (StringUtils.isEmpty(scene)) {
            return NodeScene.API;
        }
        try {
            return NodeScene.valueOf(scene.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("不支持的数据处理流场景: " + scene);
        }
    }
}
