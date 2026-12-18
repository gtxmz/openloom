package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.kernel.dynamicTable.LengthUnit;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.service.impl.bizData.FieldEncryptor;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;

import java.util.*;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;

/**
 * {@code BizDesignService} 拆分协作类：TableSync 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignTableSyncService extends BaseService<SysBizDataModelEntity, SysBizDataModelEntityProxy> {

    @Inject
    private BizDesignDbViewModelService dbViewModelService;
    @Inject
    private BizDesignFieldService fieldService;
    @Inject
    private BizDesignModelService modelService;
    @Inject
    private IBizDataService bizDataService;

    List<ViewSourceColumnDTO> listTableColumns(String tableName) {

        var name = tableName == null ? "" : tableName.trim();
        AssertUtils.isTrue(FIELD_KEY_PATTERN.matcher(name).matches(), "表名不合法（字母开头，仅字母/数字/下划线，最长50）");
        var columns = DynamicTableFacade.importColumns(name);
        AssertUtils.isTrue(!columns.isEmpty(), "表[" + name + "]不存在或没有可读的列");
        var dialect = DynamicTableFacade.currentDialect();
        var list = new ArrayList<ViewSourceColumnDTO>();
        for (var column : columns) {
            var dto = new ViewSourceColumnDTO();
            dto.setColumn(column.name());
            dto.setLabel(StringUtils.isNotEmpty(column.remarks()) ? BizDesignSupport.truncated(column.remarks(), 50) : column.name());
            var mapping = PhysicalTypeMapper.map(dialect, column.typeName(), column.size(), column.scale());
            if (mapping != null) {
                dto.setType(PhysicalTypeMapper.businessType(mapping.kind(), mapping.length()));
                dto.setLength(mapping.length());
                dto.setScale(mapping.scale());
            }
            list.add(dto);
        }
        return list;
    
    }

    DialectIndexCapabilityDTO getIndexCapability() {

        var dto = new DialectIndexCapabilityDTO();
        var dialect = DynamicTableFacade.currentDialectOrNull();
        if (dialect == null) {
            dto.setDialectName("未识别");
            dto.setIndexSupported(true);
            dto.setMetadataQueryable(false);
            dto.setDdlTimeEnforced(false);
            dto.setNote("无法识别默认数据源的数据库类型，索引可行性回落通用规则：长文本列不可建索引、字符串列长度上限768个字符，不做键长字节数判定");
            return dto;
        }
        var capability = dialect.indexCapability();
        dto.setDialect(dialect.name());
        dto.setDialectName(dialect.displayName());
        dto.setIndexSupported(capability.indexSupported());
        dto.setMetadataQueryable(capability.metadataQueryable());
        //MAX_VALUE 表示「该方言不做长度判定」、0 表示本就不支持建索引，两者下发 null 免得前端显示无意义的数字
        var maxBytes = capability.maxIndexKeyBytes();
        dto.setMaxIndexKeyBytes(maxBytes > 0 && maxBytes < Integer.MAX_VALUE ? maxBytes : null);
        dto.setDdlTimeEnforced(capability.ddlTimeEnforced());
        dto.setBytesPerChar(capability.bytesPerChar());
        dto.setNote(capability.note());
        return dto;
    
    }

    DialectTextFieldLimitDTO getTextFieldLimit() {

        var dto = new DialectTextFieldLimitDTO();
        var dialect = DynamicTableFacade.currentDialectOrNull();
        if (dialect == null) {
            dto.setDialectName("未识别");
            dto.setNote("无法识别默认数据源的数据库类型，文本字段长度不做上限校验");
            return dto;
        }
        var limit = dialect.varcharLimit();
        dto.setDialect(dialect.name());
        dto.setDialectName(dialect.displayName());
        dto.setMaxLength(limit.maxLength());
        dto.setUnit(limit.unit() == null ? null : limit.unit().name());
        dto.setNote(limit.note());
        return dto;
    
    }

    /**
         * 校验文本字段长度不超过当前数据源的单列上限：按加密膨胀后的物理长度判定，
         * 任何加密方式超长都拦在配置期（物理列被静默降级为长文本会让配置者以为长度已生效）
         *
         * @param dto 字段属性（length 为用户填写的明文长度，调用方已保证非空且不小于1）
         */
    void assertTextFieldLength(SysBizDataModelFieldDTO dto) {

        var dialect = DynamicTableFacade.currentDialectOrNull();
        if (dialect == null) {
            //方言识别失败不阻断保存：上限判定是提示性质，与索引能力查询同口径 fail-open
            return;
        }
        var limit = dialect.varcharLimit();
        if (limit.maxLength() == null) {
            return;
        }
        var encryptType = EncryptType.from(dto.getEncryptType());
        var physicalLength = FieldEncryptor.columnLength(dto.getLength(), encryptType);
        if (!limit.exceeds(physicalLength)) {
            return;
        }
        var unitName = limit.unit() == LengthUnit.BYTE ? "字节" : "字符";
        var encryptNote = encryptType == EncryptType.NONE ? "" : "（已按加密膨胀换算）";
        throw new ArgumentException("文本字段[" + dto.getName() + "]的长度" + dto.getLength()
                + "超出当前数据库（" + dialect.displayName() + "）允许的最大文本长度" + limit.maxLength()
                + unitName + encryptNote + "，请缩短长度，或改用「长文本」类型");
    
    }

    void saveModelIndexes(@NotNull(message = "模型ID不能为空") Long modelId, List<ModelIndex> indexes) {

        var model = queryById(modelId);
        AssertUtils.isTrue(model != null, "ID[" + modelId + "]不存在");
        modelService.assertBusinessMutable(model.getBusinessId(), "配置模型索引");
        //视图不可建索引：索引随表结构定义，数据库视图没有可变更的物理结构
        AssertUtils.isFalse(BizDesignSupport.isDbView(model), "数据库视图模型[" + model.getName() + "]不支持配置索引");
        //整行更新：与 addOrUpdateDataModel 共用同一把模型编辑锁，不会与并发的模型编辑互相覆盖
        model.setIndexes(dbViewModelService.normalizeIndexes(model, indexes));
        if (updatable(model).executeRows() == 0) {
            throw new UpdateException();
        }
    
    }

    ModelSyncResultDTO syncDataModelTable(@NotNull(message = "模型ID不能为空") Long modelId) {

        var model = queryById(modelId);
        AssertUtils.isTrue(model != null, "ID[" + modelId + "]不存在");
        modelService.assertBusinessMutable(model.getBusinessId(), "同步数据模型到数据库");
        //导入自系统平台表的模型表结构只读：禁止配置反向同步，唯一变更途径为「从表结构刷新配置」（数据库→配置）
        AssertUtils.isFalse(Boolean.TRUE.equals(model.getSysTable()),
                "系统平台表[" + model.getCode() + "]只读，不允许通过配置同步表结构（可使用「从表结构刷新配置」同步数据模型字段）");
        if (BizDesignSupport.isDbView(model)) {
            //视图同步走视图分支：建/替换视图并按实际视图列对账字段行，绝不进建表/补列路径
            return dbViewModelService.syncDbView(model);
        }
        //同步前补齐/修正无条件内置字段行（幂等）：字段配置与实际表列对齐，存量模型点一次同步即补齐
        fieldService.appendMissingBuiltinFields(model);
        return bizDataService.syncTable(modelId);
    
    }

    List<ModelSyncStateDTO> getModelSyncState(@NotNull(message = "模型ID不能为空") List<Long> modelIds) {

        if (ListUtils.isEmpty(modelIds)) {
            return List.of();
        }
        var states = new ArrayList<ModelSyncStateDTO>();
        for (var model : query(m -> m.id().in(modelIds)).toList()) {
            var state = new ModelSyncStateDTO();
            state.setModelId(model.getId());
            state.setTableName(model.getCode());
            //needSync=false 时表必已存在且无列差异，tableExists 免查直接置 true，批量接口少一半目录查询
            state.setNeedSync(bizDataService.isModelTableOutdated(model.getId()));
            //视图模型的物理对象是视图：needSync 时按视图存在性判定，避免把已生成的视图误报成「表未创建」
            state.setTableExists(!state.isNeedSync()
                    || (BizDesignSupport.isDbView(model) ? DynamicTableFacade.viewExists(model.getCode())
                    : bizDataService.physicalTableExists(model.getCode())));
            states.add(state);
        }
        return states;
    
    }

    ModelStructureDiffDTO getModelStructureDiff(@NotNull(message = "模型ID不能为空") Long modelId) {

        return bizDataService.structureDiff(modelId);
    
    }
}
