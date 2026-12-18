package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.DeleteException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.service.impl.PlatformEncryptedColumnRegistry;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.*;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignSupport.*;

/**
 * {@code BizDesignService} 拆分协作类：Field 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignFieldService extends BaseService<SysBizDataModelEntity, SysBizDataModelEntityProxy> {

    @Inject
    private BizDesignDbViewModelService dbViewModelService;
    @Inject
    private BizDesignModelService modelService;
    @Inject
    private BizDesignRefScanService refScanService;
    @Inject
    private BizDesignTableSyncService tableSyncService;
    @Inject
    private IBizCalcService bizCalcService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizModelService bizModelService;
    @Inject
    private BizModelMetaService modelMetaService;
    @Inject
    private PlatformEncryptedColumnRegistry platformEncryptedColumnRegistry;

    /**
         * 新增模型自动创建默认字段
         * 先按模型类型无条件播种内置字段行全集（与物理建列口径对齐），主表按业务单据号规则追加了单据号、子表另加主表引用、
         * 租户/公司隔离的业务追加 compId，再按 tableTypes 追加模板字段，sort 连续递增
         */
    void createDefaultFields(SysBizDataModelEntity model, SysBizDataModelDTO dto) {

        //外部只读模型不建物理表，字段行由外部列映射维护，不播种内置字段
        if (BizQueryConstants.STORAGE_EXTERNAL.equals(model.getStorageType())) {
            return;
        }
        int sort = 0;
        var fields = new ArrayList<SysBizDataModelFieldEntity>();
        var existingKeys = new HashSet<String>();
        //无条件内置字段全集（id/审计字段 + 子表明细行顺序）
        sort = appendBuiltinTypeFields(model.getId(), model.getModelType(), existingKeys, fields, sort);
        //业务只查一次：单据号条件播种与租户/公司隔离判定共用
        var business = bizModelService.getBusinessById(model.getBusinessId());
        if (MODEL_TYPE_MAIN.equals(model.getModelType())) {
            sort = appendBillNoField(model.getId(), model.getModelType(), business, existingKeys, fields, sort);
        } else {
            //子表：主表引用，名称取主表名
            var mainModel = queryById(model.getMainModelId(), SysBizDataModelDTO.class);
            fields.add(buildField(model.getId(), mainModel != null ? mainModel.getName() : "主表", "master_id", "OBJECT", null, true, true, ++sort));
            existingKeys.add("master_id");
        }
        //租户/公司隔离的业务：追加公司字段
        if (business != null && Boolean.TRUE.equals(business.getCrossCompany())) {
            fields.add(buildField(model.getId(), COMPANY_FIELD.name(), COMPANY_FIELD.fieldKey(), COMPANY_FIELD.type(), COMPANY_FIELD.length(), COMPANY_FIELD.required(), COMPANY_FIELD.builtIn(), ++sort));
            existingKeys.add(COMPANY_FIELD.fieldKey());
        }
        //根据表类型追加额外默认字段（去重：同一模型下已存在的 fieldKey 不再重复创建）
        appendTemplateFields(model.getId(), dto.getTableTypes(), existingKeys, fields, sort);
        if (!fields.isEmpty()) {
            db.insertable(fields).executeRows();
        }
    
    }

    /**
         * 更新时补种缺失字段行：先补无条件内置字段与业务单据号规则要求的 bill_no 字段（保证字段配置与实际表列一致），
         * 再对已勾选表类型中尚未存在的字段补充创建。
         * sysTable 平台表模型与数据库视图模型跳过内置补种：字段行以物理结构为唯一来源（导入对账/视图同步对账/「从表结构刷新配置」），
         * 补种是自建表的自愈逻辑，套用会凭空造出无对应物理列的字段行（如给无 deleted 列的导入表补出 deleted），
         * 随即使读过滤/写入报列不存在
         *
         * @param dto   模型编辑请求
         * @param model 库中模型实体（sysTable 判定以库中值为准，请求值可被伪造）
         */
    void appendTableTypeFields(SysBizDataModelDTO dto, SysBizDataModelEntity model) {

        //外部只读模型不建物理表，跳过字段补种
        if (BizQueryConstants.STORAGE_EXTERNAL.equals(model.getStorageType())) {
            return;
        }
        var existing = db.queryable(SysBizDataModelFieldEntity.class)
                .where(field -> field.modelId().eq(dto.getId()))
                .toList();
        var existingKeys = new HashSet<String>();
        existing.forEach(field -> existingKeys.add(field.getFieldKey()));
        int sort = existing.stream().mapToInt(field -> field.getSort() == null ? 0 : field.getSort()).max().orElse(0);
        var fields = new ArrayList<SysBizDataModelFieldEntity>();
        if (!Boolean.TRUE.equals(model.getSysTable()) && !BizDesignSupport.isDbView(model)) {
            sort = appendBuiltinTypeFields(dto.getId(), dto.getModelType(), existingKeys, fields, sort);
            //业务后配单据号规则的自愈点：更新模型时按业务规则补种缺失的 bill_no 字段行
            sort = appendBillNoField(dto.getId(), dto.getModelType(), bizModelService.getBusinessById(dto.getBusinessId()), existingKeys, fields, sort);
        }
        appendTemplateFields(dto.getId(), dto.getTableTypes(), existingKeys, fields, sort);
        if (!fields.isEmpty()) {
            db.insertable(fields).executeRows();
        }
    
    }

    /**
         * 补种模型缺失的无条件内置字段行与业务单据号规则要求的 bill_no 字段行并修正存量版本字段行类型（幂等），供更新模型与同步到数据库调用：
         * 自建模型的物理建列口径跟随字段行存在，先有字段行、后建物理列，补种据此自愈；
         * sysTable 平台表模型与数据库视图模型跳过补种——字段行以物理结构为唯一来源（导入对账/视图同步对账/「从表结构刷新配置」），
         * 套用自愈逻辑会凭空造出无对应物理列的字段行（如给无 deleted 列的导入表补出 deleted），随即使读过滤/写入报列不存在
         *
         * @param model 数据模型实体
         */
    void appendMissingBuiltinFields(SysBizDataModelEntity model) {

        //外部只读模型不建物理表，跳过字段补种
        if (BizQueryConstants.STORAGE_EXTERNAL.equals(model.getStorageType())) {
            return;
        }
        var existing = db.queryable(SysBizDataModelFieldEntity.class)
                .where(field -> field.modelId().eq(model.getId()))
                .toList();
        var existingKeys = new HashSet<String>();
        existing.forEach(field -> existingKeys.add(field.getFieldKey()));
        int sort = existing.stream().mapToInt(field -> field.getSort() == null ? 0 : field.getSort()).max().orElse(0);
        var fields = new ArrayList<SysBizDataModelFieldEntity>();
        if (!Boolean.TRUE.equals(model.getSysTable()) && !BizDesignSupport.isDbView(model)) {
            sort = appendBuiltinTypeFields(model.getId(), model.getModelType(), existingKeys, fields, sort);
            //业务后配单据号规则的自愈点：同步数据库前补种缺失的 bill_no 字段行，与本次补列同一次操作生效
            appendBillNoField(model.getId(), model.getModelType(), bizModelService.getBusinessById(model.getBusinessId()), existingKeys, fields, sort);
        }
        if (!fields.isEmpty()) {
            db.insertable(fields).executeRows();
        }
        //存量版本字段行类型修正（幂等）：VERSION 模板此前按 INTEGER 播种，物理列实为 bigint，类型须与实际列一致
        existing.stream()
                .filter(field -> "version".equals(field.getFieldKey()))
                .filter(field -> !"ID".equals(field.getType()))
                .forEach(field -> {
                    field.setType("ID");
                    db.updatable(field).executeRows();
                });
    
    }

    /**
         * 按模型类型播种无条件内置字段行（与 BizDataService.tableColumns 的无条件物理列一一对应），
         * fieldKey 已存在的不重复创建
         *
         * @param modelId      数据模型ID
         * @param modelType    模型类型（主表/子表）
         * @param existingKeys 模型下已存在的 fieldKey 集合（本方法会向其登记新建的 fieldKey）
         * @param fields       待插入字段实体的收集列表
         * @param sort         起始排序号
         * @return 末尾排序号，调用方据此继续递增
         */
    int appendBuiltinTypeFields(Long modelId, String modelType, Set<String> existingKeys, List<SysBizDataModelFieldEntity> fields, int sort) {

        for (FieldTemplate tpl : MODEL_TYPE_BUILTIN_FIELDS.getOrDefault(modelType, List.of())) {
            if (existingKeys.contains(tpl.fieldKey())) {
                continue;
            }
            existingKeys.add(tpl.fieldKey());
            fields.add(buildField(modelId, tpl.name(), tpl.fieldKey(), tpl.type(), tpl.length(), tpl.required(), tpl.builtIn(), ++sort));
        }
        return sort;
    
    }

    /**
         * 主表模型按业务单据号规则补种 bill_no 字段行（幂等）：业务配置了单据号规则且字段行不存在时创建。
         * 单据号物理列由该字段行推导（BizDataService.tableColumns 按行建列），单据号生成亦以字段行存在为前提，
         * 未配置规则的业务不播种，避免无单据号需求的模型带上无用列
         *
         * @param modelId      数据模型ID
         * @param modelType    模型类型（仅主表播种）
         * @param business     所属业务（单据号规则来源，可为空）
         * @param existingKeys 模型下已存在的 fieldKey 集合（本方法会向其登记新建的 fieldKey）
         * @param fields       待插入字段实体的收集列表
         * @param sort         起始排序号
         * @return 末尾排序号，调用方据此继续递增
         */
    int appendBillNoField(Long modelId, String modelType, SysBusinessDTO business, Set<String> existingKeys, List<SysBizDataModelFieldEntity> fields, int sort) {

        if (!MODEL_TYPE_MAIN.equals(modelType) || business == null
                || business.getBillNoRule() == null || business.getBillNoRule().isEmpty()
                || existingKeys.contains("bill_no")) {
            return sort;
        }
        existingKeys.add("bill_no");
        fields.add(buildField(modelId, "单据号", "bill_no", "BILL_NO", null, true, true, ++sort));
        return sort;
    
    }

    /**
         * 按表类型模板追加内置字段（fieldKey 已存在的不重复创建）
         */
    void appendTemplateFields(Long modelId, List<String> tableTypes, Set<String> existingKeys, List<SysBizDataModelFieldEntity> fields, int sort) {

        if (tableTypes == null) {
            return;
        }
        for (String tableType : tableTypes) {
            for (FieldTemplate tpl : TABLE_TYPE_FIELDS.getOrDefault(tableType, List.of())) {
                if (existingKeys.contains(tpl.fieldKey())) {
                    continue;
                }
                existingKeys.add(tpl.fieldKey());
                fields.add(buildField(modelId, tpl.name(), tpl.fieldKey(), tpl.type(), tpl.length(), tpl.required(), tpl.builtIn(), ++sort));
            }
        }
    
    }

    /**
         * 构造字段实体
         */
    SysBizDataModelFieldEntity buildField(Long modelId, String name, String fieldKey, String type, Integer length, boolean required, boolean builtIn, int sort) {

        var field = new SysBizDataModelFieldEntity();
        field.setModelId(modelId);
        field.setName(name);
        field.setFieldKey(fieldKey);
        field.setType(type);
        field.setLength(length);
        field.setRequired(required);
        field.setBuiltIn(builtIn);
        field.setSort(sort);
        return field;
    
    }

    /**
         * 填充字段列表的平台加密列运行期标记：命中列（物理表模型按实体白名单、视图模型按配置态直通映射）
         * 回填平台读写口径（AES/TOKEN 枚举名），供前端提示与加密选项收窄。
         * 仅响应字段、不落库；值每次查询按当前白名单/视图配置重算，不接受请求入参
         *
         * @param modelId 模型ID
         * @param dtos    字段列表（原地填充）
         */
    void applyPlatformEncryptTypes(Long modelId, List<SysBizDataModelFieldDTO> dtos) {

        if (dtos.isEmpty()) {
            return;
        }
        var model = queryById(modelId);
        if (model == null) {
            return;
        }
        var dbView = BizDesignSupport.isDbView(model);
        var viewEncrypted = dbView ? dbViewModelService.viewPlatformEncryptedColumns(model)
                : Map.<String, DynamicTableFacade.PlatformEncryptedColumn>of();
        for (var dto : dtos) {
            var platformColumn = dbView
                    ? viewEncrypted.get(dto.getFieldKey().toLowerCase())
                    : platformEncryptedColumnRegistry.platformEncryptedColumn(model.getCode(), dto.getFieldKey());
            if (platformColumn != null) {
                dto.setPlatformEncryptType(platformColumn.encryptType().name());
            }
        }
    
    }

    List<SysBizDataModelFieldDTO> getModelFieldListForForm(@NotNull(message = "模型ID不能为空") Long modelId) {

        var result = new ArrayList<>(modelService.getModelFieldList(modelId));
        //表单场景追加流程标题虚拟内置字段：可拖拽绑定发起标题，值不落表（真实存储见 sys_flow_instance.title）
        if (result.stream().noneMatch(f -> FLOW_TITLE_FIELD_KEY.equals(f.getFieldKey()))) {
            var maxSort = result.stream()
                    .map(SysBizDataModelFieldDTO::getSort)
                    .filter(Objects::nonNull)
                    .max(Integer::compareTo)
                    .orElse(0);
            result.add(flowTitleField(modelId, maxSort + 1));
        }
        return result;
    
    }

    List<SysBizDataModelFieldDTO> getRefAttrFields(@NotNull(message = "模型ID不能为空") Long modelId) {

        return modelMetaService.refAttrFields(modelId);
    
    }

    void addOrUpdateModelField(@Validated @NotNull(message = "请求参数不能为空") SysBizDataModelFieldDTO dto) {

        modelService.assertModelMutable(dto.getModelId(), "新增或修改模型字段");
        //字段名格式与建表/查询白名单同口径前移校验：放宽到此处之外，中文键能进元数据却建不出列，引用查询对它静默漏报
        AssertUtils.isTrue(FIELD_KEY_PATTERN.matcher(dto.getFieldKey()).matches(),
                "数据库字段名[" + dto.getFieldKey() + "]不合法：需字母开头，仅含字母/数字/下划线，最长50");
        //长度条件必填：TEXT→最大长度；DECIMAL→总长度+小数位数（长度随字段落库并同步到物理表 DDL）
        if (FIELD_TYPE_TEXT.equals(dto.getType())) {
            AssertUtils.isTrue(dto.getLength() != null && dto.getLength() >= 1,
                    "文本类型字段必须指定最大长度");
            tableSyncService.assertTextFieldLength(dto);
        } else if (FIELD_TYPE_DECIMAL.equals(dto.getType())) {
            AssertUtils.isTrue(dto.getLength() != null && dto.getLength() >= 1 && dto.getLength() <= 38,
                    "小数类型字段必须指定总长度（1-38，整数部分+小数部分的位数）");
            AssertUtils.isTrue(dto.getScale() != null && dto.getScale() >= 0 && dto.getScale() <= dto.getLength(),
                    "小数类型字段必须指定小数位数（0-总长度）");
        } else if (isArrayType(dto.getType())) {
            //数组类型物理形态固定（数组(max)→长文本不限长；数组(1000)→STRING(1000)），长度/小数位不可配置
            AssertUtils.isNull(dto.getLength(), "数组类型字段的长度固定，不可配置");
            AssertUtils.isNull(dto.getScale(), "数组类型字段不支持小数位数");
        }
        //字段类型条件必填：CODE→数据字典；OBJECT→数据模型来源；引用其他模块→模块/业务/模型
        if (FIELD_TYPE_CODE.equals(dto.getType())) {
            AssertUtils.notNull(dto.getDictId(), "编码类型字段必须选择数据字典");
        } else if (FIELD_TYPE_OBJECT.equals(dto.getType())) {
            AssertUtils.notNull(dto.getObjectSource(), "对象类型字段必须选择数据模型来源");
            if (OBJECT_SOURCE_OTHER_MODULE.equals(dto.getObjectSource())) {
                AssertUtils.notNull(dto.getRefModuleId(), "引用其他模块时必须选择模块");
                AssertUtils.notNull(dto.getRefBusinessId(), "引用其他模块时必须选择业务");
                AssertUtils.notNull(dto.getRefModelId(), "引用其他模块时必须选择数据模型");
                //引用完整性：引用模型必须存在且属于所选业务，把悬空/错配引用拦在配置期（运行态读路径仅跳过并 warn，兜底防线）
                var refModel = db.queryable(SysBizDataModelEntity.class).whereById(dto.getRefModelId()).firstOrNull();
                AssertUtils.notNull(refModel, "引用的数据模型[" + dto.getRefModelId() + "]不存在");
                AssertUtils.isTrue(dto.getRefBusinessId() != null && dto.getRefBusinessId().equals(refModel.getBusinessId()),
                        "引用的数据模型[" + refModel.getName() + "]不属于所选业务");
            }
        }
        //fieldKey 同模型唯一
        AssertUtils.isFalse(db.queryable(SysBizDataModelFieldEntity.class).where(field -> {
            field.fieldKey().eq(dto.getFieldKey());
            field.modelId().eq(dto.getModelId());
            if (dto.getId() != null) {
                field.id().ne(dto.getId());
            }
        }).any(), "数据库字段名[" + dto.getFieldKey() + "]已存在");
        var model = queryById(dto.getModelId());
        AssertUtils.notNull(model, "数据模型ID[" + dto.getModelId() + "]不存在");
        refScanService.assertFieldRenameUnreferenced(dto);
        //外部只读模型不建物理列：非读时计算字段必须显式映射外部列；LOCAL 模型不落外部列，忽略请求值
        if (BizQueryConstants.STORAGE_EXTERNAL.equals(model.getStorageType())) {
            boolean readTimeCalc = Boolean.TRUE.equals(dto.getCalcEnabled())
                    && BizQueryConstants.CALC_STORAGE_READ_TIME.equalsIgnoreCase(dto.getCalcStorage());
            if (readTimeCalc) {
                dto.setExtColumn(null);
            } else {
                AssertUtils.notEmpty(dto.getExtColumn(), "外部只读模型的字段[" + dto.getFieldKey() + "]必须填写外部列名");
                var extColumn = dto.getExtColumn().trim();
                AssertUtils.isTrue(EXTERNAL_IDENTIFIER_PATTERN.matcher(extColumn).matches(),
                        "外部列名[" + extColumn + "]不合法（需字母开头，仅含字母/数字/下划线/美元符，最长64）");
                dto.setExtColumn(extColumn);
            }
        } else {
            dto.setExtColumn(null);
        }
        //加密方式入参严格校验（仅放行三态名称，防未知值落库造成「以为加密实则未加密」）；null 视为未传
        AssertUtils.isTrue(EncryptType.isKnown(dto.getEncryptType()), "加密方式仅支持 NONE/AES/TOKEN");
        //平台加密列（实体侧 @Encryption 标注的平台自有加密列）：命中时字段级方式只允许与平台策略同源
        //（AES 列只认 AES、TOKEN 列只认 TOKEN），异源方式会让低代码读写与平台自身读写口径分叉
        var platformColumn = dbViewModelService.platformEncryptedColumnOf(model, dto.getFieldKey());
        var platformEncryptType = platformColumn == null ? null : platformColumn.encryptType();
        //加密开启（AES/Token）：仅字符串语义类型开放；内置字段不可开；
        //导入的系统表模型未命中平台加密列时维持拦截（列结构以真实表为准，与平台口径分叉的加密一律拒绝）；
        //数据库视图模型：命中平台加密列的按同源口径放行，未命中列放行由配置者负责（手写态视图列无法自动识别）
        if (EncryptType.from(dto.getEncryptType()) != EncryptType.NONE) {
            AssertUtils.isTrue(ENCRYPTABLE_FIELD_TYPES.contains(dto.getType()),
                    "加密存储仅支持 文本/长文本/编码 类型字段");
            AssertUtils.isFalse(Boolean.TRUE.equals(dto.getBuiltIn()) || BASIC_FIELD_KEYS.contains(dto.getFieldKey()),
                    "内置字段不支持加密存储");
            if (platformEncryptType != null) {
                AssertUtils.isTrue(EncryptType.from(dto.getEncryptType()) == platformEncryptType,
                        "平台加密列[" + dto.getFieldKey() + "]仅支持 " + platformEncryptType.name()
                                + " 加密存储（平台自身以该方式读写，异源方式会导致读写口径分叉）");
            } else if (!BizDesignSupport.isDbView(model)) {
                AssertUtils.isFalse(Boolean.TRUE.equals(model.getSysTable()), "导入的系统表模型字段不支持加密存储");
            }
        }
        //计算配置保存期校验：方式/存储/类型/失败策略/公式安全与变量存在性/引用存在性/脚本已发布/依赖环
        bizCalcService.validateFieldConfig(dto.getModelId(), dto.toEntity());
        if (dto.getId() == null) {//新增
            //系统平台表导入模型：列结构以真实表为准，只允许编辑既有列，禁止配置侧凭空加列
            AssertUtils.isFalse(Boolean.TRUE.equals(model.getSysTable()), "导入的系统表模型不允许新增列");
            AssertUtils.isFalse(BASIC_FIELD_KEYS.contains(dto.getFieldKey()), "内置字段[" + dto.getFieldKey() + "]不可新增");
            //数据库视图模型：列行由「生成/更新视图」按实际视图列对账生成，手动加行会与下次对账漂移
            AssertUtils.isFalse(BizDesignSupport.isDbView(model), "数据库视图模型不允许新增字段行，列由「生成/更新视图」对账维护");
            alignCalcVersion(dto, null);
            if (db.insertable(dto.toEntity()).executeRows() == 0) {
                throw new InsertException();
            }
        } else {//修改
            var dbEntity = db.queryable(SysBizDataModelFieldEntity.class).whereById(dto.getId()).firstOrNull();
            AssertUtils.isTrue(dbEntity != null, "ID[" + dto.getId() + "]不存在");
            alignCalcVersion(dto, dbEntity);
            var builtin = Boolean.TRUE.equals(dbEntity.getBuiltIn()) || BASIC_FIELD_KEYS.contains(dbEntity.getFieldKey());
            if (BizDesignSupport.isDbView(model)) {
                //数据库视图模型：结构属性由「生成/更新视图」对账维护，仅名称/描述开放编辑；ID↔OBJECT 互转沿用内置口径放行
                assertDbViewLockedProps(dto, dbEntity);
            } else if (builtin) {
                //内置字段只放开展示/约束类属性，结构属性（尤其 fieldKey/type）锁定，不一致的集中报出
                assertBuiltinLockedProps(dto, dbEntity);
            } else if (!dto.getFieldKey().equals(dbEntity.getFieldKey())) {
                //改数据库字段名会让已配置的索引指向不存在的列，同步时必然失败，因此要求先调整索引配置
                dbViewModelService.assertFieldNotIndexed(model, dbEntity.getFieldKey(), "修改字段名");
            }
            if (platformEncryptType != null && EncryptType.from(dto.getEncryptType()) == platformEncryptType) {
                //平台加密列保存：字段行 length 归一为明文口径（物理列是密文长），避免同步比对按明文长放大后期望物理长恒报差异
                dbViewModelService.alignEncryptLength(model, dto, platformColumn);
            }
            if (db.updatable(dto.toEntity()).executeRows() == 0) {
                throw new UpdateException();
            }
        }
        //不自动补列：物理表变更由管理员点击「同步到数据库」触发（删除字段仅删元数据，物理列始终不动）
    
    }

    /**
         * 对齐计算规则版本号：配置内容有变化时 +1，未变化沿用库中版本，新增时从 1 开始。
         *
         * <p>版本号参与写库幂等摘要（recordId + 入参摘要 + calcVer）：配置改了但版本没变，
         * 相同入参会命中幂等而复用旧结果，计算值会一直停在改配置之前。
         * 版本号由服务端计算，前端传值一律忽略。</p>
         *
         * @param dto 前端提交的字段属性（本方法回写归一后的 calcConfig）
         * @param old 库中现有字段行（新增时为 null）
         */
    void alignCalcVersion(SysBizDataModelFieldDTO dto, @Nullable SysBizDataModelFieldEntity old) {

        if (!Boolean.TRUE.equals(dto.getCalcEnabled())) {
            return;
        }
        var config = BizDesignSupport.parseCalcConfig(dto.getCalcConfig());
        config.setCalcVer(null);
        var oldVer = 0;
        var changed = true;
        if (old != null) {
            var oldConfig = BizDesignSupport.parseCalcConfig(old.getCalcConfig());
            oldVer = oldConfig.getCalcVer() == null ? 0 : oldConfig.getCalcVer();
            oldConfig.setCalcVer(null);
            changed = !Objects.equals(dto.getCalcType(), old.getCalcType())
                    || !Objects.equals(dto.getCalcStorage(), old.getCalcStorage())
                    || !Objects.equals(JsonUtils.serialize(oldConfig), JsonUtils.serialize(config));
        }
        config.setCalcVer(old == null || changed ? oldVer + 1 : Math.max(oldVer, 1));
        dto.setCalcConfig(JsonUtils.serialize(config));
    
    }

    /**
         * 内置字段编辑锁：可修改属性仅限 字段名称/是否必填/默认值/排序/描述/隐藏，
         * 其余属性与库中旧值逐一比对，不一致的属性名集中报出，管理员不必逐个试探才知道哪些可改。
         * 例外：ID 与 OBJECT 物理映射同列（bigint），允许内置字段互相转换；转换伴随引用属性变化，
         * 字段类型/数据模型来源/引用模块/引用业务/引用模型五项一并放行，OBJECT 引用属性的
         * 条件必填由 {@link #addOrUpdateModelField} 通用校验覆盖
         * <p>fieldKey 锁定后「改名需先调索引」的校验对内置字段自然不可达；Boolean 属性经
         * {@code Boolean.TRUE.equals} 归一化后再比，前端不传（null）与 false 等价；
         * 加密方式经 {@link EncryptType#from} 归一化比对，null 与 NONE 等价。</p>
         *
         * @param dto      前端提交的字段属性
         * @param dbEntity 库中现值
         * @throws ArgumentException 存在被锁定且与库中旧值不一致的属性时抛出
         */
    void assertBuiltinLockedProps(SysBizDataModelFieldDTO dto, SysBizDataModelFieldEntity dbEntity) {

        var changed = new ArrayList<String>();
        if (!Objects.equals(dto.getFieldKey(), dbEntity.getFieldKey())) {
            changed.add("数据库字段名");
        }
        boolean idObjectSwap = (FIELD_TYPE_ID.equals(dto.getType()) || FIELD_TYPE_OBJECT.equals(dto.getType()))
                && (FIELD_TYPE_ID.equals(dbEntity.getType()) || FIELD_TYPE_OBJECT.equals(dbEntity.getType()));
        if (!idObjectSwap && !Objects.equals(dto.getType(), dbEntity.getType())) {
            changed.add("字段类型");
        }
        if (!Objects.equals(dto.getLength(), dbEntity.getLength())) {
            changed.add("长度");
        }
        if (!Objects.equals(dto.getScale(), dbEntity.getScale())) {
            changed.add("小数位数");
        }
        if (!Objects.equals(dto.getDictId(), dbEntity.getDictId())) {
            changed.add("数据字典");
        }
        if (!idObjectSwap && !Objects.equals(dto.getObjectSource(), dbEntity.getObjectSource())) {
            changed.add("数据模型来源");
        }
        if (!idObjectSwap && !Objects.equals(dto.getRefModuleId(), dbEntity.getRefModuleId())) {
            changed.add("引用模块");
        }
        if (!idObjectSwap && !Objects.equals(dto.getRefBusinessId(), dbEntity.getRefBusinessId())) {
            changed.add("引用业务");
        }
        if (!idObjectSwap && !Objects.equals(dto.getRefModelId(), dbEntity.getRefModelId())) {
            changed.add("引用模型");
        }
        if (Boolean.TRUE.equals(dto.getDerived()) != Boolean.TRUE.equals(dbEntity.getDerived())) {
            changed.add("是否派生字段");
        }
        if (EncryptType.from(dto.getEncryptType()) != EncryptType.from(dbEntity.getEncryptType())) {
            changed.add("加密方式");
        }
        AssertUtils.isTrue(changed.isEmpty(),
                "内置字段不可修改以下属性：" + String.join("、", changed));
    
    }

    /**
         * 数据库视图模型字段编辑锁：视图列与实际视图结构一一对应，结构属性由「生成/更新视图」对账维护，
         * 配置侧仅开放 字段名称/描述；内置字段行 ID 与 OBJECT 物理映射同列（bigint），互转沿用内置口径放行，
         * 转换伴随引用属性变化一并放行。fieldKey 锁定后「改名需先调索引」的校验对视图字段自然不可达；
         * Boolean 属性经 {@code Boolean.TRUE.equals} 归一化后再比，前端不传（null）与 false 等价；
         * 加密方式不锁定：平台加密列的直通引用已由导入对账播种，未命中列由配置者人工负责。
         *
         * @param dto      前端提交的字段属性
         * @param dbEntity 库中现值
         * @throws ArgumentException 存在被锁定且与库中旧值不一致的属性时抛出
         */
    void assertDbViewLockedProps(SysBizDataModelFieldDTO dto, SysBizDataModelFieldEntity dbEntity) {

        var changed = new ArrayList<String>();
        boolean builtin = Boolean.TRUE.equals(dbEntity.getBuiltIn()) || BASIC_FIELD_KEYS.contains(dbEntity.getFieldKey());
        boolean idObjectSwap = builtin && (FIELD_TYPE_ID.equals(dto.getType()) || FIELD_TYPE_OBJECT.equals(dto.getType()))
                && (FIELD_TYPE_ID.equals(dbEntity.getType()) || FIELD_TYPE_OBJECT.equals(dbEntity.getType()));
        if (!Objects.equals(dto.getFieldKey(), dbEntity.getFieldKey())) {
            changed.add("数据库字段名");
        }
        if (!idObjectSwap && !Objects.equals(dto.getType(), dbEntity.getType())) {
            changed.add("字段类型");
        }
        if (!Objects.equals(dto.getLength(), dbEntity.getLength())) {
            changed.add("长度");
        }
        if (!Objects.equals(dto.getScale(), dbEntity.getScale())) {
            changed.add("小数位数");
        }
        if (!Objects.equals(dto.getDictId(), dbEntity.getDictId())) {
            changed.add("数据字典");
        }
        if (!idObjectSwap && !Objects.equals(dto.getObjectSource(), dbEntity.getObjectSource())) {
            changed.add("数据模型来源");
        }
        if (!idObjectSwap && !Objects.equals(dto.getRefModuleId(), dbEntity.getRefModuleId())) {
            changed.add("引用模块");
        }
        if (!idObjectSwap && !Objects.equals(dto.getRefBusinessId(), dbEntity.getRefBusinessId())) {
            changed.add("引用业务");
        }
        if (!idObjectSwap && !Objects.equals(dto.getRefModelId(), dbEntity.getRefModelId())) {
            changed.add("引用模型");
        }
        if (Boolean.TRUE.equals(dto.getDerived()) != Boolean.TRUE.equals(dbEntity.getDerived())) {
            changed.add("是否派生字段");
        }
        if (Boolean.TRUE.equals(dto.getRequired()) != Boolean.TRUE.equals(dbEntity.getRequired())) {
            changed.add("是否必填");
        }
        if (Boolean.TRUE.equals(dto.getHidden()) != Boolean.TRUE.equals(dbEntity.getHidden())) {
            changed.add("隐藏");
        }
        if (!Objects.equals(dto.getDefaultValue(), dbEntity.getDefaultValue())) {
            changed.add("默认值");
        }
        if (!Objects.equals(dto.getSort(), dbEntity.getSort())) {
            changed.add("排序");
        }
        AssertUtils.isTrue(changed.isEmpty(),
                "数据库视图模型的字段仅可修改字段名称与描述（内置字段 ID/OBJECT 互转除外），不可修改以下属性：" + String.join("、", changed));
    
    }

    void deleteModelField(@NotNull(message = "字段ID不能为空") Long fieldId) {

        var field = db.queryable(SysBizDataModelFieldEntity.class).whereById(fieldId).firstOrNull();
        AssertUtils.notNull(field, "ID[" + fieldId + "]不存在");
        modelService.assertModelMutable(field.getModelId(), "删除字段");
        var model = queryById(field.getModelId());
        AssertUtils.notNull(model, "模型ID[" + field.getModelId() + "]不存在");
        //数据库视图模型：列行由「生成/更新视图」对账维护（消失列自动删行），手动删除会与下次对账漂移
        AssertUtils.isFalse(BizDesignSupport.isDbView(model), "数据库视图模型的字段行由「生成/更新视图」对账维护，不可手动删除");
        //系统平台表模型：列行由「从表结构刷新」对账维护，前端已隐藏入口，此处兜底拦截绕过页面的直调
        AssertUtils.isFalse(Boolean.TRUE.equals(model.getSysTable()),
                "导入的系统平台表模型字段行由「从表结构刷新」对账维护，不可手动删除");
        //删除保护按当前生效口径判定：基础字段与已勾选表类型的模板字段不可删，取消表类型后其模板字段释放删除
        AssertUtils.isFalse(isFieldDeletionProtected(field.getFieldKey(), Boolean.TRUE.equals(field.getBuiltIn()),
                        model.getTableTypes()),
                "字段[" + field.getFieldKey() + "]为基础内置字段或当前勾选表类型的内置字段，不可删除");
        //被索引引用的字段不允许直接删：删掉后索引配置会指向不存在的列，且组合索引少一列语义会静默改变
        dbViewModelService.assertFieldNotIndexed(model, field.getFieldKey(), "删除字段");
        if (db.deletable(SysBizDataModelFieldEntity.class).whereById(fieldId).executeRows() == 0) {
            throw new DeleteException();
        }
    
    }

    List<ModelColumnDTO> getModelColumns(@NotNull(message = "模型ID不能为空") Long modelId) {

        return bizDataService.getModelColumns(modelId);
    
    }
}
