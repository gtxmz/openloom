package com.openloom.core.service.impl.bizQuery;

import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.bizQuery.BizQueryPlanListDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptDebugQuery;
import com.openloom.core.domain.bizQuery.BizQueryScriptListDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptPageSortQuery;
import com.openloom.core.domain.bizQuery.BizQueryScriptVersionDTO;
import com.openloom.core.domain.bizQuery.SysBizQueryPlanEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryScriptEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryScriptVersionEntity;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryPlanEntityProxy;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryScriptEntityProxy;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.query.QueryScriptExecutor;
import com.openloom.core.query.QueryScriptResult;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizQuery.IBizQueryScriptService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.VersionUtils;
import lombok.extern.slf4j.XSlf4j;
import tools.jackson.core.type.TypeReference;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.lang.reflect.Type;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.CALC_STATUS_SUCCESS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_EXACT_TOTAL;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_FILTER;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_KEYWORD;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_SORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_AGGREGATE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_CALC;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_HOOK_AFTER;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_HOOK_BEFORE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_LOOKUP;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_QUERY_BY_IDS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_QUERY_PAGE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.STATUS_DISABLED;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.STATUS_DRAFT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.STATUS_PUBLISHED;

/**
 * 查询脚本服务实现。
 * <p>工作副本与生效版本分离：主表 content/resources/declaredColumns/declaredCaps 是编辑中的工作副本，
 * 版本表是发布快照；运行期一律读版本快照，避免未发布改动串到线上。</p>
 */
@Component
@Valid
@XSlf4j
public class BizQueryScriptService extends BaseService<SysBizQueryScriptEntity, SysBizQueryScriptEntityProxy> implements IBizQueryScriptService {
    /**
     * 脚本类型白名单（与实体的 scene 取值一一对应，拦掉拼写错误的类型）
     */
    private static final Set<String> SCRIPT_SCENES = Set.of(SCRIPT_QUERY_PAGE, SCRIPT_QUERY_BY_IDS, SCRIPT_LOOKUP,
            SCRIPT_AGGREGATE, SCRIPT_HOOK_BEFORE, SCRIPT_HOOK_AFTER, SCRIPT_CALC, SCRIPT_EXPORT);
    /**
     * 能力声明白名单（与方案侧能力声明口径一致）
     */
    private static final Set<String> CAP_KEYS = Set.of(CAP_FILTER, CAP_SORT, CAP_EXACT_TOTAL, CAP_EXPORT, CAP_KEYWORD);
    /**
     * 未保存脚本试运行时的展示名（执行器异常信息要带脚本名，不能是 null）
     */
    private static final String DEBUG_DEFAULT_NAME = "未命名脚本";

    @Inject
    private QueryScriptExecutor queryScriptExecutor;
    @Inject
    private IUserService userService;

    /**
     * 查询脚本分页列表（不含脚本内容）
     *
     * @param query 分页与筛选条件
     * @return 脚本分页结果
     */
    @Override
    public EasyPageResult<BizQueryScriptListDTO> page(@Validated @NotNull(message = "查询参数不能为空") BizQueryScriptPageSortQuery query) {
        EntityQueryable<SysBizQueryScriptEntityProxy, SysBizQueryScriptEntity> queryable = query().whereObject(query);
        var keyword = trimToNull(query.getKeyword());
        if (keyword != null) {
            queryable = queryable.where(script -> script.name().like(keyword));
        }
        return queryable
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, script -> {
                    script.scene().asc();
                    script.updateTime().desc();
                    script.id().desc();
                })
                .select(BizQueryScriptListDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    /**
     * 查询脚本详情（主表工作副本，编辑态回显）
     *
     * @param id 脚本ID
     * @return 脚本详情
     */
    @Override
    public BizQueryScriptDTO getById(@NotNull(message = "id不能为空") Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]的查询脚本不存在");
        return toDto(entity);
    }

