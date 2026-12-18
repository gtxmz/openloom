package com.openloom.core.service.impl.bizModule;

import com.openloom.common.exception.DeleteException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateEntity;
import com.openloom.core.domain.bizDesign.SysBizScriptEntity;
import com.openloom.core.domain.bizDesign.SysBizViewEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.bizModule.SysBizModuleDTO;
import com.openloom.core.domain.bizModule.SysBizModuleEntity;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.bizModule.proxy.SysBizModuleEntityProxy;
import com.openloom.core.domain.bizQuery.SysBizQueryPlanEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryScriptEntity;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.role.RoleBizPermNodeDTO;
import com.openloom.core.domain.role.SysRoleBizPermEntity;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.impl.dypage.DynamicPageRefScanner;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@Valid
@Slf4j
public class BizModelService extends BaseService<SysBizModuleEntity, SysBizModuleEntityProxy> implements IBizModelService, TableSyncProvider, ISeedImportService {
    @Inject
    private DynamicPageRefScanner dynamicPageRefScanner;
    @Inject
    private ICacheService cacheService;

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysBizModuleEntity.class, SysBusinessEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) SeedImportSupport.insertBatch(db, rows);
        var tag = entityType == SysBizModuleEntity.class ? CacheKey.BIZ_MODEL_TAG : CacheKey.BUSINESS_TAG;
        afterTranCommit(() -> OpenloomCacheExecutor.remove(cacheService, null, tag));
        return inserted;
    }

    @Override
    @CacheRemove(tags = CacheKey.BIZ_MODEL_TAG)
    @Lock(value = LockKey.BIZ_MODEL_EDIT, name = "业务模块")
    public void addOrUpdateModel(@Validated @NotNull(message = "请求参数不能为空") SysBizModuleDTO dto) {
        var entity = dto.toEntity();
        if (dto.getId() == null) {//新增
            AssertUtils.isFalse(query(bizModel -> bizModel.name().eq(dto.getName())).any(), "模块名[" + dto.getName() + "]已存在");
            if (dto.getSystem() == null) {
                dto.setSystem(false);
            }
            AssertUtils.isFalse(Boolean.TRUE.equals(dto.getSystem()), "不允许创建系统模块，系统模块仅能由初始化SQL产生");
            //entity在dto修改之前已生成，需显式同步，确保system字段入库不为null
            entity.setSystem(dto.getSystem());
            if (insert(entity) == 0) {
                throw new InsertException();
            }
        } else {//修改
            AssertUtils.isFalse(query(bizModel -> {
                bizModel.name().eq(dto.getName());
                bizModel.id().ne(dto.getId());
            }).any(), "模块名[" + dto.getName() + "]已存在");
            var dbEntity = query(bizModel -> bizModel.id().eq(dto.getId())).firstOrNull();
            AssertUtils.isTrue(dbEntity != null, "模块ID[" + dto.getId() + "]不存在");
            AssertUtils.isFalse(Boolean.TRUE.equals(dbEntity.getSystem()), "系统模块不允许修改");
            AssertUtils.isFalse(Boolean.TRUE.equals(dto.getSystem()), "不允许将模块设置为系统模块");
            if (updatable(dto.toEntity()).setIgnoreColumns(bizModel -> bizModel.system()).executeRows() == 0) {
                throw new UpdateException();
            }
        }
    }

    @Override
    @CacheRemove(tags = CacheKey.BIZ_MODEL_TAG + "," + CacheKey.BUSINESS_TAG)
    @Lock(value = LockKey.BIZ_MODEL_EDIT, name = "业务模块")
    @Transaction
    public void deleteModel(@NotNull(message = "id不能为空") Long id) {
        var module = query(model -> model.id().eq(id)).firstOrNull();
        AssertUtils.isTrue(module != null, "模块ID[" + id + "]不存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(module.getSystem()), "系统模块不允许删除");
        //该模块下存在业务则拒绝删除
        var businessList = db.queryable(SysBusinessEntity.class)
                .where(business -> business.moduleId().eq(id))
                .select(SysBusinessDTO.class)
                .toList();
        AssertUtils.isEmpty(businessList, "该模块下存在业务，不允许删除");
        if (db.deletable(SysBizModuleEntity.class).where(model -> model.id().eq(id)).executeRows() == 0) {
            throw new DeleteException();
        }
    }

    @Override
    @Cache(key = CacheKey.BIZ_MODULE_ALL, seconds = 3600, tags = CacheKey.BIZ_MODEL_TAG)
    public List<SysBizModuleDTO> getModelList() {
        return query().orderBy(model -> model.sort().asc()).orderBy(model -> model.name().asc()).select(SysBizModuleDTO.class).toList();
    }

    @Override
    @Cache(key = CacheKey.BIZ_MODEL + "${id}", seconds = 3600, tags = CacheKey.BIZ_MODEL_TAG)
    public SysBizModuleDTO getModelById(@NotNull(message = "id不能为空") Long id) {
        return query(bizModule -> bizModule.id().eq(id))
                .select(SysBizModuleDTO.class)
                .firstOrNull();
    }

    @Override
    @Lock(LockKey.BUSINESS_EDIT)
    @CacheRemove(tags = CacheKey.BUSINESS_TAG)
    public void addOrUpdateBusiness(@Validated @NotNull(message = "请求参数不能为空") SysBusinessDTO dto) {
        var bizModel = getModelById(dto.getModuleId());
        AssertUtils.isTrue(bizModel != null, "模块ID[" + dto.getModuleId() + "]不存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(bizModel.getSystem()), "模块[" + bizModel.getName() + "]为系统内置模块，其下业务不允许新增或修改");
        //审批通过后入库开关：未传按关闭处理（提交即入库，与历史行为一致）
        if (dto.getFlowCommitOnApprove() == null) {
            dto.setFlowCommitOnApprove(false);
        }
        if (dto.getId() == null) {//新增
            AssertUtils.isFalse(query(business -> business.name().eq(dto.getName())).any(), "业务名[" + dto.getName() + "]已存在");
            db.insertable(dto.toEntity()).executeRows();
        } else {//更新
            var dbEntity = db.queryable(SysBusinessEntity.class).whereById(dto.getId()).firstOrNull();
            AssertUtils.isTrue(dbEntity != null, "ID[" + dto.getId() + "]不存在");
            AssertUtils.isFalse(query(business -> {
                business.name().eq(dto.getName());
                business.id().ne(dto.getId());
            }).any(), "业务名[" + dto.getName() + "]已存在");
            AssertUtils.isTrue(dbEntity.getCrossCompany().equals(dto.getCrossCompany()), "配置[租户/公司隔离]创建后不可修改");
            db.updatable(dto.toEntity()).executeRows();
        }
    }

    @Override
    @Lock(LockKey.BUSINESS_EDIT)
    @CacheRemove(tags = CacheKey.BUSINESS_TAG)
    @Transaction
    public void deleteBusiness(@NotNull(message = "id不能为空") Long id) {
        var business = db.queryable(SysBusinessEntity.class).whereById(id).firstOrNull();
        AssertUtils.isTrue(business != null, "业务ID[" + id + "]不存在");
        var bizModel = getModelById(business.getModuleId());
        AssertUtils.isTrue(bizModel != null, "业务所属模块ID[" + business.getModuleId() + "]不存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(bizModel.getSystem()), "模块[" + bizModel.getName() + "]为系统内置模块，其下业务不允许删除");
        //业务下的配置必须清空后才允许删除：模型/视图/打印模板/脚本/工作流/读取设置/查询脚本逐项统计
        var views = db.queryable(SysBizViewEntity.class)
                .where(v -> v.businessId().eq(id))
                .toList();
        var workflows = db.queryable(SysBizWorkflowEntity.class)
                .where(w -> w.businessId().eq(id))
                .toList();
        var blockers = new ArrayList<String>();
        addBlocker(blockers, "数据模型", db.queryable(SysBizDataModelEntity.class)
                .where(m -> m.businessId().eq(id)).count());
        addBlocker(blockers, "业务视图", views.size());
        addBlocker(blockers, "打印模板", db.queryable(SysBizPrintTemplateEntity.class)
                .where(t -> t.businessId().eq(id)).count());
        addBlocker(blockers, "脚本信息", db.queryable(SysBizScriptEntity.class)
                .where(s -> s.businessId().eq(id)).count());
        addBlocker(blockers, "工作流", workflows.size());
        //读取设置挂在模型上：用含已删除模型的ID清单兜底「模型已删但方案残留」的情况
        var modelIds = db.queryable(SysBizDataModelEntity.class)
                .configure(config -> config.setConfigureArgument(
                        Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysBizDataModelEntity.class))))
                .where(m -> m.businessId().eq(id))
                .select(m -> m.FETCHER.id())
                .toList().stream().map(SysBizDataModelEntity::getId).toList();
        addBlocker(blockers, "读取设置", modelIds.isEmpty() ? 0
                : db.queryable(SysBizQueryPlanEntity.class).where(p -> p.modelId().in(modelIds)).count());
        addBlocker(blockers, "查询脚本", db.queryable(SysBizQueryScriptEntity.class)
                .where(s -> s.businessId().eq(id)).count());
        //在途流程实例（草稿/进行中/已退回）不允许随业务删除：实例与待办会悬挂在已删业务上
        addBlocker(blockers, "在途流程实例", db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.businessId().eq(id))
                .where(i -> i.state().in(FlowConst.INSTANCE_UNFINISHED_STATES))
                .count());
        //动态页面全量扫描：组件绑定该业务，或绑定了该业务的视图/工作流
        var viewCodes = views.stream().map(SysBizViewEntity::getCode)
                .filter(StringUtils::isNotEmpty).collect(Collectors.toSet());
        var workflowIds = workflows.stream().map(SysBizWorkflowEntity::getId).collect(Collectors.toSet());
        var pages = dynamicPageRefScanner.findBusinessReferences(id, viewCodes, workflowIds);
        if (!pages.isEmpty()) {
            blockers.add("被" + String.join("、", pages) + "引用");
        }
        AssertUtils.isTrue(blockers.isEmpty(),
                "业务[" + business.getName() + "]仍存在：" + String.join("；", blockers) + "，请先清理后再删除");
        //角色业务权限随业务一并清理（权限缓存由实体写拦截器统一失效）
        db.deletable(SysRoleBizPermEntity.class).where(perm -> perm.businessId().eq(id)).executeRows();
        if (db.deletable(SysBusinessEntity.class).whereById(id).executeRows() == 0) {
            throw new DeleteException();
        }
    }

    /**
     * 追加「配置项 + 数量」阻断原因（数量为0时不追加）
     *
     * @param blockers 阻断原因清单
     * @param label    配置项名称
     * @param count    存在数量
     */
    private static void addBlocker(List<String> blockers, String label, long count) {
        if (count > 0) {
            blockers.add(label + " " + count + " 个");
        }
    }

    @Override
    @Cache(key = CacheKey.BUSINESS + "${modelId}", seconds = 3600, tags = CacheKey.BUSINESS_TAG)
    public List<SysBusinessDTO> getBusinessByModelId(Long modelId) {
        //modelId为空时返回全部业务（供设计器业务选择器等全量下拉场景）
        if (modelId == null) {
            return db.queryable(SysBusinessEntity.class)
                    .orderBy(business -> business.sort().asc())
                    .select(SysBusinessDTO.class)
                    .toList();
        }
        //仅返回该模块下的业务（模块已无层级）
        return db.queryable(SysBusinessEntity.class)
                .where(business -> business.moduleId().eq(modelId))
                .orderBy(business -> business.sort().asc())
                .select(SysBusinessDTO.class)
                .toList();
    }

    @Override
    @Cache(key = CacheKey.BUSINESS_BY_ID + "${id}", seconds = 3600, tags = CacheKey.BUSINESS_TAG)
    public SysBusinessDTO getBusinessById(@NotNull(message = "id不能为空") Long id) {
        var dto = db.queryable(SysBusinessEntity.class)
                .whereById(id)
                .select(SysBusinessDTO.class)
                .firstOrNull();
        if (dto != null) {
            var module = getModelById(dto.getModuleId());
            dto.setModuleSystem(module != null && Boolean.TRUE.equals(module.getSystem()));
        }
        return dto;
    }

    @Override
    public List<RoleBizPermNodeDTO> getModelBusinessList() {
        var moduleList = query().orderBy(model -> model.sort().asc()).orderBy(model -> model.name().asc()).select(SysBizModuleDTO.class).toList();
        //启用的业务按所属模块分组
        var businessMap = db.queryable(SysBusinessEntity.class)
                .where(business -> business.enable().eq(true))
                .orderBy(business -> business.sort().asc())
                .select(SysBusinessDTO.class).toList()
                .stream().collect(Collectors.groupingBy(SysBusinessDTO::getModuleId));
        return moduleList.stream().map(module -> toBizPermNode(module, businessMap)).toList();
    }

    /**
     * 将模块DTO转换为业务权限节点，并将该模块下启用的业务挂载到节点
     *
     * @param module      模块DTO
     * @param businessMap 业务按所属模块ID分组后的映射
     * @return 业务权限节点
     */
    private RoleBizPermNodeDTO toBizPermNode(SysBizModuleDTO module, Map<Long, List<SysBusinessDTO>> businessMap) {
        var node = new RoleBizPermNodeDTO();
        node.setId(module.getId());
        node.setName(module.getName());
        node.setBusinesses(businessMap.getOrDefault(module.getId(), List.of()).stream()
                .map(business -> {
                    var item = new RoleBizPermNodeDTO.Business();
                    item.setId(business.getId());
                    item.setName(business.getName());
                    return item;
                }).toList());
        return node;
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysBizModuleEntity.class, SysBusinessEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
