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
 * {@code BizDataService} 拆分协作类：FormInit 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataFormInitService {

    @Inject
    private BizDataQueryService queryService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private IBizModelService bizModelService;
    @Inject
    private IFlowQueryService flowQueryService;
    @Inject
    private BizModelMetaService modelMetaService;
    @Inject
    private IPermService permService;
    @Inject
    private EasyEntityQuery db;

    BizStartFormDTO getStartForm(Long businessId, Long workflowId, Long dataId, String device) {

        BizStartFormDTO form = null;
        if (workflowId != null) {
            form = resolveWorkflowStartForm(businessId, workflowId, device);
        }
        //主表模型字段始终返回：运行态物料渲染列表列/搜索/自动表单均依赖模型元数据（bizDesign 接口为 SuperAdmin 门禁，普通用户只能走本接口）
        var mainMeta = modelMetaService.getMainMeta(businessId);
        var mainModel = mainMeta == null ? null : mainMeta.getModel();
        var fields = loadMainModelFields(mainModel);
        if (form == null) {
            AssertUtils.notNull(fields, "业务不存在主表数据模型");
            form = new BizStartFormDTO();
            form.setSource(SOURCE_AUTO);
        }
        form.setModelId(mainModel == null ? null : mainModel.getId());
        form.setFields(fields);
        if (mainModel != null) {
            form.setSubModelKeys(mainMeta.getSubModels().stream().map(SysBizDataModelEntity::getCode).toList());
            form.setRefAttrFields(buildRefAttrFields(mainModel));
        }
        //存储类型随载荷下发：前端据此把外部只读模型渲染为只读区块并隐藏新增/编辑入口
        form.setStorageType(BizDataSchemaSupport.storageTypeOf(mainModel));
        //流程编辑场景（dataId 非空）：返回现有数据行与乐观锁基线，供编辑表单带数渲染与提交 CAS 对齐 detail 形态
        if (dataId != null && mainModel != null) {
            //在途互斥前置到表单加载：存在活跃实例时直接拒绝，避免用户填完表单才在提交时被拦
            if (flowQueryService.hasAliveInstanceByData(mainModel.getId(), dataId)) {
                throw new NotAllowedException("该数据正在流程办理中，无法发起修改流程");
            }
            var row = queryService.readDataRow(mainModel.getId(), dataId);
            if (row == null) {
                throw new BusinessException(404, "数据不存在");
            }
            //流程标题虚拟字段不落表：与详情/任务表单同口径，从该数据最新实例回填标题（无实例不带出）；
            //编辑在途时回退为最近一次审批通过的正式标题，无审批通过历史则不注入
            var instance = flowQueryService.instanceByData(mainModel.getId(), dataId);
            if (instance != null) {
                var title = Boolean.TRUE.equals(instance.getPendingEdit())
                        ? flowQueryService.latestApprovedTitle(mainModel.getId(), dataId)
                        : instance.getTitle();
                if (title != null) {
                    row.put(BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY, title);
                }
            }
            form.setData(row);
            form.setDataVersion(IBizDataService.versionOf(row));
        }
        //发起人字段权限随元数据下发（view/auto 来源统一取已发布定义的开始节点）：发起页据此渲染只读并裁剪提交载荷；
        //同时下发当前用户角色编码，供前端求值规则 when 里的角色条件（登录态缺失时为空=含角色条件的规则不命中）
        if (workflowId != null) {
            var startPerm = resolveStartFieldPerm(businessId, workflowId);
            form.setFieldPerm(startPerm);
            if (startPerm != null) {
                var roleCodes = currentRoleCodes();
                form.setFieldPermRoleCodes(roleCodes);
                form.setFieldPermRoleNames(permService.getRoleNamesByCodes(roleCodes));
            }
        }
        //业务启停状态随元数据返回：前端列表据此置灰新增入口
        var business = bizModelService.getBusinessById(businessId);
        form.setBusinessEnable(business != null && Boolean.TRUE.equals(business.getEnable()));
        form.setBusinessName(business == null ? null : business.getName());
        return form;
    
    }

    /**
         * 构建引用属性字段条目：主表 OBJECT(other_module) 引用模型的非 OBJECT 非 hidden 字段展开为
         * {@code <OBJECT字段fieldKey>$<引用模型字段fieldKey>} 合成键（与 {@link #fillObjectRefs} 回填键一致），
         * 仅供业务列表的列配置展示；绝不能混进 fields——fields 进前端提交白名单，
         * 合成键是运行态回填的只读值，一旦随载荷提交会被写入路径定向拒绝。
         *
         * @param mainModel 主表数据模型
         * @return 引用属性字段条目（name=主字段名/引用字段名 仅展示用，type/dictId 取引用字段）；
         * 无 OBJECT 引用字段或无可展开属性时返回 null
         */
    List<SysBizDataModelFieldDTO> buildRefAttrFields(SysBizDataModelEntity mainModel) {

        //展开规则收敛到 BizModelMetaService（带字段行缓存），导出列候选与保存校验共用同一套口径
        var fields = modelMetaService.refAttrFields(mainModel.getId());
        return fields.isEmpty() ? null : fields;
    
    }

    /**
         * 加载业务主表模型的字段列表
         *
         * @param mainModel 主表数据模型，可为空
         * @return 按 sort 升序的字段列表；主表模型为空时返回 null
         */
    List<SysBizDataModelFieldDTO> loadMainModelFields(SysBizDataModelEntity mainModel) {

        if (mainModel == null) {
            return null;
        }
        var fields = db.queryable(SysBizDataModelFieldEntity.class)
                .where(f -> f.modelId().eq(mainModel.getId()))
                .orderBy(f -> f.sort().asc())
                .select(SysBizDataModelFieldDTO.class)
                .toList();
        //追加流程标题虚拟字段（builtIn，自动表单/列配置自动排除）：发起表单可拖拽绑定，值不落表、发起流程时捕获为实例标题
        if (fields.stream().noneMatch(f -> BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY.equals(f.getFieldKey()))) {
            var maxSort = fields.stream()
                    .map(SysBizDataModelFieldDTO::getSort)
                    .filter(Objects::nonNull)
                    .max(Integer::compareTo)
                    .orElse(0);
            fields.add(BizDesignFieldConstants.flowTitleField(mainModel.getId(), maxSort + 1));
        }
        return fields;
    
    }

    /**
         * 加载业务的主表数据模型
         *
         * @param businessId 业务ID
         * @return 主表数据模型；业务无主表模型时返回 null
         */
    SysBizDataModelEntity getMainModel(Long businessId) {

        var meta = modelMetaService.getMainMeta(businessId);
        return meta == null ? null : meta.getModel();
    
    }

    /**
         * 加载已发布流程定义（工作流当前版本快照）
         *
         * @param businessId 业务ID（限定流程归属）
         * @param workflowId 工作流ID
         * @return 已发布定义；流程不存在/不属于该业务/未发布/定义无法解析时返回 null
         */
    WorkflowDefinition loadPublishedDefinition(Long businessId, Long workflowId) {

        var workflow = bizDesignService.getWorkflowById(workflowId);
        if (workflow == null || !businessId.equals(workflow.getBusinessId()) || workflow.getVersion() == null) {
            return null;
        }
        var version = db.queryable(SysBizWorkflowVersionEntity.class)
                .where(v -> v.workflowId().eq(workflowId))
                .where(v -> v.version().eq(workflow.getVersion()))
                .firstOrNull();
        if (version == null || StringUtils.isEmpty(version.getDefinition())) {
            return null;
        }
        //deserialize 的泛型 T 仅出现在返回值，var 接收会推断为 Object，须显式声明类型
        WorkflowDefinition definition = JsonUtils.deserialize(version.getDefinition(), WorkflowDefinition.class);
        return definition == null || ListUtils.isEmpty(definition.getNodes()) ? null : definition;
    
    }

    /**
         * 从已发布流程定义的开始节点提取发起人字段权限配置
         *
         * @param businessId 业务ID（限定流程归属）
         * @param workflowId 工作流ID
         * @return 字段权限配置；定义不可解析或开始节点未配置时返回 null（未启用=发起人全字段可编辑）
         */
    FlowNodeProps.FieldPerm resolveStartFieldPerm(Long businessId, Long workflowId) {

        var definition = loadPublishedDefinition(businessId, workflowId);
        var start = definition == null ? null : definition.getNodes().stream()
                .filter(n -> "start".equals(n.getType()))
                .findFirst().orElse(null);
        if (start == null || start.getProperties() == null) {
            return null;
        }
        var props = FlowNodeProps.convert(start.getProperties(), FlowNodeProps.Start.class);
        return props == null ? null : props.getFieldPerm();
    
    }

    /**
         * 当前登录用户的角色编码集合（与工作流角色条件同一口径）；无登录上下文（内部调用/匿名访问）时返回空集合（仅按基线求值）
         *
         * @return 角色编码集合（不会为null）
         */
    List<String> currentRoleCodes() {

        var userId = AuthSupport.getLoginId();
        if (userId == null) {
            return List.of();
        }
        var roleCodes = permService.getRoleCodes(userId);
        return roleCodes == null ? List.of() : roleCodes;
    
    }

    /**
         * 解析已发布流程定义：从开始节点取发起表单视图（PC必填；移动端优先 mobileView，为空回落 pcView）
         *
         * @param businessId 业务ID
         * @param workflowId 工作流ID
         * @param device     设备（mobile/pc，可为空按PC处理）
         * @return 视图起始表单；流程不存在/未发布/无法解析时返回 null（回落自动表单）
         * @throws com.openloom.common.exception.BusinessException 开始节点未配置视图时抛出（存量流程补配提示）
         */
    BizStartFormDTO resolveWorkflowStartForm(Long businessId, Long workflowId, String device) {

        var definition = loadPublishedDefinition(businessId, workflowId);
        if (definition == null) {
            return null;
        }
        var start = definition.getNodes().stream()
                .filter(n -> "start".equals(n.getType()))
                .findFirst().orElse(null);
        if (start == null) {
            return null;
        }
        var props = FlowNodeProps.convert(start.getProperties(), FlowNodeProps.Start.class);
        Object viewRef = null;
        if (props != null) {
            //按设备取视图：移动端优先移动视图，为空回落PC视图；PC端及其他情况取PC视图
            if (DEVICE_MOBILE.equals(device) && props.getMobileView() != null) {
                viewRef = props.getMobileView();
            } else if (props.getPcView() != null) {
                viewRef = props.getPcView();
            } else {
                viewRef = props.getMobileView();
            }
        }
        //存量流程未补配开始节点视图：明确报错指引补配，不回落人工节点视图
        AssertUtils.notNull(viewRef, "流程开始节点未配置PC视图，请在工作流设计器中为开始节点配置视图后重新发布");
        return buildViewForm(businessId, viewRef);
    
    }

    /**
         * 视图引用兼容两种历史格式：{code,version} 对象 / 视图ID字符串
         *
         * @param businessId 业务ID
         * @param viewRef    开始节点属性中的视图引用值
         * @return 起始表单；解析失败时返回 null
         */
    BizStartFormDTO buildViewForm(Long businessId, Object viewRef) {

        var form = new BizStartFormDTO();
        form.setSource(SOURCE_VIEW);
        if (viewRef instanceof Map<?, ?> refMap) {
            form.setCode(Objects.toString(refMap.get("code"), null));
            form.setVersion(refMap.get("version") instanceof Number number ? number.intValue() : null);
            return form;
        }
        //legacy：节点属性存的是视图ID字符串
        Long viewId;
        try {
            viewId = Long.valueOf(viewRef.toString());
        } catch (NumberFormatException e) {
            return null;
        }
        var view = db.queryable(SysBizViewEntity.class).whereById(viewId).firstOrNull();
        if (view == null) {
            return null;
        }
        form.setViewId(viewId);
        form.setCode(view.getCode());
        form.setVersion(null);
        return form;
    
    }
}
