package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.DeleteException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.service.impl.PlatformEncryptedColumnRegistry;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.domain.bizModule.SysBizModuleEntity;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizData.IBizExtSourceService;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.service.impl.bizData.FieldEncryptor;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.tran.TranListener;
import org.noear.solon.data.tran.TranUtils;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.*;
import java.util.function.Function;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignSupport.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignTypes.*;

/**
 * {@code BizDesignService} 拆分协作类：Model 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignModelService extends BaseService<SysBizDataModelEntity, SysBizDataModelEntityProxy> {

    @Inject
    private BizDesignDbViewModelService dbViewModelService;
    @Inject
    private BizDesignFieldService fieldService;
    @Inject
    private BizDesignRefScanService refScanService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizExtSourceService bizExtSourceService;
    @Inject
    private PlatformEncryptedColumnRegistry platformEncryptedColumnRegistry;

    Class<?>[] syncTables() {

        return BizDesignService.SYNC_TABLES;
    
    }

    List<SysBizDataModelDTO> getDataModelList(@NotNull(message = "业务ID不能为空") Long businessId) {

        return query(model -> model.businessId().eq(businessId))
                .orderBy(model -> model.id().asc())
                .select(SysBizDataModelDTO.class)
                .toList();
    
    }

    List<SysBizDataModelListDTO> getAllDataModelList() {

        return query()
                .orderBy(model -> {
                    model.businessId().asc();
                    model.id().asc();
                })
                .select(SysBizDataModelListDTO.class)
                .toList();
    
    }

    void addOrUpdateDataModel(@Validated @NotNull(message = "请求参数不能为空") SysBizDataModelDTO dto) {

        assertBusinessMutable(dto.getBusinessId(), "新增或修改数据模型");
        AssertUtils.isTrue(MODEL_TYPE_MAIN.equals(dto.getModelType()) || MODEL_TYPE_SUB.equals(dto.getModelType()), "模型类型只能为主表或子表");
        //数据来源准入：视图名拼进建视图 DDL，必须可被方言引用；视图可为主表或子表（子表须含 master_id 输出列，syncDbView 校验）
        var sourceType = StringUtils.isEmpty(dto.getSourceType()) ? SOURCE_TYPE_TABLE : dto.getSourceType();
        AssertUtils.isTrue(SOURCE_TYPE_TABLE.equals(sourceType) || SOURCE_TYPE_DB_VIEW.equals(sourceType),
                "数据来源只支持物理表或数据库视图");
        boolean dbView = SOURCE_TYPE_DB_VIEW.equals(sourceType);
        //存储类型准入：空视为LOCAL；EXTERNAL（外部只读数据源）不能建在数据库视图之上
        var storageType = BizDesignSupport.normalizeStorageType(dto.getStorageType());
        boolean external = BizQueryConstants.STORAGE_EXTERNAL.equals(storageType);
        AssertUtils.isFalse(external && dbView, "外部只读模型不能使用数据库视图作为数据源");
        if (dbView) {
            AssertUtils.isTrue(VIEW_CODE_PATTERN.matcher(dto.getCode()).matches(),
                    "视图名[" + dto.getCode() + "]不合法（字母或下划线开头，仅字母/数字/下划线，最长50个字符）");
        }
        // code 全局唯一（物理表名 = code，跨业务重名会撞表）
        AssertUtils.isFalse(query(model -> {
            model.code().eq(dto.getCode());
            if (dto.getId() != null) {
                model.id().ne(dto.getId());
            }
        }).any(), "数据库表名[" + dto.getCode() + "]已存在");
        if (dto.getId() == null) {//新增
            //外部模型需要先有模型ID与字段行才能保存外部源配置，新建入口无法一次备齐，统一要求先建 LOCAL 再切换
            AssertUtils.isFalse(external, "外部只读模型需先以 LOCAL 创建，保存字段与外部数据源配置后再切换存储类型");
            dto.setStorageType(BizQueryConstants.STORAGE_LOCAL);
            if (dbView) {
                //视图模型冲突防护：同名表拒绝（视图不可遮蔽物理表），同名视图允许（同步时 DROP+CREATE 覆盖）
                AssertUtils.isFalse(DynamicTableFacade.tableExists(dto.getCode()),
                        "数据库中已存在同名表[" + dto.getCode() + "]，请更换视图名或先清理对应物理表");
                //配置态生成权威 SELECT / 手写态轻量校验并作废配置态，校验通过才落库
                dbViewModelService.applyViewDefinition(dto);
            } else {
                //物理表冲突防护：同名表已存在（系统表/遗留表）时拒绝，防止 syncTable 误改非本模型的表
                AssertUtils.isFalse(bizDataService.physicalTableExists(dto.getCode()),
                        "数据库中已存在同名表[" + dto.getCode() + "]，请更换表名或先清理对应物理表");
            }
            if (MODEL_TYPE_MAIN.equals(dto.getModelType())) {
                //一个业务只允许一个主表
                AssertUtils.isFalse(query(model -> {
                    model.businessId().eq(dto.getBusinessId());
                    model.modelType().eq(MODEL_TYPE_MAIN);
                }).any(), "一个业务只允许存在一个主表");
                dto.setMainModelId(null);
            } else {//子表必须关联同业务主表
                assertSubModelMain(dto);
            }
            var entity = dto.toEntity();
            //索引配置只能经 saveModelIndexes 校验后写入，此处忽略请求值，避免绕过列存在性/可建索引校验
            entity.setIndexes(null);
            if (insert(entity) == 0) {
                throw new InsertException();
            }
            //视图模型不播种字段行：字段行由「同步到数据库」按实际视图列对账生成（物理结构是唯一事实来源）
            if (!dbView) {
                fieldService.createDefaultFields(entity, dto);
            }
            //不自动建表：物理表由管理员在数据模型界面点击「同步到数据库」创建，避免设计过程中的每次保存都执行 DDL
        } else {//修改
            var dbEntity = queryById(dto.getId());
            AssertUtils.isTrue(dbEntity != null, "ID[" + dto.getId() + "]不存在");
            //数据来源创建后不可变更：表/视图的字段行对账口径完全不同，中途切换会留下半表半视图的混合状态
            AssertUtils.isTrue(SOURCE_TYPE_DB_VIEW.equals(dbEntity.getSourceType()) == dbView,
                    "数据来源创建后不可变更，请删除模型后重新创建");
            //改表名时校验新名对应的物理表不冲突；未改名则跳过（表属本模型，syncTable 走补列）
            if (!dto.getCode().equals(dbEntity.getCode())) {
                if (dbView) {
                    AssertUtils.isFalse(DynamicTableFacade.tableExists(dto.getCode()),
                            "数据库中已存在同名表[" + dto.getCode() + "]，请更换视图名或先清理对应物理表");
                    //旧视图已生成时改名会让旧视图失联（同名视图覆盖仅限不改名场景）
                    AssertUtils.isFalse(DynamicTableFacade.viewExists(dbEntity.getCode()),
                            "模型已生成数据库视图[" + dbEntity.getCode() + "]，直接改名会让旧视图失联；"
                                    + "如确认旧视图可弃，请删除模型时选择删除物理视图后再改名");
                } else {
                    AssertUtils.isFalse(bizDataService.physicalTableExists(dto.getCode()),
                            "数据库中已存在同名表[" + dto.getCode() + "]，请更换表名或先清理对应物理表");
                    //旧表已存在时改名会让 syncTable 按新名另建空表，旧表连同全部业务数据静默失联，必须先处理旧表
                    AssertUtils.isFalse(bizDataService.physicalTableExists(dbEntity.getCode()),
                            "模型已生成物理表[" + dbEntity.getCode() + "]，直接改名会让旧表及数据不可达；"
                                    + "如确认旧表可弃，请先删除该物理表（或删模型时选择删除物理表）再改名");
                }
            }
            //模型类型创建后不可变更，以库中类型覆盖请求值
            dto.setModelType(dbEntity.getModelType());
            //存储类型可切换但受数据量与外部源完整性约束；请求未携带时沿用库中值，避免编辑模型把 EXTERNAL 重置为 LOCAL
            var oldStorageType = BizDesignSupport.normalizeStorageType(dbEntity.getStorageType());
            var requestedStorageType = StringUtils.isEmpty(dto.getStorageType()) ? oldStorageType : BizDesignSupport.normalizeStorageType(dto.getStorageType());
            AssertUtils.isFalse(BizQueryConstants.STORAGE_EXTERNAL.equals(requestedStorageType)
                    && MODEL_TYPE_SUB.equals(dto.getModelType()), "外部只读模型不支持子表");
            if (!oldStorageType.equals(requestedStorageType)) {
                //LOCAL↔EXTERNAL 切换会让既有业务数据的落点整体改变，有数据一律拒绝，要求先清理
                var rowCount = bizDataService.countRows(dto.getId(), List.of());
                AssertUtils.isTrue(rowCount == 0L, "模型[" + dbEntity.getName() + "]已存在" + rowCount
                        + "条业务数据，不允许切换存储类型");
                if (BizQueryConstants.STORAGE_EXTERNAL.equals(requestedStorageType)) {
                    assertExternalReady(dto.getId(), dbEntity.getName());
                }
            }
            dto.setStorageType(requestedStorageType);
            //索引配置由独立入口维护：模型编辑请求不携带该字段，整行更新前必须回填库中值，否则每次编辑模型都会清空索引
            dto.setIndexes(dbEntity.getIndexes());
            if (MODEL_TYPE_SUB.equals(dbEntity.getModelType())) {
                assertSubModelMain(dto);
            } else {
                dto.setMainModelId(null);
            }
            if (dbView) {
                var syncedSql = dbEntity.getViewSyncedSql();
                dbViewModelService.applyViewDefinition(dto);
                //定义未变化时保留同步标记：仅改名称/描述不应把已同步的视图误报成「未同步」
                if (syncedSql != null && syncedSql.equals(dto.getViewSql())) {
                    dto.setViewSyncedSql(syncedSql);
                }
            } else {
                //表模型不落视图列：防御性清空，避免伪造请求值写进表模型
                dto.setViewConfig(null);
                dto.setViewSql(null);
                dto.setViewSyncedSql(null);
            }
            if (updatable(dto.toEntity()).executeRows() == 0) {
                throw new UpdateException();
            }
            //对已勾选表类型中尚未存在的字段自动补充创建（sort 从当前最大递增）；视图模型字段行由同步对账生成，
            //外部只读模型的字段行由外部列映射维护，二者均不补种
            if (!dbView && !BizQueryConstants.STORAGE_EXTERNAL.equals(requestedStorageType)) {
                fieldService.appendTableTypeFields(dto, dbEntity);
            }
            //不自动补列：物理表变更由管理员点击「同步到数据库」触发
        }
    
    }

    /**
         * 校验子表的 mainModelId 必须指向同一业务的主表，relation 必填且枚举合法
         */
    void assertSubModelMain(SysBizDataModelDTO dto) {

        AssertUtils.notNull(dto.getMainModelId(), "子表必须关联主表");
        AssertUtils.notNull(dto.getRelation(), "子表必须选择关联关系");
        AssertUtils.isTrue(MODEL_RELATIONS.contains(dto.getRelation()), "关联关系只能为一对一或一对多");
        var mainModel = queryById(dto.getMainModelId(), SysBizDataModelDTO.class);
        AssertUtils.isTrue(mainModel != null
                        && dto.getBusinessId().equals(mainModel.getBusinessId())
                        && MODEL_TYPE_MAIN.equals(mainModel.getModelType()),
                "关联的主表不存在或不是同一业务的主表");
        AssertUtils.isFalse(BizQueryConstants.STORAGE_EXTERNAL.equals(mainModel.getStorageType()),
                "外部只读模型不支持子表");
    
    }

    /**
         * 切入 EXTERNAL 前的完整性校验：外部源配置已保存、主键字段行存在且映射列合法、无明细表
         *
         * @param modelId   数据模型ID
         * @param modelName 模型名称（异常消息用）
         */
    void assertExternalReady(Long modelId, String modelName) {

        var source = bizExtSourceService.getByModelId(modelId);
        AssertUtils.notNull(source, "模型[" + modelName + "]缺少外部数据源配置，请先保存外部数据源后再切换存储类型");
        var idField = db.queryable(SysBizDataModelFieldEntity.class)
                .where(field -> field.modelId().eq(modelId))
                .where(field -> field.fieldKey().eq("id"))
                .firstOrNull();
        AssertUtils.notNull(idField, "外部只读模型[" + modelName + "]缺少主键字段id，无法映射外部主键列");
        var idColumn = StringUtils.isEmpty(idField.getExtColumn()) ? "id" : idField.getExtColumn();
        AssertUtils.isTrue(EXTERNAL_IDENTIFIER_PATTERN.matcher(idColumn).matches(),
                "外部主键列[" + idColumn + "]不合法（需字母开头，仅含字母/数字/下划线/美元符，最长64）");
        AssertUtils.isFalse(query(model -> model.mainModelId().eq(modelId)).any(),
                "外部只读模型[" + modelName + "]不支持子表，请先删除明细表");
    
    }

    /**
         * 校验业务所属模块不是系统模块：系统模块内的业务及其设计资源（数据模型/字段/视图/脚本/工作流）均只读
         *
         * @param businessId 业务ID
         * @param action     动作描述（如"新增数据模型"），用于异常消息
         */
    void assertBusinessMutable(Long businessId, String action) {

        var business = db.queryable(SysBusinessEntity.class).whereById(businessId).firstOrNull();
        AssertUtils.isTrue(business != null, "业务ID[" + businessId + "]不存在");
        var module = db.queryable(SysBizModuleEntity.class).whereById(business.getModuleId()).firstOrNull();
        AssertUtils.isTrue(module != null, "业务所属模块ID[" + business.getModuleId() + "]不存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(module.getSystem()),
                "模块[" + module.getName() + "]为系统内置模块，不允许" + action);
    
    }

    /**
         * 校验数据模型所属业务不是系统模块：字段/索引/同步数据库等以模型为入参的写入口经此转调
         *
         * @param modelId 数据模型ID
         * @param action  动作描述，用于异常消息
         */
    void assertModelMutable(Long modelId, String action) {

        var model = queryById(modelId);
        AssertUtils.notNull(model, "数据模型ID[" + modelId + "]不存在");
        assertBusinessMutable(model.getBusinessId(), action);
    
    }

    List<ImportTableDTO> listImportTables() {

        var result = new ArrayList<ImportTableDTO>();
        var modelByCode = new TreeMap<String, SysBizDataModelDTO>(String.CASE_INSENSITIVE_ORDER);
        for (var model : db.queryable(SysBizDataModelEntity.class).select(SysBizDataModelDTO.class).toList()) {
            modelByCode.put(model.getCode(), model);
        }
        for (var entry : DynamicTableFacade.userTables().entrySet()) {
            var dto = new ImportTableDTO();
            dto.setTableName(entry.getKey());
            dto.setTableComment(entry.getValue());
            var model = modelByCode.get(entry.getKey());
            dto.setBound(model != null);
            dto.setBoundModelName(model == null ? null : model.getName());
            result.add(dto);
        }
        return result;
    
    }

    Long importDataModelFromTable(@Validated @NotNull(message = "请求参数不能为空") DataModelImportDTO dto) {

        assertBusinessMutable(dto.getBusinessId(), "导入数据模型");
        AssertUtils.isTrue(MODEL_TYPE_MAIN.equals(dto.getModelType()) || MODEL_TYPE_SUB.equals(dto.getModelType()),
                "模型类型只能为主表或子表");
        //表名必须出现在数据库表清单中：既是存在性校验，也是后续 hasRows 拼接 SQL 前的白名单防注入闸门
        AssertUtils.notNull(DynamicTableFacade.userTables().get(dto.getTableName()),
                "数据库中不存在表[" + dto.getTableName() + "]");
        AssertUtils.isFalse(query(model -> model.code().eq(dto.getTableName())).any(),
                "数据库表名[" + dto.getTableName() + "]已绑定其他数据模型");
        Long mainModelId = null;
        var mainModelName = "主表";
        if (MODEL_TYPE_MAIN.equals(dto.getModelType())) {
            //一个业务只允许一个主表，与手动新增同口径
            AssertUtils.isFalse(query(model -> {
                model.businessId().eq(dto.getBusinessId());
                model.modelType().eq(MODEL_TYPE_MAIN);
            }).any(), "一个业务只允许存在一个主表");
        } else {
            var main = resolveImportMainModel(dto);
            var shim = new SysBizDataModelDTO();
            shim.setBusinessId(dto.getBusinessId());
            shim.setMainModelId(main.getId());
            shim.setRelation(dto.getRelation());
            assertSubModelMain(shim);
            mainModelId = main.getId();
            mainModelName = main.getName();
        }
        var columns = DynamicTableFacade.importColumns(dto.getTableName());
        if (MODEL_TYPE_SUB.equals(dto.getModelType())) {
            //导入不造列：子表的主子关联依赖物理列 master_id，表里没有就无从建立关联
            AssertUtils.isTrue(columns.stream().anyMatch(c -> "master_id".equalsIgnoreCase(c.name())),
                    "导入子表要求物理表已存在主表关联列[master_id]");
        }
        var specs = collectImportFieldSpecs(dto.getTableName(), columns, DynamicTableFacade.currentDialect(),
                dto.getModelType(), mainModelName,
                columnName -> platformEncryptedColumnRegistry.platformEncryptedColumn(dto.getTableName(), columnName));
        //风险预检：表有数据且缺非空平台列（id/create_time/deleted，无默认值）时，「同步到数据库」补列会直接失败，先拒绝导入；
        //其余平台列要么可空（审计列）要么补列带默认值（version/comp_id；子表 sort_no），不构成风险
        if (DynamicTableFacade.hasRows(dto.getTableName())) {
            var physicalNames = new HashSet<String>();
            for (var column : columns) {
                physicalNames.add(column.name().toLowerCase());
            }
            var missing = new ArrayList<String>();
            for (var required : List.of("id", "create_time", "deleted")) {
                if (!physicalNames.contains(required)) {
                    missing.add(required);
                }
            }
            AssertUtils.isEmpty(missing, "表[" + dto.getTableName() + "]已有数据且缺少平台必需列["
                    + String.join("、", missing) + "]，同步到数据库时补非空列会失败，请先处理表中数据后再导入");
        }
        var entity = new SysBizDataModelEntity();
        entity.setBusinessId(dto.getBusinessId());
        entity.setName(dto.getModelName());
        entity.setCode(dto.getTableName());
        entity.setModelType(dto.getModelType());
        entity.setMainModelId(mainModelId);
        entity.setRelation(MODEL_TYPE_SUB.equals(dto.getModelType()) ? dto.getRelation() : null);
        entity.setTableTypes(List.of());
        //导入来源为系统平台表时打只读标记：禁止配置反向同步，仅允许「从表结构刷新配置」按物理表重建字段行
        entity.setSysTable(dto.getTableName().toLowerCase().startsWith(SYSTEM_TABLE_PREFIX));
        //索引留空：导入不猜索引，需要时管理员在索引配置里补
        entity.setIndexes(null);
        entity.setDescription(dto.getDescription());
        if (insert(entity) == 0) {
            throw new InsertException();
        }
        insertImportFields(entity.getId(), specs);
        return entity.getId();
    
    }

    void refreshModelFromTable(@NotNull(message = "模型ID不能为空") Long modelId) {

        var model = queryById(modelId);
        AssertUtils.isTrue(model != null, "ID[" + modelId + "]不存在");
        assertBusinessMutable(model.getBusinessId(), "从表结构刷新配置");
        //仅限导入自系统平台表的模型：其余模型字段行本可正常编辑，走刷新会静默覆盖手工配置
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getSysTable()),
                "模型[" + model.getName() + "]不是导入的系统平台表，不允许刷新");
        var columns = DynamicTableFacade.importColumns(model.getCode());
        var mainModelName = "主表";
        if (MODEL_TYPE_SUB.equals(model.getModelType()) && model.getMainModelId() != null) {
            var main = queryById(model.getMainModelId(), SysBizDataModelDTO.class);
            mainModelName = main != null ? main.getName() : mainModelName;
        }
        var specs = collectImportFieldSpecs(model.getCode(), columns, DynamicTableFacade.currentDialect(),
                model.getModelType(), mainModelName,
                columnName -> platformEncryptedColumnRegistry.platformEncryptedColumn(model.getCode(), columnName));
        reconcileRefreshFields(modelId, specs);
    
    }

    /**
         * 从表结构刷新的字段行对账（物理表为唯一真源）：消失列删字段行（含配置多出的字段行）、
         * 新增列补字段行、已存在行仅结构属性（type/length/scale）随物理刷新，
         * 人工配置（名称/描述/必填/默认值/排序/隐藏/字典/派生/内置标记）一律保留；
         * 平台加密列的加密方式额外收敛：字段行从未配置（空）时随物理真源收敛为平台口径与明文长，
         * 显式配置过（含 NONE）则人工优先整行不重置。
         * 例外：内置标记与物理规格不一致（列的内置归属随平台口径变化，如主表 sort_no 由子表专属内置列
         * 回归普通业务列）时整行按物理重建——只读模型的人工配置本就无从修正，残留的必填/内置标记
         * 会让可空物理列持续报可空性差异、必填校验误拦截
         * ID 与 OBJECT 物理承载同列（bigint），互转是配置态能力——双方类型同属 ID 族时整行跳过不重置，
         * 与编辑侧内置字段互转的放行口径一致；字段行 id 保持不变，流程节点绑定与视图字段引用不因刷新悬空
         *
         * @param modelId 模型ID
         * @param specs   物理列转换出的字段行规格（{@link #collectImportFieldSpecs} 产物）
         */
    void reconcileRefreshFields(Long modelId, List<ImportFieldSpec> specs) {

        var existing = db.queryable(SysBizDataModelFieldEntity.class)
                .where(field -> field.modelId().eq(modelId)).toList();
        var existingByKey = new HashMap<String, SysBizDataModelFieldEntity>();
        existing.forEach(field -> existingByKey.put(field.getFieldKey().toLowerCase(), field));
        var specKeys = new HashSet<String>();
        specs.forEach(spec -> specKeys.add(spec.fieldKey()));
        //消失列删字段行：物理表已不再有该列
        var removedKeys = existing.stream().map(SysBizDataModelFieldEntity::getFieldKey)
                .filter(fieldKey -> !specKeys.contains(fieldKey.toLowerCase())).toList();
        if (!removedKeys.isEmpty()) {
            db.deletable(SysBizDataModelFieldEntity.class).where(field -> {
                field.modelId().eq(modelId);
                field.fieldKey().in(removedKeys);
            }).executeRows();
        }
        var newSpecs = new ArrayList<ImportFieldSpec>();
        for (var spec : specs) {
            var row = existingByKey.get(spec.fieldKey());
            if (row == null) {
                //新增列补字段行
                newSpecs.add(spec);
                continue;
            }
            //ID 族保留：互转与引用配置是配置态能力，物理承载同为 bigint，刷新不重置
            if (BizDesignSupport.isIdOrObjectType(row.getType()) && BizDesignSupport.isIdOrObjectType(spec.type())) {
                continue;
            }
            //内置归属变化（平台口径调整）：整行按物理重建，清掉遗留的必填/内置标记与旧展示名
            if (Boolean.TRUE.equals(row.getBuiltIn()) != spec.builtIn()) {
                row.setName(spec.name());
                row.setDescription(spec.description());
                row.setType(spec.type());
                row.setLength(spec.length());
                row.setScale(spec.scale());
                row.setRequired(spec.required());
                row.setBuiltIn(spec.builtIn());
                if (spec.encryptType() != null) {
                    row.setEncryptType(spec.encryptType());
                }
                if (db.updatable(row).executeRows() == 0) {
                    throw new UpdateException();
                }
                continue;
            }
            var changed = false;
            if (spec.encryptType() != null) {
                if (StringUtils.isEmpty(row.getEncryptType())) {
                    //从未配置过加密方式：随物理真源收敛为平台口径（含明文长折算后的结构属性一并收敛）
                    row.setEncryptType(spec.encryptType());
                    changed = true;
                } else if (!spec.encryptType().equalsIgnoreCase(row.getEncryptType())) {
                    //显式配置过（含人为选 NONE）：人工优先，整行跳过不重置
                    continue;
                }
            }
            //结构属性随物理真源：length/scale 跟随规格（无长度语义的类型本就应为 null）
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
        insertImportFields(modelId, newSpecs);
    
    }

    /**
         * 按导入字段行规格批量写入字段行（导入数据模型与从表结构刷新共用，保证两条链路字段行口径一致）
         *
         * @param modelId 模型ID
         * @param specs   导入字段行规格
         */
    void insertImportFields(Long modelId, List<ImportFieldSpec> specs) {

        var fields = new ArrayList<SysBizDataModelFieldEntity>();
        for (var spec : specs) {
            var field = new SysBizDataModelFieldEntity();
            field.setModelId(modelId);
            field.setName(spec.name());
            field.setFieldKey(spec.fieldKey());
            field.setType(spec.type());
            field.setLength(spec.length());
            field.setScale(spec.scale());
            field.setRequired(spec.required());
            field.setSort(spec.sort());
            field.setDescription(spec.description());
            field.setBuiltIn(spec.builtIn());
            field.setEncryptType(spec.encryptType());
            fields.add(field);
        }
        for (var batch : ListUtils.splitList(fields, 500)) {
            db.insertable(batch).executeRows();
        }
    
    }

    /**
         * 解析子表导入的关联主表：显式指定时按ID取（不存在即报错），未指定时取业务下唯一主表
         *
         * @param dto 导入请求
         * @return 关联主表
         * @throws ArgumentException 显式指定的主表不存在，或业务下主表不存在/不唯一时抛出
         */
    SysBizDataModelDTO resolveImportMainModel(DataModelImportDTO dto) {

        if (dto.getMainModelId() != null) {
            var main = queryById(dto.getMainModelId(), SysBizDataModelDTO.class);
            AssertUtils.isTrue(main != null, "关联的主表ID[" + dto.getMainModelId() + "]不存在");
            return main;
        }
        var mains = query(model -> {
            model.businessId().eq(dto.getBusinessId());
            model.modelType().eq(MODEL_TYPE_MAIN);
        }).select(SysBizDataModelDTO.class).toList();
        AssertUtils.isTrue(mains.size() == 1, "业务下主表不存在或有多个，请指定关联主表");
        return mains.getFirst();
    
    }

    /**
         * 将物理列清单校验并转换为导入字段行规格（纯读阶段，不产生任何写入）：
         * 平台内置列按模板口径（带长度的列以物理列实际为准，与同步状态比对口径对齐），其余列经类型映射器转换；
         * 平台加密列（命中判定由调用方注入，物理表模型=实体白名单、视图模型=配置态直通映射）播种同源加密方式
         * 并把物理密文长折算为明文长；
         * 字段名非法、忽略大小写重复、类型不支持的列全部收集，一次性报错避免管理员逐列试错
         *
         * @param tableName               物理表名（异常消息用）
         * @param columns                 物理列元数据清单（已按列序排列）
         * @param dialect                 数据库方言（类型映射用）
         * @param modelType               模型类型（main/sub：内置列模板按类型取清单，sort_no/master_id 仅子表、bill_no 仅主表）
         * @param mainModelName           主表模型名（master_id 列的字段名称取它）
         * @param platformEncryptColumnOf 平台加密列判定（入参=列名小写，返回白名单条目含声明明文长；非平台加密列返回 null）
         * @return 校验通过的导入字段行规格，按列序排列
         * @throws ArgumentException 存在不支持导入的列时抛出（消息全量列出所有问题）
         */
    List<ImportFieldSpec> collectImportFieldSpecs(String tableName, List<PhysicalTableColumn> columns,
                                                          DynamicDatabase dialect, String modelType, String mainModelName,
                                                          Function<String, DynamicTableFacade.PlatformEncryptedColumn> platformEncryptColumnOf) {

        var templates = BizDesignSupport.importBuiltinTemplates(modelType);
        var errors = new ArrayList<String>();
        var fieldKeys = new HashSet<String>();
        var specs = new ArrayList<ImportFieldSpec>();
        for (var column : columns) {
            var key = column.name().toLowerCase();
            if (!fieldKeys.add(key)) {
                errors.add("列[" + column.name() + "]字段名[" + key + "]与同表其他列忽略大小写后重复");
                continue;
            }
            var template = templates.get(key);
            if (template != null) {
                //平台内置列按模板生成字段行，列注释并入描述；模板带长度的列（IP 等）取物理列实际长度，
                //与同步状态比对口径（严格比 varchar 长度）一致，否则导入/刷新后字段行与物理列恒报类型差异。
                //必填取物理可空性：导入/刷新以物理结构为唯一真源，模板只提供字段名/类型/内置标记
                var name = "master_id".equals(template.fieldKey()) ? mainModelName : template.name();
                var length = template.length() != null && column.size() != null ? column.size() : template.length();
                specs.add(new ImportFieldSpec(name, template.fieldKey(), template.type(), length, null,
                        !column.nullable(), BizDesignSupport.truncated(column.remarks(), 500), column.ordinal(), true, null));
                continue;
            }
            if (!FIELD_KEY_PATTERN.matcher(key).matches()) {
                errors.add("列[" + column.name() + "]字段名[" + key + "]不符合字段名规则（字母开头，仅字母/数字/下划线，最长50）");
                continue;
            }
            var mapping = PhysicalTypeMapper.map(dialect, column.typeName(), column.size(), column.scale());
            if (mapping == null) {
                errors.add("列[" + column.name() + "]类型[" + column.typeName() + "]暂不支持导入");
                continue;
            }
            //平台加密列：字段行 length 语义为明文口径——实体/来源列声明了明文长时直接取声明值
            //（与实体建表、同步比对同源，不再看物理列长）；未声明长度时才按物理实际长反推回写
            //（反推失败或列长读不到时保留物理映射口径，不阻断导入）
            var platformColumn = platformEncryptColumnOf.apply(key);
            var kind = mapping.kind();
            var length = mapping.length();
            if (platformColumn != null) {
                var plain = platformColumn.plainLength();
                if (plain == null && column.size() != null) {
                    plain = FieldEncryptor.plainColumnLength(column.size(), platformColumn.encryptType());
                }
                if (plain != null && plain > 0) {
                    length = plain;
                    if (kind == DynamicColumnKind.STRING || kind == DynamicColumnKind.LONG_TEXT) {
                        //类型按明文长重判：密文放大后越过 TEXT 上限的列会被误判为大文本
                        kind = DynamicColumnKind.STRING;
                    }
                }
            }
            //列注释优先作为字段显示名，便于导入后表单直接看到业务含义；无注释时回退物理列名。
            //显示名允许重复，字段唯一性由 field_key 保证
            var remarks = column.remarks();
            var displayName = remarks == null || remarks.isBlank()
                    ? BizDesignSupport.truncated(column.name(), 50) : BizDesignSupport.truncated(remarks.strip(), 50);
            specs.add(new ImportFieldSpec(displayName, key,
                    PhysicalTypeMapper.businessType(kind, length), length, mapping.scale(),
                    !column.nullable(), BizDesignSupport.truncated(remarks, 500), column.ordinal(), false,
                    platformColumn == null ? null : platformColumn.encryptType().name()));
        }
        if (!errors.isEmpty()) {
            throw new ArgumentException("表[" + tableName + "]导入校验失败：" + String.join("；", errors));
        }
        return specs;
    
    }

    void deleteDataModel(@NotNull(message = "模型ID不能为空") Long modelId,
                                @NotNull(message = "是否删除物理表不能为空") Boolean dropTable) {

        var model = queryById(modelId);
        AssertUtils.isTrue(model != null, "ID[" + modelId + "]不存在");
        assertBusinessMutable(model.getBusinessId(), "删除数据模型");
        //主表存在明细表时不可删：孤儿明细表的 master_id 悬空会让子表数据无法关联展示
        AssertUtils.isFalse(query(m -> m.mainModelId().eq(modelId)).any(),
                "主表[" + model.getName() + "]下存在明细表，请先删除明细表后再删除");
        //被视图/工作流引用时不允许删除（引用明细由前端预检结构化展示，此处兜底防并发窗口）
        var refs = refScanService.getModelReferences(modelId, null);
        AssertUtils.isEmpty(refs, "模型[" + model.getName() + "]被" + refs.size() + "处配置（视图/工作流/字段计算）引用，请先解除引用后再删除");
        //仍有未终结流程实例（草稿/进行中/已退回）时不允许删除：防实例与待办悬挂在已删模型上
        var inFlight = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(modelId))
                .where(i -> i.state().in(FlowConst.INSTANCE_UNFINISHED_STATES))
                .count();
        AssertUtils.isTrue(inFlight == 0L, "模型[" + model.getName() + "]仍有" + inFlight
                + "个未终结流程实例（草稿/进行中/已退回），请先在流程干预中结束或作废相关流程后再删除");
        //物理表删除是不可回滚的 DDL：放到配置事务提交后执行。放在事务内会先删表再删配置，
        //后续任何一步失败都留下「表已删、模型还在」的中间态；提交后删失败只留孤儿表，可人工清理
        registerPhysicalDropAfterCommit(model, Boolean.TRUE.equals(dropTable));
        //级联删除该模型下所有字段
        db.deletable(SysBizDataModelFieldEntity.class).where(field -> field.modelId().eq(modelId)).executeRows();
        //外部源配置随模型一并清理，避免同ID重建时残留旧数据源/表名绑定
        bizExtSourceService.deleteByModelId(modelId);
        if (deleteById(modelId) == 0) {
            throw new DeleteException();
        }
    
    }

    /**
         * 注册「配置事务提交后删除物理对象」：DDL 不可回滚，只有配置删除成功才允许删表/删视图
         * <p>
         * 外部只读模型没有平台物理对象，不处理；不删除物理表时保留旧表，同名 code 重建模型走「表已存在→补列」复用。
         *
         * @param model     被删除的模型（提交后仍可读其内存字段）
         * @param dropTable 是否删除物理对象
         */
    void registerPhysicalDropAfterCommit(SysBizDataModelEntity model, boolean dropTable) {

        if (!dropTable || BizQueryConstants.STORAGE_EXTERNAL.equals(model.getStorageType())) {
            return;
        }
        //表名 = 模型 code（与 BizDataService.getTableName 一致）；视图模型的物理对象是视图
        var table = model.getCode();
        var dbView = SOURCE_TYPE_DB_VIEW.equals(model.getSourceType());
        Runnable drop = () -> {
            try {
                if (dbView) {
                    DynamicTableFacade.dropViewIfExists(table);
                } else {
                    DynamicTableFacade.dropTableIfExists(table);
                }
            } catch (Exception e) {
                //配置已删除，物理对象残留不影响平台运行：留明确日志供人工清理
                log.warn("[数据模型] 物理对象[{}]删除失败，配置已删除，可人工清理: {}", table, e.getMessage(), e);
            }
        };
        if (TranUtils.inTrans()) {
            TranUtils.listen(new TranListener() {
                @Override
                public void afterCommit() {
                    drop.run();
                }
            });
        } else {
            drop.run();
        }
    
    }

    List<SysBizDataModelFieldDTO> getModelFieldList(@NotNull(message = "模型ID不能为空") Long modelId) {

        var dtos = db.queryable(SysBizDataModelFieldEntity.class)
                .where(field -> field.modelId().eq(modelId))
                .orderBy(field -> field.sort().asc())
                .select(SysBizDataModelFieldDTO.class)
                .toList();
        //兼容旧数据：scale 列上线前 DECIMAL 的 length 存的是小数位、精度固定 18，转换为新版语义（length=总长度、scale=小数位）
        for (var dto : dtos) {
            if (FIELD_TYPE_DECIMAL.equals(dto.getType()) && dto.getScale() == null && dto.getLength() != null) {
                dto.setScale(Math.clamp(dto.getLength(), 0, 6));
                dto.setLength(18);
            }
        }
        fieldService.applyPlatformEncryptTypes(modelId, dtos);
        return dtos;
    
    }

    List<SysBizScriptDTO> getScriptList(@NotNull(message = "业务ID不能为空") Long businessId) {

        return db.queryable(SysBizScriptEntity.class)
                .where(script -> script.businessId().eq(businessId))
                .orderBy(script -> script.id().asc())
                .select(SysBizScriptDTO.class)
                .toList();
    
    }

    void addOrUpdateScript(@Validated @NotNull(message = "请求参数不能为空") SysBizScriptDTO dto) {

        assertBusinessMutable(dto.getBusinessId(), "新增或修改脚本");
        AssertUtils.isTrue(SCRIPT_EVENTS.contains(dto.getEvent()), "触发事件[" + dto.getEvent() + "]不合法，只允许beforeSubmit/taskNode/afterSave");
        //保存后为旁路事件：忽略异常强制开启（前端同步禁用该开关），运行时执行器亦按事件兜底
        if (EVENT_AFTER_SAVE.equals(dto.getEvent())) {
            dto.setIgnoreException(true);
        }
        //脚本预编译校验（语法错误保存前暴露，与流程代码任务同策略；声明集与执行共用，确保校验口径=执行口径）
        if (StringUtils.isNotEmpty(dto.getContent())) {
            try {
                OpenloomScripts.compile(BizScriptExecutor.buildScriptCodeSpec(dto.getContent()));
            } catch (Exception e) {
                throw new BusinessException("脚本编译失败: " + e.getMessage());
            }
        }
        if (dto.getId() == null) {//新增
            //同业务内脚本名称唯一（跨业务允许同名）
            AssertUtils.isFalse(db.queryable(SysBizScriptEntity.class)
                    .where(script -> {
                        script.businessId().eq(dto.getBusinessId());
                        script.name().eq(dto.getName());
                    }).any(), "脚本名称[" + dto.getName() + "]已存在");
            if (db.insertable(dto.toEntity()).executeRows() == 0) {
                throw new InsertException();
            }
        } else {//修改
            //同业务内脚本名称唯一，修改时排除自身
            AssertUtils.isFalse(db.queryable(SysBizScriptEntity.class)
                    .where(script -> {
                        script.businessId().eq(dto.getBusinessId());
                        script.name().eq(dto.getName());
                        script.id().ne(dto.getId());
                    }).any(), "脚本名称[" + dto.getName() + "]已存在");
            if (db.updatable(dto.toEntity()).executeRows() == 0) {
                throw new UpdateException();
            }
        }
    
    }

    void deleteScript(@NotNull(message = "脚本ID不能为空") Long scriptId) {

        var script = db.queryable(SysBizScriptEntity.class).whereById(scriptId).firstOrNull();
        AssertUtils.isTrue(script != null, "脚本ID[" + scriptId + "]不存在");
        assertBusinessMutable(script.getBusinessId(), "删除脚本");
        if (db.deletable(SysBizScriptEntity.class).whereById(scriptId).executeRows() == 0) {
            throw new DeleteException();
        }
    
    }
}
