package com.openloom.core.service.impl.bizData;

import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.basic.api.flat.MapQueryable;
import com.easy.query.core.basic.jdbc.executor.internal.enumerable.JdbcStreamResult;
import com.easy.query.core.common.MapValue;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.*;
import com.openloom.common.utils.*;
import com.openloom.core.domain.bizData.*;
import com.openloom.core.domain.bizData.proxy.SysBizDataTemplateEntityProxy;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.flow.*;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.bizDesign.ContentSanitizer;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;
import tools.jackson.core.type.TypeReference;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.FIELD_KEY_PATTERN;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import static com.openloom.core.service.impl.schema.DynamicTableFacade.columnName;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import static com.openloom.core.service.impl.bizData.BizDataSchemaSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataFilterSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataRowSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataBillSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataTypes.*;

/**
 * {@code BizDataService} 拆分协作类：Structure 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizTableStructureService {

    @Inject
    private BizDataSchemaSupport schemaSupport;

    Class<?>[] syncTables() {

        return BizDataService.SYNC_TABLES;
    
    }

    ModelSyncResultDTO syncTable(Long modelId) {

        var model = schemaSupport.getModel(modelId);
        //外部只读模型不建表、不参与表结构同步：数据对象在外部库，平台只维护列映射
        if (BizDataSchemaSupport.isExternal(model)) {
            var result = new ModelSyncResultDTO();
            result.setTableName(model.getCode());
            result.getMessages().add("外部只读模型[" + model.getName() + "]不建表、不参与表结构同步，请在模型字段上维护外部列映射");
            return result;
        }
        //视图模型不进建表/补列路径：视图由视图定义生成/替换（BizDesignService.syncDbView），此处兜底防误用
        AssertUtils.isFalse(BizDataSchemaSupport.isDbView(model), "数据库视图模型[" + model.getName() + "]不支持表结构同步");
        var tableName = schemaSupport.getTableName(model);
        var columns = tableColumns(model);
        var indexes = tableIndexes(model, columns);
        var comment = StringUtils.isNotEmpty(model.getDescription()) ? model.getDescription() : model.getName();
        var result = new ModelSyncResultDTO();
        result.setTableName(tableName);
        if (DynamicTableFacade.exists(tableName)) {
            result.setAddedColumns(new ArrayList<>(DynamicTableFacade.syncColumns(tableName, columns)));
            DynamicTableFacade.syncTableComment(tableName, comment);
            //字符串列扩容（声明容量大于物理容量，可证明无损）直接执行；单列失败降级为待执行 SQL 并给出原因
            var expansion = DynamicTableFacade.expandColumns(tableName, columns);
            result.setExpandedColumns(new ArrayList<>(expansion.columns()));
            result.getMessages().addAll(expansion.messages());
            //必填列收紧 NOT NULL：存在空值的列跳过并提示，方言不支持/执行失败只降级该列
            var notNull = DynamicTableFacade.enforceNotNull(tableName, columns);
            result.setNotNullColumns(new ArrayList<>(notNull.columns()));
            result.getColumnMessages().addAll(notNull.messages());
            //其余列类型差异（缩减/类型变更）只比对不改型：改型可能锁表/丢数据，SQL 交管理员评估后手工执行
            var columnDiff = DynamicTableFacade.diffColumns(tableName, columns);
            result.setColumnSqls(new ArrayList<>(columnDiff.sqls()));
            result.getColumnMessages().addAll(columnDiff.messages());
            //索引同理只比对不变更
            var diff = DynamicTableFacade.diffIndexes(tableName, indexes);
            result.setIndexSqls(new ArrayList<>(diff.sqls()));
            result.setUnverifiedIndexSqls(new ArrayList<>(diff.unverifiedSqls()));
            result.getIndexMessages().addAll(diff.messages());
            if (!columnDiff.orphanColumns().isEmpty()) {
                result.getMessages().add("表[" + tableName + "]存在模型中已删除的列["
                        + String.join("、", columnDiff.orphanColumns()) + "]，本系统不自动删列，如需清理请人工评估处理");
            }
            if (result.getAddedColumns().isEmpty()) {
                if (columnDiff.orphanColumns().isEmpty() && result.getExpandedColumns().isEmpty()) {
                    result.getMessages().add("表[" + tableName + "]已存在，字段无变化");
                }
            } else {
                result.getMessages().add("表[" + tableName + "]已存在，本次新增字段列：" + String.join("、", result.getAddedColumns()));
            }
        } else {
            result.getMessages().addAll(DynamicTableFacade.createTable(tableName, comment, columns, indexes));
            result.setTableCreated(true);
        }
        return result;
    
    }

    List<ModelColumnDTO> getModelColumns(Long modelId) {

        var model = schemaSupport.getModel(modelId);
        var names = new HashMap<String, String>();
        schemaSupport.getModelFields(model.getId()).forEach(field -> names.put(field.getFieldKey(), field.getName()));
        //方言识别失败时为 null，IndexKeyRules 会回落引入方言能力前的通用规则，结论不会比原来更严或更松
        var dialect = DynamicTableFacade.currentDialectOrNull();
        var columns = new ArrayList<ModelColumnDTO>();
        for (var column : tableColumns(model)) {
            var dto = new ModelColumnDTO();
            dto.setColumn(column.getName());
            //内置列自带中文注释；模型字段的列注释建表时未设置，回落取字段名称展示
            dto.setLabel(StringUtils.isNotEmpty(column.getComment()) ? column.getComment()
                    : names.getOrDefault(column.getName(), column.getName()));
            var verdict = IndexKeyRules.ofColumn(dialect, column);
            dto.setIndexable(verdict.indexable());
            dto.setReason(verdict.reason());
            dto.setWarning(verdict.warning());
            //0 表示估不出（大对象列、dbType 写死物理类型、方言未识别），下发 null 让前端区分「不占字节」与「未知」
            dto.setIndexKeyBytes(verdict.keyBytes() > 0 ? verdict.keyBytes() : null);
            columns.add(dto);
        }
        return columns;
    
    }

    List<DynamicColumn> modelTableColumns(Long modelId) {

        return tableColumns(schemaSupport.getModel(modelId));
    
    }

    List<DynamicIndex> modelTableIndexes(Long modelId) {

        var model = schemaSupport.getModel(modelId);
        return tableIndexes(model, tableColumns(model));
    
    }

    /**
         * 模型索引定义 → 物理索引定义（列名按物理列清单校正大小写）
         * <p>与保存索引配置时的校验同源（{@code BizDesignService.normalizeIndexes}）：字段被删除/改名后再同步，
         * 这里会直接报错而不是生成一条执行必然失败的 DDL</p>
         *
         * @param model   数据模型
         * @param columns 物理列清单（索引列必须来自其中）
         * @return 物理索引定义全集，未配置索引时为空列表
         * @throws ArgumentException 索引未配置列、引用了不存在/不可索引的列或合计键长确信超限时抛出
         */
    List<DynamicIndex> tableIndexes(SysBizDataModelEntity model, List<DynamicColumn> columns) {

        var indexes = new ArrayList<DynamicIndex>();
        var names = new HashSet<String>();
        if (ListUtils.isNotEmpty(model.getIndexes())) {
            var dialect = DynamicTableFacade.currentDialectOrNull();
            for (var index : model.getIndexes()) {
                AssertUtils.isTrue(StringUtils.isNotEmpty(index.getName()), "存在未填写索引名的索引配置");
                AssertUtils.isTrue(ListUtils.isNotEmpty(index.getColumns()), "索引[" + index.getName() + "]未配置索引列");
                var indexColumns = new ArrayList<String>();
                var indexColumnDefs = new ArrayList<DynamicColumn>();
                for (var configured : index.getColumns()) {
                    var column = columns.stream().filter(c -> c.getName().equalsIgnoreCase(configured)).findFirst().orElse(null);
                    AssertUtils.notNull(column, "索引[" + index.getName() + "]引用了不存在的列[" + configured + "]");
                    var verdict = IndexKeyRules.ofColumn(dialect, column);
                    AssertUtils.isTrue(verdict.indexable(),
                            "索引[" + index.getName() + "]的列[" + column.getName() + "]不支持建索引：" + verdict.reason());
                    indexColumns.add(column.getName());
                    indexColumnDefs.add(column);
                }
                var total = IndexKeyRules.ofIndex(dialect, indexColumnDefs);
                AssertUtils.isTrue(total.indexable(), "索引[" + index.getName() + "]不支持建索引：" + total.reason());
                AssertUtils.isTrue(names.add(index.getName().toLowerCase()), "索引名[" + index.getName() + "]重复");
                indexes.add(DynamicIndex.of(index.getName(), Boolean.TRUE.equals(index.getUnique()), indexColumns,
                        index.getDescription()));
            }
        }
        appendScopeIndex(indexes, names, columns);
        return indexes;
    
    }

    /**
     * 系统默认租户范围索引：模型未显式配置 comp_id 前缀索引时补 (comp_id[, deleted], id)。
     * <p>业务列表/详情的查询恒定带「租户 + 未删除」过滤并按 id 排序，缺该索引时新建表只能全表扫描；
     * 已有同名索引（含用户自定义的同前缀名）时不重复追加。</p>
     *
     * @param indexes 已收集的索引（原地追加）
     * @param names   已占用的索引名（小写）
     * @param columns 物理列清单
     */
    private void appendScopeIndex(List<DynamicIndex> indexes, Set<String> names, List<DynamicColumn> columns) {
        var columnNames = columns.stream().map(DynamicColumn::getName).toList();
        if (!columnNames.contains("comp_id")) {
            return;
        }
        var covered = indexes.stream().anyMatch(index -> !index.getColumns().isEmpty()
                && "comp_id".equalsIgnoreCase(index.getColumns().getFirst()));
        if (covered) {
            return;
        }
        var scopeColumns = new ArrayList<String>();
        scopeColumns.add("comp_id");
        if (columnNames.contains(Entity.Fields.deleted)) {
            scopeColumns.add(Entity.Fields.deleted);
        }
        scopeColumns.add(Entity.Fields.id);
        var name = "idx_biz_scope";
        for (int i = 2; names.contains(name); i++) {
            name = "idx_biz_scope_" + i;
        }
        indexes.add(DynamicIndex.of(name, false, scopeColumns, "系统默认：租户+删除标记+主键的列表查询索引"));
    }

    boolean physicalTableExists(String tableName) {

        return DynamicTableFacade.exists(tableName);
    
    }

    boolean isModelTableOutdated(Long modelId) {

        var model = schemaSupport.getModel(modelId);
        //外部只读模型不参与表结构同步，恒视为已同步（不触发「同步到数据库」入口）
        if (BizDataSchemaSupport.isExternal(model)) {
            return false;
        }
        if (BizDataSchemaSupport.isDbView(model)) {
            return isDbViewOutdated(model);
        }
        var tableName = schemaSupport.getTableName(model);
        //列结构检查与「结构差异」展示同源：outdated() 即表未建/缺列/可改型差异/孤儿列，只读检查不执行DDL
        return DynamicTableFacade.inspectColumns(tableName, tableColumns(model)).outdated();
    
    }

    /**
         * 数据库视图模型的同步状态判定（只读检查，不执行任何 DDL）：
         * ① 权威 SELECT 与上次同步生效文本不一致（改了映射/条件但列集合没变的隐形漂移也能发现）；
         * ② 视图不存在；③ 视图列与字段行集合不一致
         *
         * @param model 数据库视图模型
         * @return true=需要重新执行「生成/更新视图」
         */
    boolean isDbViewOutdated(SysBizDataModelEntity model) {

        //与「结构差异」展示同源：视图漂移项均标 affectsNeedSync=true
        return viewDriftIssues(model).stream().anyMatch(StructureDiffItemDTO::isAffectsNeedSync);
    
    }

    ModelStructureDiffDTO structureDiff(Long modelId) {

        var model = schemaSupport.getModel(modelId);
        var dto = new ModelStructureDiffDTO();
        dto.setModelId(model.getId());
        dto.setModelName(model.getName());
        dto.setTableName(model.getCode());
        dto.setSourceType(model.getSourceType());
        dto.setReadonlyModel(Boolean.TRUE.equals(model.getSysTable()));
        dto.setItems(new ArrayList<>());
        dto.setMessages(new ArrayList<>());
        if (BizDataSchemaSupport.isExternal(model)) {
            dto.setApplicable(false);
            dto.setInapplicableReason("外部只读模型的数据来自外部数据源，不建表、不参与表结构同步");
            dto.setActionHint("外部列映射请在字段定义中维护");
            return dto;
        }
        dto.setApplicable(true);
        if (BizDataSchemaSupport.isDbView(model)) {
            var issues = viewDriftIssues(model);
            dto.setTableExists(DynamicTableFacade.viewExists(model.getCode()));
            dto.getItems().addAll(issues);
            dto.setNeedSync(issues.stream().anyMatch(StructureDiffItemDTO::isAffectsNeedSync));
            dto.setActionHint(dto.isNeedSync()
                    ? "视图差异通过「生成/更新视图」修复：按当前定义重建视图，字段行按实际视图列对账"
                    : "视图定义与数据库当前视图一致");
            return dto;
        }
        var columns = tableColumns(model);
        //表名走与红点判定同一个入口（含合法性断言），避免非法表名下两处检查的不是同一个对象
        var tableName = schemaSupport.getTableName(model);
        var inspection = DynamicTableFacade.inspectColumns(tableName, columns);
        dto.setTableExists(inspection.tableExists());
        dto.setNeedSync(inspection.outdated());
        dto.getMessages().addAll(inspection.notices());
        if (!inspection.tableExists()) {
            dto.getItems().add(BizTableStructureService.tableMissingItem(tableName));
        } else {
            inspection.issues().forEach(issue -> dto.getItems().add(BizTableStructureService.columnItem(issue)));
            dto.getItems().addAll(indexItems(model, columns));
        }
        dto.setActionHint(BizTableStructureService.actionHint(dto));
        return dto;
    
    }

    /**
         * 结构差异的修复指引
         *
         * @param dto 结构差异结果（列/索引分支）
         * @return 指引文本
         */
    static String actionHint(ModelStructureDiffDTO dto) {

        if (!dto.isTableExists()) {
            return "点击「同步到数据库」创建物理表（索引随建表创建）";
        }
        if (dto.isReadonlyModel()) {
            return "系统平台表只读：请使用「从表结构刷新」按数据库结构对齐字段配置";
        }
        if (!dto.isNeedSync()) {
            return "模型定义与数据库表结构一致";
        }
        return "缺列与字符串扩容可由「同步到数据库」自动修复；列改型与索引差异需按待执行 SQL 人工评估执行";
    
    }

    /**
         * 物理表不存在的差异项
         *
         * @param tableName 物理表名
         * @return 差异项
         */
    static StructureDiffItemDTO tableMissingItem(String tableName) {

        var item = new StructureDiffItemDTO();
        item.setKind(ModelDiffKind.TABLE_MISSING);
        item.setCategory(ModelDiffKind.TABLE_MISSING.category());
        item.setObjectName(tableName);
        item.setMessages(List.of("物理表[" + tableName + "]在数据库中不存在"));
        item.setSqls(List.of());
        item.setUnverifiedSqls(List.of());
        item.setAffectsNeedSync(true);
        item.setHint("点击「同步到数据库」创建物理表");
        return item;
    
    }

    /**
         * 列结构差异项转换
         *
         * @param issue 列结构检查结果
         * @return 差异项
         */
    static StructureDiffItemDTO columnItem(DynamicTableFacade.ColumnIssue issue) {

        var kind = switch (issue.kind()) {
            case MISSING -> ModelDiffKind.MISSING_COLUMN;
            case ORPHAN -> ModelDiffKind.ORPHAN_COLUMN;
            case TYPE_MISMATCH -> ModelDiffKind.COLUMN_TYPE_MISMATCH;
            case NULLABLE_MISMATCH -> ModelDiffKind.COLUMN_NULLABLE_MISMATCH;
            case UNVERIFIABLE -> ModelDiffKind.COLUMN_UNVERIFIABLE;
        };
        var item = new StructureDiffItemDTO();
        item.setKind(kind);
        item.setCategory(kind.category());
        item.setObjectName(issue.columnName());
        item.setDeclared(issue.declared());
        item.setActual(issue.actual());
        item.setMessages(issue.messages());
        item.setSqls(issue.sql() == null ? List.of() : List.of(issue.sql()));
        item.setUnverifiedSqls(List.of());
        item.setAffectsNeedSync(issue.affectsNeedSync());
        item.setHint(switch (issue.kind()) {
            case MISSING -> "「同步到数据库」会自动补齐该列";
            case ORPHAN -> "平台不自动删列，如需清理请评估数据后手工执行";
            case TYPE_MISMATCH -> issue.sql() == null
                    ? "方言不支持在线改型，请人工迁移（重建表搬数据）"
                    : "改型可能锁表或丢数据，请评估后手工执行待执行 SQL";
            case NULLABLE_MISMATCH -> issue.sql() == null
                    ? "方言不支持在线收紧 NOT NULL，请人工迁移"
                    : "「同步到数据库」会自动收紧为 NOT NULL；存在空值时会跳过并提示补齐数据";
            case UNVERIFIABLE -> "类型无法自动比对，请人工确认数据库实际类型是否符合预期";
        });
        return item;
    
    }

    /**
         * 索引结构差异项（仅在模型配置了索引时比对，避免未配置索引的模型报出一堆配置外索引噪音）
         *
         * @param model   数据模型
         * @param columns 物理列定义全集
         * @return 索引差异项
         */
    List<StructureDiffItemDTO> indexItems(SysBizDataModelEntity model, List<DynamicColumn> columns) {

        var items = new ArrayList<StructureDiffItemDTO>();
        if (ListUtils.isEmpty(model.getIndexes())) {
            return items;
        }
        List<DynamicIndex> indexes;
        try {
            indexes = tableIndexes(model, columns);
        } catch (ArgumentException e) {
            var item = new StructureDiffItemDTO();
            item.setKind(ModelDiffKind.INDEX_CONFIG_INVALID);
            item.setCategory(ModelDiffKind.INDEX_CONFIG_INVALID.category());
            item.setObjectName(model.getCode());
            item.setMessages(List.of(StringUtils.isNotEmpty(e.getMessage()) ? e.getMessage() : "索引配置不合法"));
            item.setSqls(List.of());
            item.setUnverifiedSqls(List.of());
            item.setAffectsNeedSync(false);
            item.setHint("请先在「索引配置」中修正索引定义");
            items.add(item);
            return items;
        }
        var inspection = DynamicTableFacade.inspectIndexes(model.getCode(), indexes);
        if (!inspection.tableExists()) {
            return items;
        }
        for (var issue : inspection.issues()) {
            var kind = switch (issue.kind()) {
                case MISSING -> ModelDiffKind.INDEX_MISSING;
                case MISMATCH -> ModelDiffKind.INDEX_MISMATCH;
                case EXTRA -> ModelDiffKind.INDEX_EXTRA;
                case UNVERIFIED -> ModelDiffKind.INDEX_UNVERIFIED;
            };
            var item = new StructureDiffItemDTO();
            item.setKind(kind);
            item.setCategory(kind.category());
            item.setObjectName(issue.indexName());
            item.setDeclared(issue.declared());
            item.setActual(issue.actual());
            item.setMessages(issue.messages());
            item.setSqls(issue.sqls());
            item.setUnverifiedSqls(issue.unverifiedSqls());
            item.setSuggestedSql(issue.suggestedSql());
            item.setAffectsNeedSync(false);
            item.setHint("索引差异不影响红点；同步不会自动变更索引，请按待执行 SQL 人工处理");
            items.add(item);
        }
        return items;
    
    }

    /**
         * 数据库视图模型的漂移差异项（只读；红点判定与结构差异展示共用的唯一来源）
         *
         * @param model 数据库视图模型
         * @return 视图差异项；视图不存在时不再列字段行差异
         */
    List<StructureDiffItemDTO> viewDriftIssues(SysBizDataModelEntity model) {

        var issues = new ArrayList<StructureDiffItemDTO>();
        var viewName = model.getCode();
        if (!Objects.equals(model.getViewSql(), model.getViewSyncedSql())) {
            var item = new StructureDiffItemDTO();
            item.setKind(ModelDiffKind.VIEW_DEFINITION_DRIFT);
            item.setCategory(ModelDiffKind.VIEW_DEFINITION_DRIFT.category());
            item.setObjectName(viewName);
            item.setDeclared(model.getViewSql());
            item.setActual(StringUtils.isEmpty(model.getViewSyncedSql()) ? "（从未同步）" : model.getViewSyncedSql());
            item.setMessages(List.of("视图定义与数据库当前生效的定义不一致（修改后尚未生成，或为首次生成）"));
            item.setSqls(BizTableStructureService.viewDdl(viewName, model.getViewSql()));
            item.setUnverifiedSqls(List.of());
            item.setAffectsNeedSync(true);
            item.setHint("点击「生成/更新视图」按当前定义重建视图");
            issues.add(item);
        }
        if (!DynamicTableFacade.viewExists(viewName)) {
            var item = new StructureDiffItemDTO();
            item.setKind(ModelDiffKind.VIEW_MISSING);
            item.setCategory(ModelDiffKind.VIEW_MISSING.category());
            item.setObjectName(viewName);
            item.setDeclared(model.getViewSql());
            item.setMessages(List.of("数据库视图[" + viewName + "]不存在"));
            item.setSqls(BizTableStructureService.viewDdl(viewName, model.getViewSql()));
            item.setUnverifiedSqls(List.of());
            item.setAffectsNeedSync(true);
            item.setHint("点击「生成/更新视图」创建视图");
            issues.add(item);
            return issues;
        }
        var columnNames = new LinkedHashSet<String>();
        try {
            DynamicTableFacade.importColumns(viewName).forEach(c -> columnNames.add(c.name().toLowerCase()));
        } catch (RuntimeException e) {
            var item = new StructureDiffItemDTO();
            item.setKind(ModelDiffKind.METADATA_UNREADABLE);
            item.setCategory(ModelDiffKind.METADATA_UNREADABLE.category());
            item.setObjectName(viewName);
            item.setMessages(List.of("视图[" + viewName + "]列元数据读取失败：" + e.getMessage()));
            item.setSqls(List.of());
            item.setUnverifiedSqls(List.of());
            item.setAffectsNeedSync(false);
            item.setHint("字段行与视图列的比对已跳过，请人工核对");
            issues.add(item);
            return issues;
        }
        var fieldKeys = new LinkedHashSet<String>();
        schemaSupport.getModelFields(model.getId()).forEach(f -> fieldKeys.add(f.getFieldKey().toLowerCase()));
        //字段行与视图列双向比对：视图列缺字段行、字段行缺视图列都算漂移
        for (var key : fieldKeys) {
            if (!columnNames.contains(key)) {
                var item = new StructureDiffItemDTO();
                item.setKind(ModelDiffKind.VIEW_FIELD_MISSING);
                item.setCategory(ModelDiffKind.VIEW_FIELD_MISSING.category());
                item.setObjectName(key);
                item.setDeclared("字段行存在");
                item.setActual("视图中无此列");
                item.setMessages(List.of("字段行[" + key + "]在视图中不存在，生成/更新视图时会删除该字段行"));
                item.setSqls(List.of());
                item.setUnverifiedSqls(List.of());
                item.setAffectsNeedSync(true);
                item.setHint("确认该字段是否应保留；若不需要可直接生成/更新视图完成对账");
                issues.add(item);
            }
        }
        for (var column : columnNames) {
            if (!fieldKeys.contains(column)) {
                var item = new StructureDiffItemDTO();
                item.setKind(ModelDiffKind.VIEW_COLUMN_MISSING);
                item.setCategory(ModelDiffKind.VIEW_COLUMN_MISSING.category());
                item.setObjectName(column);
                item.setDeclared("（无字段行）");
                item.setActual(column);
                item.setMessages(List.of("视图列[" + column + "]没有对应的字段行，生成/更新视图时会补齐"));
                item.setSqls(List.of());
                item.setUnverifiedSqls(List.of());
                item.setAffectsNeedSync(true);
                item.setHint("生成/更新视图时会按实际视图列补齐字段行");
                issues.add(item);
            }
        }
        return issues;
    
    }

    /**
         * 视图待执行 DDL（createOrReplaceView 实为先删后建，故给出 drop+create）
         *
         * @param viewName 视图名
         * @param viewSql  视图 SELECT，为空时不给 SQL
         * @return DDL 清单；方言不支持视图或无法生成时为空列表
         */
    static List<String> viewDdl(String viewName, @Nullable String viewSql) {

        if (StringUtils.isEmpty(viewSql)) {
            return List.of();
        }
        try {
            var dialect = DynamicTableFacade.currentDialect();
            var ddl = new ArrayList<String>();
            ddl.add(dialect.dropViewSql(viewName));
            ddl.addAll(dialect.createViewSql(viewName, viewSql));
            return ddl;
        } catch (RuntimeException e) {
            log.warn("[structureDiff]视图[{}]无法生成 DDL：{}", viewName, e.getMessage());
            return List.of();
        }
    
    }

    /**
         * 建表列清单：内置列（id/审计/逻辑删除）+ 模型业务字段（与实体自带列同名的跳过）
         *
         * @param model 数据模型
         * @return 建表/补列用的列定义全集
         */
    List<DynamicColumn> tableColumns(SysBizDataModelEntity model) {

        var modelType = model.getModelType();
        var fields = schemaSupport.getModelFields(model.getId());
        var builtins = BizDataSchemaSupport.builtinColumnsOf(modelType, fields);
        var dedicated = BizDataSchemaSupport.dedicatedBuiltinColumns(modelType);
        var columns = new ArrayList<DynamicColumn>();
        columns.add(DynamicColumn.of(Entity.Fields.id, DynamicColumnKind.ID).notNull().primaryKey().comment("主键"));
        //内置列跟随字段行建列（字段行=内置列存在性的单一事实来源，与运行时读过滤/写入共用 builtinColumnsOf 集合）；id 为主键恒建
        //可空性同样跟随字段行：自建模型播种 required 与历史建列口径一致（兜底值），导入模型刷新后 required 取物理可空性，结构差异不误报
        if (builtins.contains(columnName(Entity.Fields.createTime))) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(columnName(Entity.Fields.createTime), DynamicColumnKind.DATETIME)
                    .comment("创建时间"), fields, columnName(Entity.Fields.createTime), true));
        }
        if (builtins.contains(columnName(Entity.Fields.createBy))) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(columnName(Entity.Fields.createBy), DynamicColumnKind.ID)
                    .comment("创建人"), fields, columnName(Entity.Fields.createBy), false));
        }
        //内置列长度行驱动：以字段行 length 为准（页面字段定义与实际表同源一致），字段行缺失时兜底原值
        if (builtins.contains(columnName(Entity.Fields.createIp))) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(columnName(Entity.Fields.createIp), DynamicColumnKind.STRING)
                    .length(BizDataSchemaSupport.builtinLength(fields, "create_ip", 30)).comment("创建人IP"), fields, columnName(Entity.Fields.createIp), false));
        }
        if (builtins.contains(columnName(Entity.Fields.updateTime))) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(columnName(Entity.Fields.updateTime), DynamicColumnKind.DATETIME)
                    .comment("更新时间"), fields, columnName(Entity.Fields.updateTime), false));
        }
        if (builtins.contains(columnName(Entity.Fields.updateBy))) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(columnName(Entity.Fields.updateBy), DynamicColumnKind.ID)
                    .comment("更新人"), fields, columnName(Entity.Fields.updateBy), false));
        }
        if (builtins.contains(columnName(Entity.Fields.updateIp))) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(columnName(Entity.Fields.updateIp), DynamicColumnKind.STRING)
                    .length(BizDataSchemaSupport.builtinLength(fields, "update_ip", 30)).comment("更新人IP"), fields, columnName(Entity.Fields.updateIp), false));
        }
        if (builtins.contains(Entity.Fields.deleted)) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(Entity.Fields.deleted, DynamicColumnKind.BOOLEAN)
                    .comment("是否已删除"), fields, Entity.Fields.deleted, true));
        }
        //版本号借用 ID（bigint）语义：DynamicColumnKind 无独立 LONG，INT 容量与类型都和 Long 基线不匹配。
        //乐观锁列跟随 version 字段行存在与否建列（字段行由「版本」表类型勾选播种，主子表同口径），字段定义与实际表保持一致；
        //version 字段行存在则建列并启用工作流办理的乐观锁 CAS 与不相交合并，缺省则办理按 id 直写；
        //子表明细顺序列按字段行建列：行级写入顺序只能靠这一列表达（见 SUB_SORT_COLUMN 说明），仅子表存在
        if (BizDesignFieldConstants.MODEL_TYPE_SUB.equals(modelType) && builtins.contains(SUB_SORT_COLUMN)) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(SUB_SORT_COLUMN, DynamicColumnKind.INT).defaultValue("0")
                    .comment("明细行显示顺序"), fields, SUB_SORT_COLUMN, true));
        }
        if (builtins.contains(IBizDataService.VERSION_COLUMN)) {
            columns.add(BizDataSchemaSupport.requiredIf(DynamicColumn.of(IBizDataService.VERSION_COLUMN, DynamicColumnKind.ID).defaultValue("0")
                    .comment("乐观锁版本号"), fields, IBizDataService.VERSION_COLUMN, true));
        }
        for (var field : fields) {
            var fieldKey = field.getFieldKey();
            //专属内置列已在上方按统一口径建列；其余字段（含 comp_id/master_id 等无专属定义的平台列）按字段行转换
            if (dedicated.contains(fieldKey)) {
                continue;
            }
            //读时计算字段（C3）只有展示值：默认不建物理列，避免把展示值误当可查询列
            if (BizDataSchemaSupport.isReadTimeCalcField(field)) {
                continue;
            }
            AssertUtils.isTrue(FIELD_KEY_PATTERN.matcher(fieldKey).matches(), "模型字段名[" + fieldKey + "]不合法");
            columns.add(schemaSupport.toColumn(field));
        }
        return columns;
    
    }
}