    /**
     * 新增或更新脚本工作副本（编译失败、能力声明缺失、名称重复时拒绝保存）
     *
     * @param dto 脚本详情
     * @return 脚本ID
     */
    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.QUERY_SCRIPT_TAG)
    @Lock(value = LockKey.BIZ_QUERY_SCRIPT_PUBLISH, name = "查询脚本保存")
    public Long addOrUpdate(@Validated @NotNull(message = "参数不能为空") BizQueryScriptDTO dto) {
        dto.setName(dto.getName().trim());
        AssertUtils.isTrue(db.queryable(SysBusinessEntity.class).whereById(dto.getBusinessId()).any(),
                "业务ID[" + dto.getBusinessId() + "]不存在");
        AssertUtils.isTrue(SCRIPT_SCENES.contains(dto.getScene()), "脚本类型[" + dto.getScene() + "]不合法");
        var declaredCaps = dto.getDeclaredCaps() == null ? List.<String>of() : dto.getDeclaredCaps();
        var invalidCaps = declaredCaps.stream().filter(cap -> !CAP_KEYS.contains(cap)).toList();
        AssertUtils.isTrue(invalidCaps.isEmpty(), "能力声明" + invalidCaps + "不合法");
        validateCompilable(dto.getContent(), dto.getName());
        validateDeclaredCaps(dto.getContent(), declaredCaps);
        validateNameUnique(dto);
        if (dto.getId() == null) {
            var entity = new SysBizQueryScriptEntity();
            entity.setId(IdUtils.getId());
            entity.setStatus(STATUS_DRAFT);
            entity.setCurrentVersion(0);
            applyWorkingCopy(entity, dto);
            insert(entity);
            return entity.getId();
        }
        var entity = queryById(dto.getId());
        AssertUtils.notNull(entity, "ID[" + dto.getId() + "]的查询脚本不存在");
        // 只覆盖工作副本字段：currentVersion 由发布与回滚维护，普通保存不得改写；
        // 内容/声明有改动时回草稿态（线上仍按版本快照服务），前端据此重新放开「发布」入口
        var contentChanged = isWorkingCopyChanged(entity, dto);
        applyWorkingCopy(entity, dto);
        if (contentChanged && entity.getCurrentVersion() != null && entity.getCurrentVersion() > 0) {
            entity.setStatus(STATUS_DRAFT);
        }
        update(entity);
        return entity.getId();
    }

    /**
     * 删除脚本（被方案绑定时拒绝；版本行保留以便追溯）
     *
     * @param id 脚本ID
     */
    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.QUERY_SCRIPT_TAG)
    @Lock(value = LockKey.BIZ_QUERY_SCRIPT_PUBLISH + "${id}", name = "查询脚本删除")
    public void delete(@NotNull(message = "id不能为空") Long id) {
        AssertUtils.notNull(queryById(id), "ID[" + id + "]的查询脚本不存在");
        // 停用方案同样算绑定：删掉脚本会让方案指向不存在的记录，故不按 enabled 过滤
        var bound = planQuery(id, false).select(BizQueryPlanListDTO.class).toList();
        AssertUtils.isTrue(bound.isEmpty(),
                "查询脚本已被查询方案[" + planNames(bound) + "]绑定，请先解除绑定再删除");
        deleteById(id);
    }

    /**
     * 查询脚本发布历史（版本号倒序，回滚预览需要快照内容）
     *
     * @param scriptId 脚本ID
     * @param pageNum  页码
     * @param pageSize 每页行数
     * @return 版本分页结果
     */
    @Override
    public EasyPageResult<BizQueryScriptVersionDTO> pageVersions(@NotNull(message = "脚本ID不能为空") Long scriptId,
                                                                 @NotNull(message = "页码不能为空") Integer pageNum,
                                                                 @NotNull(message = "每页行数不能为空") Integer pageSize) {
        AssertUtils.notNull(queryById(scriptId), "ID[" + scriptId + "]的查询脚本不存在");
        var page = db.queryable(SysBizQueryScriptVersionEntity.class)
                .where(v -> v.scriptId().eq(scriptId))
                .orderBy(v -> v.version().desc())
                .toPageResult(pageNum, pageSize);
        // 手工映射而非 select(DTO.class)：publishByName 是展示字段，版本表没有对应列
        var rows = page.getData().stream().map(BizQueryScriptService::toVersionDto)
                .collect(Collectors.toCollection(ArrayList::new));
        fillPublisherNames(rows);
        return new DefaultPageResult<>(page.getTotal(), rows);
    }

    /**
     * 发布脚本：编译校验通过后把工作副本快照写入新版本行，并推进当前生效版本指针
     *
     * @param id 脚本ID
     */
    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.QUERY_SCRIPT_TAG)
    @Lock(value = LockKey.BIZ_QUERY_SCRIPT_PUBLISH + "${id}", name = "查询脚本发布")
    public void publish(@NotNull(message = "id不能为空") Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]的查询脚本不存在");
        validateCompilable(entity.getContent(), entity.getName());
        // 取 max(当前生效版本, 版本表现存最大版本)+1：回滚到旧版本后再发布不会与历史版本撞号
        var version = VersionUtils.nextVersion(entity.getCurrentVersion(), entity.getCurrentVersion(), maxVersion(id));
        var snapshot = new SysBizQueryScriptVersionEntity();
        snapshot.setId(IdUtils.getId());
        snapshot.setScriptId(id);
        snapshot.setVersion(version);
        snapshot.setContent(entity.getContent());
        snapshot.setResources(entity.getResources());
        snapshot.setDeclaredColumns(entity.getDeclaredColumns());
        snapshot.setDeclaredCaps(entity.getDeclaredCaps());
        snapshot.setCompileStatus(CALC_STATUS_SUCCESS);
        snapshot.setPublishTime(LocalDateTime.now());
        snapshot.setPublishBy(AuthSupport.getLoginIdNotNull());
        db.insertable(snapshot).executeRows();
        entity.setCurrentVersion(version);
        entity.setStatus(STATUS_PUBLISHED);
        // 主表 content 保持工作副本不动：发布只是给当前工作副本拍快照
        update(entity);
        OpenloomScripts.discard("sys_biz_query_script", id, "content");
    }

    /**
     * 回滚到指定历史版本：生效版本指针与主表工作副本都回到该版本快照
     *
     * @param id      脚本ID
     * @param version 目标版本号
     */
    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.QUERY_SCRIPT_TAG)
    @Lock(value = LockKey.BIZ_QUERY_SCRIPT_PUBLISH + "${id}", name = "查询脚本回滚")
    public void rollback(@NotNull(message = "id不能为空") Long id,
                         @NotNull(message = "版本号不能为空") Integer version) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]的查询脚本不存在");
        var snapshot = db.queryable(SysBizQueryScriptVersionEntity.class)
                .where(v -> {
                    v.scriptId().eq(id);
                    v.version().eq(version);
                }).firstOrNull();
        AssertUtils.notNull(snapshot, "查询脚本[" + entity.getName() + "]的版本[" + version + "]不存在");
        entity.setCurrentVersion(version);
        // 工作副本同步回快照：编辑器再次打开时看到的就是线上生效内容，避免「编辑器是新的、线上是旧的」
        entity.setContent(snapshot.getContent());
        entity.setResources(snapshot.getResources());
        entity.setDeclaredColumns(snapshot.getDeclaredColumns());
        entity.setDeclaredCaps(snapshot.getDeclaredCaps());
        entity.setStatus(STATUS_PUBLISHED);
        update(entity);
        OpenloomScripts.discard("sys_biz_query_script", id, "content");
    }

    /**
     * 查询绑定了该脚本的启用方案（脚本/查询前钩子/查询后钩子任一命中）
     *
     * @param id 脚本ID
     * @return 受影响方案列表
     */
    @Override
    public List<BizQueryPlanListDTO> affectedPlans(@NotNull(message = "id不能为空") Long id) {
        return planQuery(id, true)
                .orderBy(plan -> {
                    plan.scene().asc();
                    plan.sort().asc();
                    plan.id().asc();
                })
                .select(BizQueryPlanListDTO.class)
                .toList();
    }

    /**
     * 试运行脚本（只读；不做能力与方案校验，权限由接口层控制）
     *
     * @param query 试运行参数
     * @return 执行结果（含耗时、行数与列对照告警）
     */
    @Override
    public QueryScriptResult debug(@Validated @NotNull(message = "参数不能为空") BizQueryScriptDebugQuery query) {
        var script = new BizQueryScriptDTO();
        if (query.getScriptId() != null) {
            var entity = queryById(query.getScriptId());
            AssertUtils.notNull(entity, "ID[" + query.getScriptId() + "]的查询脚本不存在");
            script.setId(entity.getId());
            script.setScene(entity.getScene());
            script.setName(entity.getName());
            script.setTimeout(entity.getTimeout());
            script.setResources(readStringList(entity.getResources()));
            script.setDeclaredColumns(readStringList(entity.getDeclaredColumns()));
            script.setDeclaredCaps(readStringList(entity.getDeclaredCaps()));
            script.setCurrentVersion(entity.getCurrentVersion());
            script.setStatus(entity.getStatus());
            script.setContent(entity.getContent());
        }
        // 未保存内容优先：编辑器可连草稿都不落库直接试运行
        if (StringUtils.isNotEmpty(query.getContent())) {
            script.setContent(query.getContent());
        }
        if (StringUtils.isNotEmpty(query.getScene())) {
            script.setScene(query.getScene());
        }
        // 声明区同样以编辑器当前值为准：新增未保存时库里没有任何声明可读
        if (query.getDeclaredColumns() != null) {
            script.setDeclaredColumns(query.getDeclaredColumns());
        }
        if (query.getDeclaredCaps() != null) {
            script.setDeclaredCaps(query.getDeclaredCaps());
        }
        if (query.getResources() != null) {
            script.setResources(query.getResources());
        }
        AssertUtils.notEmpty(script.getContent(), "脚本内容不能为空");
        if (StringUtils.isEmpty(script.getName())) {
            script.setName(DEBUG_DEFAULT_NAME);
        }
        return queryScriptExecutor.debug(script, query.getModelId(), query.getParams(),
                query.getPageNum(), query.getPageSize());
    }

    /**
     * 取脚本当前生效版本（运行期唯一入口），未发布或版本行缺失时抛业务异常
     * <p>编辑已发布脚本只会把主表状态打回草稿，生效版本指针不动，线上仍按版本快照服务；
     * 因此这里校验「存在生效版本且未停用」，而不要求状态为已发布。</p>
     *
     * @param id 脚本ID
     * @return 生效版本的脚本快照
     */
    @Override
    @Cache(key = CacheKey.QUERY_SCRIPT_PUBLISHED + "${id}", seconds = 3600, tags = CacheKey.QUERY_SCRIPT_TAG)
    public BizQueryScriptDTO getPublished(@NotNull(message = "id不能为空") Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]的查询脚本不存在");
        AssertUtils.isTrue(!STATUS_DISABLED.equals(entity.getStatus())
                        && entity.getCurrentVersion() != null && entity.getCurrentVersion() > 0,
                "查询脚本[" + entity.getName() + "]未发布");
        var snapshot = db.queryable(SysBizQueryScriptVersionEntity.class)
                .where(v -> {
                    v.scriptId().eq(id);
                    v.version().eq(entity.getCurrentVersion());
                }).firstOrNull();
        // 版本行缺失说明数据被外部改动：宁可直接失败，也不回落到未发布的工作副本
        AssertUtils.notNull(snapshot,
                "查询脚本[" + entity.getName() + "]的生效版本[" + entity.getCurrentVersion() + "]缺失");
        var dto = new BizQueryScriptDTO();
        dto.setId(id);
        // 场景/名称/超时/说明是脚本元信息，只在主表维护；内容与四类声明取版本快照
        dto.setScene(entity.getScene());
        dto.setName(entity.getName());
        dto.setDescription(entity.getDescription());
        dto.setTimeout(entity.getTimeout());
        dto.setContent(snapshot.getContent());
        dto.setResources(readStringList(snapshot.getResources()));
        dto.setDeclaredColumns(readStringList(snapshot.getDeclaredColumns()));
        dto.setDeclaredCaps(readStringList(snapshot.getDeclaredCaps()));
        dto.setCurrentVersion(snapshot.getVersion());
        dto.setStatus(STATUS_PUBLISHED);
        return dto;
    }

    /**
     * 查询绑定指定脚本的方案（脚本/查询前钩子/查询后钩子任一命中）
     *
     * @param scriptId    脚本ID
     * @param onlyEnabled 是否只取启用方案
     * @return 方案查询链
     */
    private EntityQueryable<SysBizQueryPlanEntityProxy, SysBizQueryPlanEntity> planQuery(Long scriptId, boolean onlyEnabled) {
        return db.queryable(SysBizQueryPlanEntity.class).where(plan -> {
            plan.or(() -> {
                plan.scriptId().eq(scriptId);
                plan.beforeHookId().eq(scriptId);
                plan.afterHookId().eq(scriptId);
            });
            if (onlyEnabled) {
                plan.enabled().eq(true);
            }
        });
    }

    /**
     * 取版本表现存最大版本号（回滚后版本号不回退，取号必须看版本表）
     *
     * @param scriptId 脚本ID
     * @return 现存最大版本号；无版本行时返回0
     */
    private int maxVersion(Long scriptId) {
        var row = db.queryable(SysBizQueryScriptVersionEntity.class)
                .where(v -> v.scriptId().eq(scriptId))
                .orderBy(v -> v.version().desc())
                .select(v -> v.FETCHER.version())
                .firstOrNull();
        return row == null || row.getVersion() == null ? 0 : row.getVersion();
    }

    /**
     * 编译校验（保存与发布共用，失败即拒绝，不落半成品）
     *
     * @param content 脚本内容
     * @param name    脚本名称（错误提示用）
     */
    private void validateCompilable(String content, String name) {
        var result = queryScriptExecutor.compileCheck(content);
        AssertUtils.isTrue(result.success(), "查询脚本[" + name + "]编译失败：" + result.message());
    }

    /**
     * 校验脚本代码里用到的能力都已声明：未声明就跑，运行期会被方案能力校验拦下，提前在保存时暴露
     *
     * @param content      脚本内容
     * @param declaredCaps 声明的能力
     */
    private static void validateDeclaredCaps(String content, List<String> declaredCaps) {
        var missing = new LinkedHashSet<>(QueryScriptExecutor.detectCapabilities(content));
        declaredCaps.forEach(missing::remove);
        AssertUtils.isTrue(missing.isEmpty(),
                "脚本内容探测到能力" + missing + "，但未在能力声明中勾选，请补充后再保存");
    }

    /**
     * 同业务同类型下脚本名称唯一
     *
     * @param dto 脚本详情
     */
    private void validateNameUnique(BizQueryScriptDTO dto) {
        var duplicate = query(script -> {
            script.businessId().eq(dto.getBusinessId());
            script.scene().eq(dto.getScene());
            script.name().eq(dto.getName());
            if (dto.getId() != null) {
                script.id().ne(dto.getId());
            }
        }).any();
        AssertUtils.isFalse(duplicate, "同业务同类型下脚本名称[" + dto.getName() + "]已存在");
    }

    /**
     * 判断工作副本相对当前记录是否发生了需要重新发布的内容变更
     * <p>名称/说明/超时属于元信息（运行期直接读主表），不触发重新发布。</p>
     *
     * @param entity 现有脚本实体
     * @param dto    提交的工作副本
     * @return 内容或声明是否变化
     */
    private static boolean isWorkingCopyChanged(SysBizQueryScriptEntity entity, BizQueryScriptDTO dto) {
        return !Objects.equals(entity.getContent(), dto.getContent())
                || !Objects.equals(entity.getResources(), serializeList(dto.getResources()))
                || !Objects.equals(entity.getDeclaredColumns(), serializeList(dto.getDeclaredColumns()))
                || !Objects.equals(entity.getDeclaredCaps(), serializeList(dto.getDeclaredCaps()));
    }

    /**
     * 序列化声明列表（与工作副本落库口径一致）
     *
     * @param list 声明列表
     * @return JSON文本
     */
    private static String serializeList(List<String> list) {
        return JsonUtils.serialize(list == null ? List.of() : list);
    }

    /**
     * 把详情写入主表的工作副本字段（不含 status/currentVersion）
     *
     * @param entity 脚本实体
     * @param dto    脚本详情
     */
    private static void applyWorkingCopy(SysBizQueryScriptEntity entity, BizQueryScriptDTO dto) {
        entity.setBusinessId(dto.getBusinessId());
        entity.setScene(dto.getScene());
        entity.setName(dto.getName());
        entity.setDescription(dto.getDescription());
        entity.setContent(dto.getContent());
        entity.setTimeout(dto.getTimeout());
        entity.setResources(serializeList(dto.getResources()));
        entity.setDeclaredColumns(serializeList(dto.getDeclaredColumns()));
        entity.setDeclaredCaps(serializeList(dto.getDeclaredCaps()));
    }

    /**
     * 实体转详情DTO（JSON列解析为结构化列表）
     *
     * @param entity 脚本实体
     * @return 脚本详情
     */
    private static BizQueryScriptDTO toDto(SysBizQueryScriptEntity entity) {
        var dto = new BizQueryScriptDTO();
        dto.setId(entity.getId());
        dto.setBusinessId(entity.getBusinessId());
        dto.setScene(entity.getScene());
        dto.setName(entity.getName());
        dto.setDescription(entity.getDescription());
        dto.setContent(entity.getContent());
        dto.setTimeout(entity.getTimeout());
        dto.setResources(readStringList(entity.getResources()));
        dto.setDeclaredColumns(readStringList(entity.getDeclaredColumns()));
        dto.setDeclaredCaps(readStringList(entity.getDeclaredCaps()));
        dto.setCurrentVersion(entity.getCurrentVersion());
        dto.setStatus(entity.getStatus());
        return dto;
    }

    /**
     * 版本实体转版本DTO
     *
     * @param entity 版本实体
     * @return 版本DTO
     */
    private static BizQueryScriptVersionDTO toVersionDto(SysBizQueryScriptVersionEntity entity) {
        var dto = new BizQueryScriptVersionDTO();
        dto.setId(entity.getId());
        dto.setScriptId(entity.getScriptId());
        dto.setVersion(entity.getVersion());
        dto.setCompileStatus(entity.getCompileStatus());
        dto.setCompileMsg(entity.getCompileMsg());
        dto.setPublishTime(entity.getPublishTime());
        dto.setPublishBy(entity.getPublishBy());
        dto.setContent(entity.getContent());
        return dto;
    }

    /**
     * 回填版本行发布人姓名
     *
     * @param rows 版本行
     */
    private void fillPublisherNames(List<BizQueryScriptVersionDTO> rows) {
        var ids = rows.stream().map(BizQueryScriptVersionDTO::getPublishBy)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var nameById = userService.getByIds(ids, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, _) -> a));
        rows.forEach(row -> row.setPublishByName(nameById.get(row.getPublishBy())));
    }

    /**
     * 解析字符串列表JSON（内容为空或损坏时返回空列表）
     *
     * @param json JSON文本
     * @return 字符串列表
     */
    private static List<String> readStringList(String json) {
        return readList(json, new TypeReference<List<String>>() {
        }.getType());
    }

    /**
     * 解析列表JSON（内容为空或损坏时返回空列表）
     *
     * @param json JSON文本
     * @param type 目标类型
     * @return 解析结果
     */
    private static <E> List<E> readList(String json, Type type) {
        if (StringUtils.isEmpty(json)) {
            return List.of();
        }
        try {
            List<E> parsed = JsonUtils.deserialize(json, type);
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            log.warn("查询脚本配置JSON解析失败：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 受影响方案名称串（删除拦截提示用）
     *
     * @param plans 方案列表
     * @return 方案名称串
     */
    private static String planNames(List<BizQueryPlanListDTO> plans) {
        return plans.stream().map(BizQueryPlanListDTO::getName).collect(Collectors.joining("、"));
    }

    /**
     * 去空白后转 null（关键字为空串时视为不传）
     *
     * @param value 原始值
     * @return 去空白后的值；空白时返回 null
     */
    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        var trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
