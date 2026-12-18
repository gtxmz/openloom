package com.openloom.core.service.impl.file;

import com.openloom.common.constant.Constants;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.PermissionException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.file.SysFileEntity;
import com.openloom.core.domain.file.proxy.SysFileContextEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.dypage.IDynamicPageService;
import com.openloom.core.service.file.IFileContextService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 文件业务上下文服务实现
 */
@Component
@Valid
@XSlf4j
public class FileContextService extends BaseService<SysFileContextEntity, SysFileContextEntityProxy>
        implements IFileContextService {

    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IFlowQueryService flowQueryService;
    @Inject
    private IDynamicPageService dynamicPageService;
    @Inject
    private IBizDataDraftService draftService;

    @Override
    public FileContext resolve(Context ctx) {
        var typeStr = firstNonEmpty(ctx.header(Constants.CONTEXT_TYPE_HEADER), ctx.param(Constants.CONTEXT_TYPE_HEADER));
        var idStr = firstNonEmpty(ctx.header(Constants.CONTEXT_ID_HEADER), ctx.param(Constants.CONTEXT_ID_HEADER));
        var modelIdStr = firstNonEmpty(ctx.header(Constants.CONTEXT_MODEL_ID_HEADER), ctx.param(Constants.CONTEXT_MODEL_ID_HEADER));

        // 未显式传上下文且处于分享上下文时，自动识别为 PAGE/sharePageId
        if (StringUtils.isEmpty(typeStr) && StringUtils.isEmpty(idStr) && AuthSupport.isShareContext()) {
            var sharePageId = AuthSupport.getSharePageId();
            if (sharePageId != null) {
                return new FileContext(FileContextType.PAGE, sharePageId, null);
            }
        }

        AssertUtils.isTrue(StringUtils.isNotEmpty(typeStr), "缺少文件上下文类型");
        AssertUtils.isTrue(StringUtils.isNotEmpty(idStr), "缺少文件上下文ID");
        FileContextType type;
        try {
            type = FileContextType.valueOf(typeStr.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("不支持的文件上下文类型[" + typeStr + "]");
        }
        Long id = parseLong(idStr, "文件上下文ID格式不正确");
        Long modelId = StringUtils.isEmpty(modelIdStr) ? null : parseLong(modelIdStr, "文件上下文模型ID格式不正确");
        return new FileContext(type, id, modelId);
    }

    @Override
    public void checkContextAccess(FileContext ctx) {
        switch (ctx.type()) {
            case FLOW -> checkFlowContext(ctx.id());
            case BIZ_DATA -> checkBizDataContext(ctx.id(), ctx.modelId());
            case BIZ_DATA_DRAFT -> checkDraftContext(ctx.id());
            case PAGE -> checkPageContext(ctx.id());
        }
    }

    @Override
    public void checkFileAccess(Long fileId, FileContext ctx) {
        AssertUtils.notNull(fileId, "文件ID不能为空");
        var expected = effectiveContext(ctx);
        var records = query(fc -> fc.fileId().eq(fileId)).toList();
        if (records.isEmpty()) {
            throw new PermissionException("文件无访问权限");
        }
        for (var record : records) {
            //声明只用于定位候选记录，最终按记录登记的上下文自身做授权判定
            if (matchContext(record, expected) && authorizeRecord(record)) {
                return;
            }
        }
        throw new PermissionException("文件无访问权限");
    }

    @Override
    public void checkFileReadAccess(Long fileId, FileContext ctx) {
        AssertUtils.notNull(fileId, "文件ID不能为空");
        var expected = effectiveContext(ctx);
        var records = query(fc -> fc.fileId().eq(fileId)).toList();
        if (records.isEmpty()) {
            throw new PermissionException("文件无访问权限");
        }
        //分享/匿名访问只认分享页自身的PAGE上下文，不接受客户端声明的BIZ_DATA/FLOW/DRAFT类型
        if (AuthSupport.isShareContext() || AuthSupport.getUserInfo() == null) {
            var sharePageId = AuthSupport.getSharePageId();
            if (sharePageId != null) {
                for (var record : records) {
                    if (FileContextType.PAGE.name().equals(record.getContextType())
                            && sharePageId.equals(record.getContextId())) {
                        return;
                    }
                }
            }
            throw new PermissionException("文件无访问权限");
        }
        // 文件必须属于当前租户（CompEntity 自动按 comp_id 过滤，跨租户文件直接拒绝）
        if (!db.queryable(SysFileEntity.class).whereById(fileId).any()) {
            throw new PermissionException("文件无访问权限");
        }
        // 声明只用于筛候选记录：逐条按记录登记的上下文授权（模型/数据ID一律取记录本身，不采信请求声明）
        var candidates = records.stream().filter(record -> matchContext(record, expected)).toList();
        for (var record : candidates.isEmpty() ? records : candidates) {
            if (authorizeRecord(record)) {
                return;
            }
        }
        // 只按文件自身登记的模型反查业务，不采信请求声明的模型，避免借有权限的模型越权读取其他业务文件
        var modelIds = records.stream()
                .map(SysFileContextEntity::getModelId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (hasAnyBusinessPagePerm(modelIds,
                bizDataService::getBusinessIdByModel,
                businessId -> AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_PAGE)))) {
            return;
        }
        throw new PermissionException("文件无访问权限");
    }

    /**
     * 业务列表权限兜底判定：文件登记的任一模型映射到的业务，当前用户拥有列表查询权限即放行。
     *
     * @param modelIds         文件上下文记录中的模型ID（可含重复/null）
     * @param businessResolver 模型ID → 业务ID 解析器（模型不存在时抛 {@link BusinessException}）
     * @param pageChecker      业务ID → 是否拥有列表查询权限
     * @return true=放行
     */
    static boolean hasAnyBusinessPagePerm(Collection<Long> modelIds,
                                          Function<Long, Long> businessResolver,
                                          Predicate<Long> pageChecker) {
        for (var modelId : modelIds) {
            if (modelId == null) {
                continue;
            }
            Long businessId;
            try {
                businessId = businessResolver.apply(modelId);
            } catch (BusinessException e) {
                // 模型已删除等历史脏数据：跳过该登记，不因单条失效记录整体拒绝
                continue;
            }
            if (businessId != null && pageChecker.test(businessId)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void saveContext(Long fileId, FileContext ctx) {
        AssertUtils.notNull(fileId, "文件ID不能为空");
        var expected = effectiveContext(ctx);
        var exists = query(fc -> {
                    fc.fileId().eq(fileId);
                    fc.contextType().eq(expected.type().name());
                    fc.contextId().eq(expected.id());
                    fc.modelId().eq(expected.modelId() != null, expected.modelId());
                })
                .any();
        if (exists) {
            return;
        }
        var entity = new SysFileContextEntity();
        entity.setId(IdUtils.getId());
        entity.setFileId(fileId);
        entity.setContextType(expected.type().name());
        entity.setContextId(expected.id());
        entity.setModelId(expected.modelId());
        insert(entity);
    }

    @Override
    public int unbindContext(Long fileId, FileContext ctx) {
        AssertUtils.notNull(fileId, "文件ID不能为空");
        var expected = effectiveContext(ctx);
        //只删与声明上下文完全匹配的那条登记：同一 fileId 的其他业务/流程/页面引用必须保留
        db.deletable(SysFileContextEntity.class)
                .where(fc -> {
                    fc.fileId().eq(fileId);
                    fc.contextType().eq(expected.type().name());
                    fc.contextId().eq(expected.id());
                    fc.modelId().eq(expected.modelId() != null, expected.modelId());
                })
                .executeRows();
        return (int) query(fc -> fc.fileId().eq(fileId)).count();
    }

    @Override
    public void deleteContext(Long fileId) {
        if (fileId == null) {
            return;
        }
        db.deletable(SysFileContextEntity.class)
                .where(fc -> fc.fileId().eq(fileId))
                .executeRows();
    }

    @Override
    public void migrateContext(FileContextType fromType, Long fromId, FileContext toCtx) {
        AssertUtils.notNull(fromId, "源上下文ID不能为空");
        AssertUtils.notNull(toCtx, "目标上下文不能为空");
        var expected = effectiveContext(toCtx);
        db.updatable(SysFileContextEntity.class)
                .setColumns(fc -> {
                    fc.contextType().set(expected.type().name());
                    fc.contextId().set(expected.id());
                    fc.modelId().set(expected.modelId());
                })
                .where(fc -> fc.contextType().eq(fromType.name()))
                .where(fc -> fc.contextId().eq(fromId))
                .executeRows();
    }

    /**
     * 按文件记录登记的上下文类型做授权判定（不采信客户端声明；失败返回 false 交由调用方统一拒绝）
     *
     * @param record 文件上下文字段记录
     * @return true=当前用户可访问
     */
    private boolean authorizeRecord(SysFileContextEntity record) {
        FileContextType type;
        try {
            type = FileContextType.valueOf(record.getContextType());
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
        try {
            return switch (type) {
                case BIZ_DATA -> hasBizDataReadPerm(record.getModelId(), record.getContextId());
                case PAGE -> hasPageReadPerm(record.getContextId());
                case BIZ_DATA_DRAFT -> isOwnDraft(record.getContextId());
                case FLOW -> isFlowReadable(record.getContextId());
            };
        } catch (BusinessException e) {
            return false;
        }
    }

    /**
     * 业务数据读权限：模型必须可解析且记录属于当前租户可见行（参与人豁免）
     *
     * @param modelId 模型ID（取文件记录登记值）
     * @param dataId  业务数据行ID（取文件记录登记值）
     * @return true=可读
     */
    private boolean hasBizDataReadPerm(Long modelId, Long dataId) {
        if (modelId == null || dataId == null) {
            return false;
        }
        Long businessId;
        try {
            businessId = bizDataService.getBusinessIdByModel(modelId);
        } catch (BusinessException e) {
            return false;
        }
        if (businessId == null) {
            return false;
        }
        return AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_FLOW_EDIT))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_DELETE))
                || flowQueryService.isDataParticipant(modelId, dataId);
    }

    /**
     * 动态页面读权限：页面须启用；分享上下文只认分享页自身；普通上下文取页面 schema 声明的业务集，
     * 任一业务读权限即放行（纯展示页无业务声明时按页面启用放行）
     *
     * @param pageId 页面ID
     * @return true=可读
     */
    private boolean hasPageReadPerm(Long pageId) {
        var page = dynamicPageService.getById(pageId);
        if (page == null || !Boolean.TRUE.equals(page.getEnable())) {
            return false;
        }
        if (AuthSupport.isShareContext()) {
            return pageId.equals(AuthSupport.getSharePageId());
        }
        var grants = dynamicPageService.getShareGrants(pageId);
        if (grants.getBusinessIds().isEmpty()) {
            return true;
        }
        for (var businessId : grants.getBusinessIds()) {
            if (AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_PAGE))
                    || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET))
                    || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_FLOW_EDIT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 草稿上下文读权限：草稿未过期、属于当前登录用户且租户一致
     *
     * @param draftId 草稿ID
     * @return true=本人草稿
     */
    private boolean isOwnDraft(Long draftId) {
        var draft = draftService.getById(draftId);
        if (draft == null || draft.getExpireTime() == null || !draft.getExpireTime().isAfter(LocalDateTime.now())) {
            return false;
        }
        return AuthSupport.getLoginIdNotNull().equals(draft.getUserId())
                && AuthSupport.getCompIdNotNull().equals(draft.getCompId());
    }

    /**
     * 流程上下文读权限：实例参与人，或拥有实例所属业务的详情查看权限
     *
     * @param instanceId 流程实例ID
     * @return true=可读
     */
    private boolean isFlowReadable(Long instanceId) {
        if (flowQueryService.isInstanceParticipant(instanceId)) {
            return true;
        }
        var businessId = flowQueryService.getInstanceBusinessId(instanceId);
        return businessId != null && AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET));
    }

    private void checkFlowContext(Long instanceId) {
        var businessId = flowQueryService.getInstanceBusinessId(instanceId);
        var participant = flowQueryService.isInstanceParticipant(instanceId);
        var hasPerm = AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET));
        if (!participant && !hasPerm) {
            throw new PermissionException(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET));
        }
    }

    private void checkBizDataContext(Long dataId, Long modelId) {
        AssertUtils.notNull(modelId, "BIZ_DATA上下文必须提供modelId");
        var businessId = bizDataService.getBusinessIdByModel(modelId);
        if (AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_FLOW_EDIT))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_DELETE))
                || flowQueryService.isDataParticipant(modelId, dataId)) {
            return;
        }
        throw new PermissionException(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET));
    }

    private void checkDraftContext(Long draftId) {
        var draft = draftService.getById(draftId);
        AssertUtils.notNull(draft, "草稿不存在或已过期");
        AssertUtils.isTrue(draft.getExpireTime().isAfter(LocalDateTime.now()), "草稿已过期");
        var userId = AuthSupport.getLoginIdNotNull();
        AssertUtils.isTrue(userId.equals(draft.getUserId()), "草稿不属于当前用户");
        var compId = AuthSupport.getCompIdNotNull();
        AssertUtils.isTrue(compId.equals(draft.getCompId()), "草稿租户不一致");
    }

    private void checkPageContext(Long pageId) {
        // 分享上下文已由 GlobalRouterInterceptor 校验页面合法性
        if (AuthSupport.isShareContext() && pageId.equals(AuthSupport.getSharePageId())) {
            return;
        }
        var page = dynamicPageService.getById(pageId);
        AssertUtils.isTrue(Boolean.TRUE.equals(page.getEnable()), "动态页面未启用");
        AssertUtils.isFalse(Boolean.TRUE.equals(page.getIsDir()), "动态页面不能是目录");
    }

    private FileContext effectiveContext(FileContext ctx) {
        if (ctx.type() != FileContextType.FLOW) {
            return ctx;
        }
        var anchor = flowQueryService.getInstanceAnchor(ctx.id());
        return new FileContext(FileContextType.BIZ_DATA, anchor.dataId(), anchor.modelId());
    }

    /**
     * 客户端声明与记录是否同类同ID（仅用于筛选候选记录，不作为放行依据）；
     * 声明未带 modelId 时也不排除：授权一律按记录登记的 modelId/contextId 反查校验
     */
    private boolean matchContext(SysFileContextEntity record, FileContext expected) {
        if (!expected.type().name().equals(record.getContextType())) {
            return false;
        }
        if (expected.id() == null || !expected.id().equals(record.getContextId())) {
            return false;
        }
        if (expected.modelId() != null && !expected.modelId().equals(record.getModelId())) {
            return false;
        }
        return true;
    }

    private Long parseLong(String raw, String errorMsg) {
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(errorMsg);
        }
    }

    private String firstNonEmpty(String a, String b) {
        return StringUtils.isNotEmpty(a) ? a : b;
    }
}
