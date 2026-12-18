package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.service.impl.PlatformEncryptedColumnRegistry;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.kernel.dynamicTable.IndexKeyRules;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.domain.bizDesign.DynamicViewSqlBuilder;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.service.impl.bizData.FieldEncryptor;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.*;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignSupport.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignTypes.*;

/**
 * {@code BizDesignService} 拆分协作类：DbView 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignDbViewModelService extends BaseService<SysBizDataModelEntity, SysBizDataModelEntityProxy> {

    @Inject
    private BizDesignModelService modelService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private PlatformEncryptedColumnRegistry platformEncryptedColumnRegistry;

    /**
         * 解析视图模型的权威 SELECT 定义并写入请求 DTO（配置态与手写态互斥，非空者生效）：
         * 配置态经生成器校验并生成 SELECT 写入 viewSql，配置与 SQL 同一次保存落库永不脱节；
         * 手写态只做轻量文本校验并清空 viewConfig（配置态作废，不可回填，界面切换前已提示）；
         * viewSyncedSql 一律由后端维护，不采信请求值
         *
         * @param dto 模型编辑请求（code=视图名）
         * @throws ArgumentException 配置与 SELECT 皆空、配置不合法、手写 SQL 不合规或方言不支持视图时抛出
         */
    void applyViewDefinition(SysBizDataModelDTO dto) {

        if (dto.getViewConfig() != null) {
            dto.setViewSql(generateViewSql(dto.getCode(), dto.getViewConfig()));
        } else if (StringUtils.isNotEmpty(dto.getViewSql())) {
            BizDesignSupport.assertHandwrittenSelectSql(dto.getViewSql());
            dto.setViewConfig(null);
        } else {
            throw new ArgumentException("视图模型[" + dto.getName() + "]必须有配置定义或手写 SELECT");
        }
        dto.setViewSyncedSql(null);
    
    }

    String previewViewSql(String viewName, ViewConfig viewConfig) {

        return generateViewSql(viewName, viewConfig);
    
    }

    /**
         * 校验视图配置并生成权威 SELECT（保存配置态与无状态预览共用同一入口，保证所见即所得）
         *
         * @param viewName   视图名（错误提示用）
         * @param viewConfig 视图配置
         * @return 生成的 SELECT 语句
         * @throws ArgumentException 配置不合法、源表不存在/不可读或方言不支持视图时抛出
         */
    String generateViewSql(String viewName, ViewConfig viewConfig) {

        var dialect = DynamicTableFacade.currentDialect();
        var sourceColumns = new LinkedHashMap<String, List<PhysicalTableColumn>>();
        var tables = new LinkedHashSet<String>();
        for (var branch : viewConfig.getBranches()) {
            if (branch != null && StringUtils.isNotEmpty(branch.getTable())) {
                tables.add(branch.getTable());
            }
        }
        for (var table : tables) {
            var columns = DynamicTableFacade.importColumns(table);
            AssertUtils.isTrue(!columns.isEmpty(), "视图[" + viewName + "]的源表[" + table + "]不存在或没有可读的列");
            sourceColumns.put(table, columns);
        }
        var selectSql = DynamicViewSqlBuilder.buildSelect(dialect, viewConfig, sourceColumns);
        //顺手过一遍方言视图支持性（TDengine 等在保存/预览期即报错，不必等到同步）
        dialect.createViewSql(viewName, selectSql);
        return selectSql;
    
    }

    /**
         * 同步数据库视图模型：按权威 viewSql 建/替换视图，字段行按实际视图列对账（物理结构是唯一事实来源，
         * 配置态与手写态共用一条对账路径）。实际列缺 id 或类型不可映射时删除刚建的视图并报错，不留半成品；
         * 成功后记录 viewSyncedSql（与权威 SELECT 纯文本比对即可发现漂移，不读数据库目录）
         *
         * @param model 数据库视图模型
         * @return 同步结果
         * @throws ArgumentException 缺少视图定义或实际视图列不满足平台要求（子表视图还要求 master_id 列）时抛出
         */
    ModelSyncResultDTO syncDbView(SysBizDataModelEntity model) {

        var result = new ModelSyncResultDTO();
        result.setTableName(model.getCode());
        var viewSql = model.getViewSql();
        AssertUtils.isTrue(StringUtils.isNotEmpty(viewSql),
                "视图模型[" + model.getName() + "]缺少视图定义，请先在模型配置中完善");
        var viewExisted = DynamicTableFacade.viewExists(model.getCode());
        DynamicTableFacade.createOrReplaceView(model.getCode(),
                DynamicTableFacade.currentDialect().createViewSql(model.getCode(), viewSql));
        try {
            var columns = DynamicTableFacade.importColumns(model.getCode());
            AssertUtils.isTrue(columns.stream().anyMatch(c -> "id".equalsIgnoreCase(c.name())),
                    "视图[" + model.getCode() + "]缺少必需输出列[id]（列表分页与 OBJECT 引用解析依赖该列）");
            if (MODEL_TYPE_SUB.equals(model.getModelType())) {
                //对齐物理子表导入校验：子表与主表关联依赖 master_id 列
                AssertUtils.isTrue(columns.stream().anyMatch(c -> "master_id".equalsIgnoreCase(c.name())),
                        "视图[" + model.getCode() + "]缺少必需输出列[master_id]（子表与主表关联依赖该列）");
            }
            var viewEncrypted = viewPlatformEncryptedColumns(model);
            var specs = modelService.collectImportFieldSpecs(model.getCode(), columns, DynamicTableFacade.currentDialect(),
                    model.getModelType(), resolveViewMainModelName(model),
                    columnName -> viewEncrypted.get(columnName.toLowerCase()));
            reconcileViewFields(model, specs);
        } catch (RuntimeException e) {
            //建视图成功但列校验/对账失败：删除刚建的视图，不留无字段行对应的半成品
            DynamicTableFacade.dropViewIfExists(model.getCode());
            throw e;
        }
        model.setViewSyncedSql(viewSql);
        if (db.updatable(model).executeRows() == 0) {
            throw new UpdateException();
        }
        result.setTableCreated(!viewExisted);
        result.getMessages().add("视图[" + model.getCode() + "]" + (viewExisted ? "已更新" : "已创建") + "，字段行已按实际视图列对账");
        return result;
    
    }

    /**
         * 解析视图模型 master_id 字段行的显示名：子表取其挂接主表的模型名，其余（主表/历史无挂接）回落「主表」。
         * 仅影响对账新增行的名称，已存在字段行的人工配置不动
         *
         * @param model 视图模型
         * @return master_id 字段行显示名
         */
    String resolveViewMainModelName(SysBizDataModelEntity model) {

        if (MODEL_TYPE_SUB.equals(model.getModelType()) && model.getMainModelId() != null) {
            var main = queryById(model.getMainModelId());
            if (main != null) {
                return main.getName();
            }
        }
        return "主表";
    
    }

    /**
         * 视图模型字段行按实际视图列对账：新增列补字段行、消失列删字段行、已存在行原样保留
         * （name/description/hidden/required 等人工配置不动）；平台加密列的直通输出列额外收敛：
         * 加密方式从未配置（空）时收敛为平台口径（含明文长折算后的结构属性），显式配置过（含 NONE）人工优先。
         * 新增行的名称与描述：配置态优先取视图配置的列显示名与描述，否则回落列名与视图列注释（与表导入同口径）
         *
         * @param model 视图模型
         * @param specs 实际视图列转换出的字段行规格（{@link BizDesignModelService#collectImportFieldSpecs} 产物）
         */
    void reconcileViewFields(SysBizDataModelEntity model, List<ImportFieldSpec> specs) {

        var existing = db.queryable(SysBizDataModelFieldEntity.class)
                .where(field -> field.modelId().eq(model.getId())).toList();
        var existingByKey = new HashMap<String, SysBizDataModelFieldEntity>();
        existing.forEach(field -> existingByKey.put(field.getFieldKey().toLowerCase(), field));
        var specKeys = new HashSet<String>();
        specs.forEach(spec -> specKeys.add(spec.fieldKey()));
        //消失列删字段行：视图定义已不再输出该列
        var removedKeys = existing.stream().map(SysBizDataModelFieldEntity::getFieldKey)
                .filter(fieldKey -> !specKeys.contains(fieldKey.toLowerCase())).toList();
        if (!removedKeys.isEmpty()) {
            db.deletable(SysBizDataModelFieldEntity.class).where(field -> {
                field.modelId().eq(model.getId());
                field.fieldKey().in(removedKeys);
            }).executeRows();
        }
        //新增列补字段行（已存在行跳过，保留人工配置；平台加密列先做收敛）
        var configColumns = BizDesignSupport.viewConfigColumns(model);
        var newSpecs = new ArrayList<ImportFieldSpec>();
        for (var spec : specs) {
            var row = existingByKey.get(spec.fieldKey());
            if (row != null) {
                if (spec.encryptType() != null) {
                    var changed = false;
                    if (StringUtils.isEmpty(row.getEncryptType())) {
                        row.setEncryptType(spec.encryptType());
                        changed = true;
                    } else if (!spec.encryptType().equalsIgnoreCase(row.getEncryptType())) {
                        //显式配置过（含人为选 NONE）：人工优先，跳过不重置
                        continue;
                    }
                    if (!Objects.equals(row.getType(), spec.type()) || !Objects.equals(row.getLength(), spec.length())
                            || !Objects.equals(row.getScale(), spec.scale())) {
                        row.setType(spec.type());
                        row.setLength(spec.length());
                        row.setScale(spec.scale());
                        changed = true;
                    }
                    if (changed && db.updatable(row).executeRows() == 0) {
                        throw new UpdateException();
                    }
                }
                continue;
            }
            var configColumn = configColumns.get(spec.fieldKey());
            if (configColumn == null) {
                newSpecs.add(spec);
                continue;
            }
            var name = StringUtils.isNotEmpty(configColumn.getLabel()) ? configColumn.getLabel() : spec.name();
            var description = StringUtils.isNotEmpty(configColumn.getDescription())
                    ? configColumn.getDescription() : spec.description();
            newSpecs.add(new ImportFieldSpec(name, spec.fieldKey(), spec.type(), spec.length(), spec.scale(),
                    spec.required(), description, spec.sort(), spec.builtIn(), spec.encryptType()));
        }
        modelService.insertImportFields(model.getId(), newSpecs);
    
    }

    /**
         * 解析字段行对应的平台加密列白名单条目（含实体/来源列声明的明文长）：物理表模型按实体白名单
         * （表名+列名）查、视图模型按配置态直通映射查；非平台加密列返回 null（普通业务表自然不命中白名单）
         *
         * @param model    数据模型
         * @param fieldKey 字段行数据库列名
         * @return 平台加密列条目（加密方式+声明明文长）；非平台加密列返回 null
         */
    DynamicTableFacade.PlatformEncryptedColumn platformEncryptedColumnOf(SysBizDataModelEntity model, String fieldKey) {

        if (BizDesignSupport.isDbView(model)) {
            return viewPlatformEncryptedColumns(model).get(fieldKey.toLowerCase());
        }
        return platformEncryptedColumnRegistry.platformEncryptedColumn(model.getCode(), fieldKey);
    
    }

    /**
         * 平台加密列保存时的长度归一：字段行 length 语义为明文口径。实体/来源列声明了明文长时
         * 直接归一为声明值（与导入/刷新/同步比对同源，用户改动一律收敛回声明口径）；
         * 未声明长度时才读物理列实际长反推明文长写回（反推失败保留原值不阻断保存）
         *
         * @param model          数据模型（物理表或视图，均按实际列元数据读取）
         * @param dto            前端提交的字段属性（length 原地归一）
         * @param platformColumn 平台加密列白名单条目（含声明明文长；调用方已校验加密方式同源且条目非空）
         */
    void alignEncryptLength(SysBizDataModelEntity model, SysBizDataModelFieldDTO dto,
                                    DynamicTableFacade.PlatformEncryptedColumn platformColumn) {

        var declared = platformColumn.plainLength();
        if (declared != null && declared > 0) {
            dto.setLength(declared);
            return;
        }
        if (dto.getLength() == null) {
            return;
        }
        try {
            var physical = DynamicTableFacade.importColumns(model.getCode()).stream()
                    .filter(column -> column.name().equalsIgnoreCase(dto.getFieldKey())).findFirst().orElse(null);
            if (physical == null || physical.size() == null) {
                return;
            }
            var plain = FieldEncryptor.plainColumnLength(physical.size(), platformColumn.encryptType());
            if (plain > 0) {
                dto.setLength(plain);
            }
        } catch (RuntimeException e) {
            log.warn("平台加密列[{}]长度归一失败，保留原值", dto.getFieldKey(), e);
        }
    
    }

    /**
         * 视图模型的平台加密列映射（配置态直通引用识别）：输出列在每个分支都恰好是「源列直通」映射
        * （kind=column、源表+源列命中平台加密列白名单）且各分支策略一致时，该输出列标记为该策略；
         * 任一分支为常量/null 映射或引用非平台加密列时不予标记（union all 下混合来源无法用单一方式读写）。
         * 手写态 viewConfig 为空时返回空映射：无识别，加密配置由人工负责。
         * 声明明文长取各直通分支的最大值（union all 容量上界），全部分支均未声明时为 null
         *
         * @param model 数据库视图模型
         * @return 输出列名小写 → 平台加密列条目（加密方式+声明明文长）
         */
    Map<String, DynamicTableFacade.PlatformEncryptedColumn> viewPlatformEncryptedColumns(SysBizDataModelEntity model) {

        var config = model.getViewConfig();
        if (config == null || config.getColumns() == null) {
            return Map.of();
        }
        var branches = config.getBranches() == null ? List.<ViewBranch>of() : config.getBranches();
        var map = new LinkedHashMap<String, DynamicTableFacade.PlatformEncryptedColumn>();
        for (var column : config.getColumns()) {
            if (column == null || StringUtils.isEmpty(column.getName())) {
                continue;
            }
            EncryptType columnType = null;
            Integer plainLength = null;
            boolean passthrough = true;
            for (var branch : branches) {
                var source = branch == null || branch.getMapping() == null
                        ? null : branch.getMapping().get(column.getName());
                if (source == null || !"column".equals(source.getKind()) || StringUtils.isEmpty(source.getColumn())) {
                    passthrough = false;
                    break;
                }
                var sourceColumn = platformEncryptedColumnRegistry.platformEncryptedColumn(branch.getTable(),
                        source.getColumn().trim());
                if (sourceColumn == null || columnType != null && columnType != sourceColumn.encryptType()) {
                    passthrough = false;
                    break;
                }
                columnType = sourceColumn.encryptType();
                if (sourceColumn.plainLength() != null
                        && (plainLength == null || sourceColumn.plainLength() > plainLength)) {
                    plainLength = sourceColumn.plainLength();
                }
            }
            if (passthrough && columnType != null) {
                map.put(column.getName().toLowerCase(),
                        new DynamicTableFacade.PlatformEncryptedColumn(column.getName(), columnType, plainLength));
            }
        }
        return map;
    
    }

    /**
         * 校验并规范化索引定义：索引名合法且同表唯一、列必须存在且可建索引、列不重复、合计键长不超方言上限
         * <p>与同步时的校验同源（{@code BizDataService.tableIndexes}）：这里拦住的是配置阶段的错误，
         * 那里拦住的是配置之后字段被删改导致的失效，两处口径不一致会让「存得下但同步必然失败」的配置进入库中。
         * 合计键长两处都走 {@link IndexKeyRules}，阈值只有一份</p>
         *
         * @param model   所属模型（按模型ID加载物理列清单用于校验）
         * @param indexes 前端提交的索引定义，可为空
         * @return 规范化后的索引定义（列名取物理列的原始大小写）
         */
    List<ModelIndex> normalizeIndexes(SysBizDataModelEntity model, List<ModelIndex> indexes) {

        if (ListUtils.isEmpty(indexes)) {
            return List.of();
        }
        AssertUtils.isTrue(indexes.size() <= MAX_INDEX_COUNT, "单个表的索引数量不能超过" + MAX_INDEX_COUNT + "个");
        var columns = bizDataService.getModelColumns(model.getId());
        //与 getModelColumns 各自解析一次方言：两处都可能拿到 null，回落的通用规则一致，结论不会分叉
        var dialect = DynamicTableFacade.currentDialectOrNull();
        var names = new HashSet<String>();
        var normalized = new ArrayList<ModelIndex>();
        for (var index : indexes) {
            AssertUtils.isTrue(StringUtils.isNotEmpty(index.getName()), "请填写索引名");
            AssertUtils.isTrue(INDEX_NAME_PATTERN.matcher(index.getName()).matches(),
                    "索引名[" + index.getName() + "]不合法（字母开头，仅字母/数字/下划线，最长63个字符）");
            AssertUtils.isTrue(names.add(index.getName().toLowerCase()), "索引名[" + index.getName() + "]重复");
            AssertUtils.isTrue(ListUtils.isNotEmpty(index.getColumns()), "索引[" + index.getName() + "]未选择索引列");
            AssertUtils.isTrue(index.getColumns().size() <= MAX_INDEX_COLUMN_COUNT,
                    "索引[" + index.getName() + "]的列数不能超过" + MAX_INDEX_COLUMN_COUNT + "个");
            var saved = new ModelIndex();
            saved.setName(index.getName());
            saved.setUnique(Boolean.TRUE.equals(index.getUnique()));
            saved.setDescription(index.getDescription());
            var savedColumns = new ArrayList<String>();
            var keyBytes = 0;
            for (var configured : index.getColumns()) {
                var column = columns.stream().filter(c -> c.getColumn().equalsIgnoreCase(configured)).findFirst().orElse(null);
                AssertUtils.notNull(column, "索引[" + index.getName() + "]引用了不存在的列[" + configured + "]");
                AssertUtils.isTrue(Boolean.TRUE.equals(column.getIndexable()),
                        "索引[" + index.getName() + "]的列[" + column.getColumn() + "]不支持建索引：" + column.getReason());
                AssertUtils.isFalse(savedColumns.contains(column.getColumn()),
                        "索引[" + index.getName() + "]的列[" + column.getColumn() + "]重复");
                savedColumns.add(column.getColumn());
                //估不出字节数的列按 0 计：合计判定只会偏松，而偏严会把本来能建成的索引挡在配置期
                keyBytes += column.getIndexKeyBytes() == null ? 0 : column.getIndexKeyBytes();
            }
            //各方言的键长上限针对整个索引而非单列，逐列通过不代表合计通过
            var total = IndexKeyRules.ofKeyBytes(dialect, keyBytes);
            AssertUtils.isTrue(total.indexable(), "索引[" + index.getName() + "]不支持建索引：" + total.reason());
            saved.setColumns(savedColumns);
            normalized.add(saved);
        }
        return normalized;
    
    }

    /**
         * 校验字段未被模型索引引用（删除字段、修改数据库字段名时调用）
         * <p>索引定义存的是物理列名，字段被删或改名后再同步会生成一条执行必然失败的 DDL，
         * 且删列会让组合索引的语义静默改变，因此在元数据变更时就拦下，让管理员显式调整索引配置</p>
         *
         * @param model    所属模型，可为 null（模型不存在时无索引可校验）
         * @param fieldKey 字段的数据库字段名
         * @param action   操作描述（异常提示用）
         */
    void assertFieldNotIndexed(SysBizDataModelEntity model, String fieldKey, String action) {

        if (model == null || ListUtils.isEmpty(model.getIndexes())) {
            return;
        }
        for (var index : model.getIndexes()) {
            var referenced = index.getColumns() != null && index.getColumns().stream().anyMatch(c -> c.equalsIgnoreCase(fieldKey));
            AssertUtils.isFalse(referenced, "字段[" + fieldKey + "]被索引[" + index.getName() + "]引用，请先调整索引配置后再" + action);
        }
    
    }
}
