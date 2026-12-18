package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.DeleteException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.VersionUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.*;
import java.util.stream.Collectors;

/**
 * {@code BizDesignService} 拆分协作类：Print 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignPrintService extends BaseService<SysBizDataModelEntity, SysBizDataModelEntityProxy> {

    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IUserService userService;

    List<SysBizPrintTemplateDTO> getPrintTemplateList(Long businessId) {

        if (businessId == null) {
            return db.queryable(SysBizPrintTemplateEntity.class)
                    .where(e -> e.businessId().isNull())
                    .orderBy(e -> e.createTime().desc())
                    .select(SysBizPrintTemplateDTO.class)
                    .toList();
        }
        return db.queryable(SysBizPrintTemplateEntity.class)
                .where(e -> e.businessId().eq(businessId))
                .orderBy(e -> e.createTime().desc())
                .select(SysBizPrintTemplateDTO.class)
                .toList();
    
    }

    SysBizPrintTemplateDTO getPrintTemplate(Long templateId) {

        return db.queryable(SysBizPrintTemplateEntity.class)
                .whereById(templateId)
                .select(SysBizPrintTemplateDTO.class)
                .firstOrNull();
    
    }

    void addOrUpdatePrintTemplate(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateDTO dto) {

        // code 同业务唯一
        var existQuery = db.queryable(SysBizPrintTemplateEntity.class)
                .where(e -> e.code().eq(dto.getCode()));
        if (dto.getBusinessId() != null) {
            existQuery.where(e -> e.businessId().eq(dto.getBusinessId()));
        } else {
            existQuery.where(e -> e.businessId().isNull());
        }
        if (dto.getId() != null) {
            existQuery.where(e -> e.id().ne(dto.getId()));
        }
        AssertUtils.isFalse(existQuery.any(), "模板编码[" + dto.getCode() + "]已存在");

        if (dto.getId() == null) {
            // 新增：创建即 v1 生效
            dto.setVersion(1);
            dto.setMaxVersion(1);
            var entity = dto.toEntity();
            entity.setId(IdUtils.getId());
            if (db.insertable(entity).executeRows() == 0) {
                throw new InsertException();
            }
            insertPrintTemplateVersionRow(entity.getId(), 1, dto.getTemplate(), null);
        } else {
            // 修改：更新元信息；template 非空时同步更新当前生效版本内容与快照（仅改元信息不清空模板内容）
            var dbEntity = db.queryable(SysBizPrintTemplateEntity.class).whereById(dto.getId()).firstOrNull();
            AssertUtils.isTrue(dbEntity != null, "ID[" + dto.getId() + "]不存在");
            boolean contentProvided = dto.getTemplate() != null;
            if (!contentProvided) {
                dto.setTemplate(dbEntity.getTemplate());
            }
            dto.setVersion(dbEntity.getVersion());
            var entity = dto.toEntity();
            entity.setMaxVersion(dbEntity.getMaxVersion());
            if (db.updatable(entity).executeRows() == 0) {
                throw new UpdateException();
            }
            if (contentProvided) {
                updatePrintTemplateVersionRow(dto.getId(), dbEntity.getVersion(), dto.getTemplate(), null);
            }
        }
    
    }

    void deletePrintTemplate(@NotNull(message = "模板ID不能为空") Long templateId) {

        var template = db.queryable(SysBizPrintTemplateEntity.class).whereById(templateId).firstOrNull();
        AssertUtils.isTrue(template != null, "ID[" + templateId + "]不存在");
        // 检查是否有绑定关系
        boolean hasRef = db.queryable(SysBizPrintTemplateRefEntity.class)
                .where(r -> r.templateId().eq(templateId))
                .where(r -> r.enable().eq(true))
                .any();
        AssertUtils.isFalse(hasRef, "模板已被绑定，无法删除");
        // 删除版本行
        db.deletable(SysBizPrintTemplateVersionEntity.class)
                .where(v -> v.templateId().eq(templateId))
                .executeRows();
        // 删除模板
        if (db.deletable(SysBizPrintTemplateEntity.class).whereById(templateId).executeRows() == 0) {
            throw new DeleteException();
        }
    
    }

    void savePrintTemplateAsNewVersion(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateDTO dto) {

        AssertUtils.notNull(dto.getId(), "模板ID不能为空");
        var template = db.queryable(SysBizPrintTemplateEntity.class).whereById(dto.getId()).firstOrNull();
        AssertUtils.isTrue(template != null, "模板不存在");
        int baseVersion = template.getMaxVersion() == null
                ? (template.getVersion() == null ? 0 : template.getVersion())
                : template.getMaxVersion();
        int newVersion = baseVersion + 1;
        // 更新主表
        db.updatable(SysBizPrintTemplateEntity.class)
                .setColumns(t -> {
                    t.version().set(newVersion);
                    t.maxVersion().set(newVersion);
                    t.template().set(dto.getTemplate());
                })
                .where(t -> t.id().eq(dto.getId()))
                .executeRows();
        // 插入版本行
        insertPrintTemplateVersionRow(dto.getId(), newVersion, dto.getTemplate(), dto.getVersionDescription());
    
    }

    void restorePrintTemplateVersion(@NotNull(message = "模板ID不能为空") Long templateId,
                                            @NotNull(message = "版本号不能为空") Integer version) {

        var template = db.queryable(SysBizPrintTemplateEntity.class).whereById(templateId).firstOrNull();
        AssertUtils.isTrue(template != null, "模板不存在");
        var versionEntity = db.queryable(SysBizPrintTemplateVersionEntity.class)
                .where(v -> v.templateId().eq(templateId))
                .where(v -> v.version().eq(version))
                .firstOrNull();
        AssertUtils.isTrue(versionEntity != null, "版本[" + version + "]不存在");
        // 更新主表版本号和模板内容
        db.updatable(SysBizPrintTemplateEntity.class)
                .setColumns(t -> {
                    t.version().set(version);
                    t.template().set(versionEntity.getTemplate());
                })
                .where(t -> t.id().eq(templateId))
                .executeRows();
    
    }

    void deletePrintTemplateVersion(@NotNull(message = "模板ID不能为空") Long templateId,
                                           @NotNull(message = "版本号不能为空") Integer version) {

        var template = db.queryable(SysBizPrintTemplateEntity.class).whereById(templateId).firstOrNull();
        AssertUtils.isTrue(template != null, "模板不存在");
        AssertUtils.isFalse(template.getVersion().equals(version), "不能删除当前生效版本");
        // 检查是否有绑定引用该版本
        boolean hasRef = db.queryable(SysBizPrintTemplateRefEntity.class)
                .where(r -> r.templateId().eq(templateId))
                .any();
        if (hasRef) {
            // 有绑定时记录警告日志
            log.warn("模板[{}]存在绑定关系，删除版本[{}]需谨慎", templateId, version);
        }
        db.deletable(SysBizPrintTemplateVersionEntity.class)
                .where(v -> v.templateId().eq(templateId))
                .where(v -> v.version().eq(version))
                .executeRows();
    
    }

    VersionListDTO<SysBizPrintTemplateVersionDTO> getPrintTemplateVersions(BizPrintTemplateVersionPageQuery query) {

        var template = db.queryable(SysBizPrintTemplateEntity.class).whereById(query.getTemplateId()).firstOrNull();
        AssertUtils.isTrue(template != null, "打印模板不存在");
        var page = db.queryable(SysBizPrintTemplateVersionEntity.class)
                .where(v -> v.templateId().eq(query.getTemplateId()))
                .orderBy(v -> v.version().desc())
                .select(SysBizPrintTemplateVersionDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
        var result = new VersionListDTO<SysBizPrintTemplateVersionDTO>();
        result.setCurrentVersion(template.getVersion() == null ? 0 : template.getVersion());
        result.setLatestVersion(VersionUtils.latestVersion(template.getVersion(), template.getMaxVersion()));
        var rows = page.getData();
        fillPrintTemplateVersionCreatorNames(rows);
        result.setList(rows);
        result.setTotal(page.getTotal());
        result.setPageNum((long) query.getPageNum());
        result.setPageSize((long) query.getPageSize());
        return result;
    
    }

    /**
         * 回填打印模板版本行发布人姓名
         *
         * @param rows 版本行
         */
    void fillPrintTemplateVersionCreatorNames(List<SysBizPrintTemplateVersionDTO> rows) {

        var ids = rows.stream().map(SysBizPrintTemplateVersionDTO::getCreateBy)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var nameById = userService.getByIds(ids, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, _) -> a));
        rows.forEach(row -> row.setCreateByName(nameById.get(row.getCreateBy())));
    
    }

    String getPrintTemplateByCode(Long businessId, String code, Integer version) {

        var query = db.queryable(SysBizPrintTemplateEntity.class)
                .where(e -> e.code().eq(code))
                .where(e -> e.enable().eq(true));
        if (businessId != null) {
            query.where(e -> e.businessId().eq(businessId));
        } else {
            query.where(e -> e.businessId().isNull());
        }
        var template = query.firstOrNull();
        if (template == null) {
            return null;
        }
        if (version == null || version == 0) {
            // 取当前生效版本
            return template.getTemplate();
        }
        // 取指定版本
        var versionEntity = db.queryable(SysBizPrintTemplateVersionEntity.class)
                .where(v -> v.templateId().eq(template.getId()))
                .where(v -> v.version().eq(version))
                .firstOrNull();
        return versionEntity != null ? versionEntity.getTemplate() : null;
    
    }

    void bindPrintTemplate(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateRefDTO dto) {

        // 检查模板是否存在
        var template = db.queryable(SysBizPrintTemplateEntity.class).whereById(dto.getTemplateId()).firstOrNull();
        AssertUtils.isTrue(template != null, "打印模板不存在");
        // 检查是否已存在相同绑定
        var existRef = db.queryable(SysBizPrintTemplateRefEntity.class)
                .where(r -> r.templateId().eq(dto.getTemplateId()))
                .where(r -> r.refType().eq(dto.getRefType()))
                .where(r -> r.refId().eq(dto.getRefId()))
                .firstOrNull();
        if (existRef != null) {
            // 更新
            db.updatable(SysBizPrintTemplateRefEntity.class)
                    .setColumns(r -> {
                        r.enable().set(dto.getEnable());
                        r.context().set(dto.getContext());
                    })
                    .where(r -> r.id().eq(existRef.getId()))
                    .executeRows();
        } else {
            // 新增
            var entity = dto.toEntity();
            entity.setId(IdUtils.getId());
            if (db.insertable(entity).executeRows() == 0) {
                throw new InsertException();
            }
        }
    
    }

    void unbindPrintTemplate(@NotNull(message = "绑定关系ID不能为空") Long refId) {

        if (db.deletable(SysBizPrintTemplateRefEntity.class).whereById(refId).executeRows() == 0) {
            throw new DeleteException();
        }
    
    }

    List<SysBizPrintTemplateRefDTO> getPrintTemplateRefs(Long templateId) {

        AssertUtils.notNull(templateId, "打印模板ID不能为空");
        return db.queryable(SysBizPrintTemplateRefEntity.class)
                .where(r -> r.templateId().eq(templateId))
                .orderBy(r -> r.refType().asc())
                .orderBy(r -> r.id().asc())
                .select(SysBizPrintTemplateRefDTO.class)
                .toList();
    
    }

    List<SysBizPrintTemplateDTO> getBoundPrintTemplates(String refType, String refId) {

        var refList = db.queryable(SysBizPrintTemplateRefEntity.class)
                .where(r -> r.refType().eq(refType))
                .where(r -> r.refId().eq(refId))
                .where(r -> r.enable().eq(true))
                .toList();
        if (refList.isEmpty()) {
            return Collections.emptyList();
        }
        var templateIds = refList.stream().map(SysBizPrintTemplateRefEntity::getTemplateId).collect(Collectors.toList());
        return db.queryable(SysBizPrintTemplateEntity.class)
                .where(t -> t.id().in(templateIds))
                .where(t -> t.enable().eq(true))
                .select(SysBizPrintTemplateDTO.class)
                .toList();
    
    }

    BizPrintRenderDataDTO renderPrintData(Long templateId, Long dataId) {

        AssertUtils.notNull(templateId, "打印模板ID不能为空");
        AssertUtils.notNull(dataId, "数据ID不能为空");
        var template = db.queryable(SysBizPrintTemplateEntity.class).whereById(templateId).firstOrNull();
        AssertUtils.isTrue(template != null, "打印模板不存在");
        AssertUtils.isTrue(template.getModelId() != null, "打印模板未关联数据模型，无法组装渲染数据");
        // 复用详情读取：主表行 + 以子模型 code 为键嵌入的子表明细
        var row = bizDataService.getDetail(template.getModelId(), dataId);
        var dto = new BizPrintRenderDataDTO();
        dto.setTemplateId(templateId);
        dto.setTemplate(template.getTemplate());
        dto.setModelId(template.getModelId());
        dto.setData(row);
        dto.setSubModelCodes(bizDataService.getSubModelKeys(template.getModelId()));
        dto.setPaperSize(template.getPaperSize());
        dto.setOrientation(template.getOrientation());
        dto.setMargins(template.getMargins());
        return dto;
    
    }

    /**
         * 插入打印模板版本行
         */
    void insertPrintTemplateVersionRow(Long templateId, int version, String template, String description) {

        var versionEntity = new SysBizPrintTemplateVersionEntity();
        versionEntity.setId(IdUtils.getId());
        versionEntity.setTemplateId(templateId);
        versionEntity.setVersion(version);
        versionEntity.setTemplate(template);
        versionEntity.setDescription(description);
        if (db.insertable(versionEntity).executeRows() == 0) {
            throw new InsertException();
        }
    
    }

    /**
         * 更新打印模板版本行
         */
    void updatePrintTemplateVersionRow(Long templateId, int version, String template, String description) {

        if (template == null) {
            return;
        }
        db.updatable(SysBizPrintTemplateVersionEntity.class)
                .setColumns(v -> {
                    v.template().set(template);
                    // 未提供版本说明时保留原说明（仅更新内容不清空说明）
                    if (description != null) {
                        v.description().set(description);
                    }
                })
                .where(v -> v.templateId().eq(templateId))
                .where(v -> v.version().eq(version))
                .executeRows();
    
    }
}
