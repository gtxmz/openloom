package com.openloom.core.service.impl.notice;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.SQLSelectAsExpression;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.bizDesign.ContentKind;
import com.openloom.core.domain.notice.*;
import com.openloom.core.domain.notice.proxy.SysNoticeEntityProxy;
import com.openloom.core.domain.notice.proxy.SysNoticeUserEntityProxy;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.UserListQuery;
import com.openloom.core.domain.user.proxy.SysAdminEntityProxy;
import com.openloom.core.domain.user.proxy.SysUserEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.notice.INoticeService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.bizDesign.IContentSanitizer;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranListener;
import org.noear.solon.data.tran.TranUtils;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Component
@Valid
@XSlf4j
public class NoticeService extends BaseService<SysNoticeEntity, SysNoticeEntityProxy> implements INoticeService, TableSyncProvider {
    /**
     * 未读数缓存TTL（秒，30分钟）：版本拼在key里，bump后旧版本key自然miss，
     * TTL职责仅为淘汰不活跃用户条目与封顶极端场景
     */
    protected static final int UNREAD_COUNT_CACHE_SECONDS = 30 * 60;
    /**
     * 未读数版本戳TTL（秒，24小时）：过期/逐出后自愈为"0"仅多一次回源，无脏数据；
     * 显式TTL以兼容standalone版RedisService对负过期时间的store实现
     */
    protected static final int UNREAD_VERSION_CACHE_SECONDS = 24 * 3600;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IUserService userService;
    @Inject
    protected INoticeService self;
    @Inject
    protected IContentSanitizer contentSanitizer;

    @Override
    public NoticeUnreadCountDTO getUnreadCount() {
        var userId = AuthSupport.getLoginIdNotNull();
        //版本拼在key里：bump后旧版本key自然miss，下次轮询回源，简单直接
        var version = getUnreadCountVersion();
        var key = unreadCountCacheKey(userId, version);
        var cached = cacheService.get(key, NoticeUnreadCountDTO.class);
        if (cached != null) {
            return cached;
        }
        //miss（bump后/首次访问/TTL到期）：同步回源
        return loadAndStoreUnreadCount(userId, version);
    }

    @Override
    public EasyPageResult<SysNoticeListDTO> getPageList(@Validated @NotNull(message = "查询参数不能为空") NoticePageSortQuery query) {
        var userId = AuthSupport.getLoginIdNotNull();
        return query()
                //联sys_user/sys_admin直出操作人展示名（与详情/其余列表同一套联表）；
                //IGNORE_DELETED临时解除sys_user的逻辑删除过滤（项目惯例，EasyQueryLogicDeleteStrategy读取），已删除的操作人也要能展示；
                //只列sys_user，根表sys_notice不受影响；sys_admin无deleted字段，无需处理；已删除的投影时追加“(已删除)”（LogService惯例）
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                .leftJoin(SysUserEntity.class, (notice, user) -> user.id().eq(notice.updateBy().nullOrDefault(notice.createBy())))
                .leftJoin(SysAdminEntity.class, (notice, _, admin) -> admin.id().eq(notice.updateBy().nullOrDefault(notice.createBy())))
                .whereObject(query)
                .where((notice, _, _) -> visibleWhere(notice, userId))
                //已读筛选：已读=本人存在is_read=true接收行（与未读数统计同口径）；true筛已读、false筛未读、null不筛
                .where(query.getRead() != null, (notice, _, _) -> {
                    if (Boolean.TRUE.equals(query.getRead())) {
                        notice.expression().exists(db.queryable(SysNoticeUserEntity.class)
                                .where(noticeUser -> {
                                    noticeUser.userId().eq(userId);
                                    noticeUser.noticeId().eq(notice.id());
                                    noticeUser.isRead().eq(true);
                                }));
                    } else {
                        notice.expression().notExists(db.queryable(SysNoticeUserEntity.class)
                                .where(noticeUser -> {
                                    noticeUser.userId().eq(userId);
                                    noticeUser.noticeId().eq(notice.id());
                                    noticeUser.isRead().eq(true);
                                }));
                    }
                })
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, (notice, _, _) -> {
                    notice.top().desc();
                    notice.topSort().asc();
                    notice.createTime().desc();
                }).select((notice, user, admin) -> Select.of(SysNoticeListDTO.class, listProjection(notice, user, admin, userId)))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
    }

    @Override
    public EasyPageResult<SysNoticeListDTO> getManagePageList(@Validated @NotNull(message = "查询参数不能为空") NoticePageSortQuery query) {
        return query()
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                .leftJoin(SysUserEntity.class, (notice, user) -> user.id().eq(notice.updateBy().nullOrDefault(notice.createBy())))
                .leftJoin(SysAdminEntity.class, (notice, _, admin) -> admin.id().eq(notice.updateBy().nullOrDefault(notice.createBy())))
                .whereObject(query)
                //通知管理只维护人工发送的内容，工作流脚本自动推送的消息量大且不可编辑，不在此列表中出现
                .where(notice -> notice.source().ne(NoticeSource.FLOW))
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, (notice, _, _) -> notice.createTime().desc())
                .select((notice, user, admin) -> Select.of(SysNoticeListDTO.class, listProjection(notice, user, admin, null)))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
    }

    @Override
    public EasyPageResult<NoticeRecipientDTO> getRecipientPageList(@Validated @NotNull(message = "查询参数不能为空") NoticeRecipientPageQuery query) {
        var noticeId = query.getNoticeId();
        //管理端可查看停用的通知，enable不限，仅校验存在
        var notice = queryById(noticeId);
        AssertUtils.notNull(notice, "ID[" + noticeId + "]的通知不存在");
        var isPublic = Boolean.TRUE.equals(notice.getIsPublic());
        //搜索条件：trim后空串视为不传
        var account = trimToNull(query.getAccount());
        var name = trimToNull(query.getName());
        //有效用户判定（与PermService一致）：启用且未过期（overdueTime为null或晚于当前时间）；
        //已删除用户由@LogicDelete框架自动过滤，无需手写
        var now = LocalDateTime.now();
        EasyPageResult<NoticeRecipientDTO> result;
        if (isPublic) {
            //全员公告不物化接收行：接收人=全体有效用户（启用且未过期，新增人员天然可见），
            //已读=EXISTS(本人is_read=true接收行，读过才有行，与getUnreadCount未读判定互补)
            result = db.queryable(SysUserEntity.class)
                    .where(user -> {
                        user.enable().eq(true);
                        user.or(() -> {
                            user.overdueTime().isNull();
                            user.overdueTime().gt(now);
                        });
                        if (account != null) {
                            user.account().like(account);
                        }
                        if (name != null) {
                            user.name().like(name);
                        }
                    })
                    .orderBy(user -> user.createTime().desc())
                    .select(user -> Select.of(NoticeRecipientDTO.class,
                            user.id().as(NoticeRecipientDTO.Fields.userId),
                            user.expression()
                                    .caseWhen(() -> user.expression().exists(db.queryable(SysNoticeUserEntity.class)
                                            .where(noticeUser -> {
                                                noticeUser.noticeId().eq(noticeId);
                                                noticeUser.userId().eq(user.id());
                                                noticeUser.isRead().eq(true);
                                            })))
                                    .then(true)
                                    .elseEnd(false)
                                    .as(NoticeRecipientDTO.Fields.read)))
                    .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        } else {
            //定向通知（DEPT/USER）发布时已物化接收行，按行分页；
            //失效用户（已删/停用/过期）经EXISTS有效sys_user行过滤，不再出现在清单中
            //（无sys_user行的已删用户不命中EXISTS，逻辑删除由框架自动过滤），
            //搜索条件可选追加在同一个EXISTS子查询内（无搜索时仅保留有效性过滤）
            result = db.queryable(SysNoticeUserEntity.class)
                    .where(noticeUser -> {
                        noticeUser.noticeId().eq(noticeId);
                        noticeUser.expression().exists(db.queryable(SysUserEntity.class)
                                .where(user -> {
                                    user.id().eq(noticeUser.userId());
                                    user.enable().eq(true);
                                    user.or(() -> {
                                        user.overdueTime().isNull();
                                        user.overdueTime().gt(now);
                                    });
                                    if (account != null) {
                                        user.account().like(account);
                                    }
                                    if (name != null) {
                                        user.name().like(name);
                                    }
                                }));
                    })
                    .orderBy(noticeUser -> {
                        //未读在前，已读按阅读时间倒序，id兜底保证分页稳定
                        noticeUser.isRead().asc();
                        noticeUser.readTime().desc();
                        noticeUser.id().desc();
                    })
                    .select(noticeUser -> Select.of(NoticeRecipientDTO.class,
                            noticeUser.userId().as(NoticeRecipientDTO.Fields.userId),
                            noticeUser.isRead().as(NoticeRecipientDTO.Fields.read),
                            noticeUser.readTime()))
                    .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        }
        var rows = result.getData();
        if (ListUtils.isNotEmpty(rows)) {
            var userIds = rows.stream().map(NoticeRecipientDTO::getUserId).toList();
            //复用getByIds批量回填账号/姓名/部门名（用户经岗位多对多关联部门，项目统一两段式回填）
            var userMap = userService.getByIds(userIds, null).stream()
                    .collect(Collectors.toMap(SimpleSysUserDTO::getId, user -> user, (a, _) -> a));
            rows.forEach(row -> {
                var user = userMap.get(row.getUserId());
                if (user != null) {
                    row.setAccount(user.getAccount());
                    row.setName(user.getName());
                    row.setDeptNames(user.getDeptNames());
                }
            });
            if (isPublic) {
                //全员公告只有已读过才有接收行，按当前页用户回填阅读时间（read已SQL投影）
                var readTimeMap = new HashMap<Long, LocalDateTime>();
                db.queryable(SysNoticeUserEntity.class)
                        .where(noticeUser -> {
                            noticeUser.noticeId().eq(noticeId);
                            noticeUser.userId().in(userIds);
                            noticeUser.isRead().eq(true);
                        }).toList()
                        .forEach(noticeUser -> readTimeMap.put(noticeUser.getUserId(), noticeUser.getReadTime()));
                rows.forEach(row -> row.setReadTime(readTimeMap.get(row.getUserId())));
            }
        }
        return result;
    }

    @Override
    public SysNoticeDetailDTO getDetail(@NotNull(message = "id不能为空") Long id,
                                        @NotNull(message = "userId不能为空") Long userId,
                                        Boolean edit) {
        //仅“显式编辑意图+有编辑权限”才走编辑分支（跳过可见性、不自动标已读）；
        //管理员普通查看与普通用户一致：正常可见性+自动标已读（修复admin查看永不标已读的问题）
        var editMode = Boolean.TRUE.equals(edit) && AuthSupport.hasPerm(Perms.NOTICE_EDIT);
        var detail = query()
                //联sys_user/sys_admin直出操作人展示名（与列表同一套联表），IGNORE_DELETED临时解除sys_user逻辑删除过滤（见getPageList注释）
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                .leftJoin(SysUserEntity.class, (notice, user) -> user.id().eq(notice.updateBy().nullOrDefault(notice.createBy())))
                .leftJoin(SysAdminEntity.class, (notice, _, admin) -> admin.id().eq(notice.updateBy().nullOrDefault(notice.createBy())))
                .where((notice, _, _) -> {
                    notice.id().eq(id);
                    //enable 过滤只属于普通查看口径：编辑分支必须能打开已停用的通知，否则误停用后
                    //任何账号（含超管）都取不到行，只能改库恢复
                    if (!editMode) {
                        notice.enable().eq(true);
                        visibleWhere(notice, userId);
                    }
                })
                .select((notice, user, admin) -> Select.of(SysNoticeDetailDTO.class,
                        notice.FETCHER.id().type().title().content().routePath().scopeType().scopeIds()
                                .urgent().urgentExp().top().topSort().enable().isPublic(),
                        operatorUserProjection(notice, user, admin, SysNoticeDetailDTO.Fields.user),
                        operatorTimeProjection(notice, SysNoticeDetailDTO.Fields.time)))
                .firstOrNull();
        if (detail != null && !editMode) {
            self.setAsRead(id, userId);//详情查看后自动标已读（幂等），编辑场景不触发
        }
        //编辑场景：从scopeIds还原接收人ID，供前端回显
        if (detail != null && editMode && detail.getScopeIds() != null) {
            var ids = Arrays.stream(detail.getScopeIds().split(","))
                    .map(String::trim).filter(s -> !s.isEmpty())
                    .map(Long::valueOf).toList();
            if (detail.getScopeType() == NoticeScopeType.DEPT) {
                detail.setDeptIds(ids);
            } else if (detail.getScopeType() == NoticeScopeType.USER) {
                detail.setUserIds(ids);
            }
            detail.setScopeIds(null); //内部字段，不暴露给前端
        }
        return detail;
    }

    @Override
    public List<SysNoticeListDTO> getLatestList(NoticeSortQuery query,
                                                @NotNull(message = "数量不能为空")
                                                @Min(value = 1, message = "数量最低为1") Integer num) {
        var userId = AuthSupport.getLoginIdNotNull();
        return query()
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                .leftJoin(SysUserEntity.class, (notice, user) -> user.id().eq(notice.updateBy().nullOrDefault(notice.createBy())))
                .leftJoin(SysAdminEntity.class, (notice, _, admin) -> admin.id().eq(notice.updateBy().nullOrDefault(notice.createBy())))
                .whereObject(query != null, query)
                .where((notice, _, _) -> visibleWhere(notice, userId))
                .orderByObject(query != null && query.getSortParam() != null, query == null ? null : query.getSortParam())
                .orderBy(query == null || query.getSortParam() == null, (notice, _, _) -> {
                    notice.top().desc();
                    notice.topSort().asc();
                    notice.createTime().desc();
                }).select((notice, user, admin) -> Select.of(SysNoticeListDTO.class, listProjection(notice, user, admin, userId)))
                .limit(num)
                .toList();
    }

    @Override
    @Transaction
    public void sendNotice(@Validated @NotNull(message = "数据不能为空") SysNoticeDTO dto) {
        //默认值
        if (dto.getUrgent() == null) {
            dto.setUrgent(false);
        }
        if (dto.getTop() == null) {
            dto.setTop(false);
        }
        if (dto.getTopSort() == null) {
            dto.setTopSort(0);
        }
        if (dto.getEnable() == null) {
            dto.setEnable(true);
        }
        //来源默认人工发送：流程脚本推送站内消息时显式置为FLOW；编辑场景在下方沿用库中原值
        if (dto.getId() == null && dto.getSource() == null) {
            dto.setSource(NoticeSource.MANUAL);
        }
        //接收范围类型默认按是否公开推导
        if (dto.getScopeType() == null) {
            dto.setScopeType(dto.getIsPublic() == Boolean.TRUE ? NoticeScopeType.ALL : NoticeScopeType.USER);
        }
        //全员(ALL)范围即视为公开，避免scopeType=ALL而isPublic=false时误报"接收人不能为空"
        if (dto.getScopeType() == NoticeScopeType.ALL) {
            dto.setIsPublic(true);
        }
        if (dto.getIsPublic() == null) {
            dto.setIsPublic(dto.getScopeType() == NoticeScopeType.ALL);
        }
        //消息通知必须指定具体接收人（在scopeType推导完成后校验，避免scopeType缺省被推导为ALL而绕过）
        AssertUtils.isTrue(dto.getType() != NoticeType.MESSAGE || dto.getScopeType() != NoticeScopeType.ALL,
                "消息通知必须指定接收部门或接收人员");
        //编辑场景（id非空）接收范围不可变：类型/发布范围/接收部门/人员均不允许修改（addOrUpdate已校验），
        //仅更新主表，保留原scopeIds与接收行（重建接收行会物理删除sys_notice_user，已读记录将丢失）
        var isNew = dto.getId() == null;
        //接收人仅新增场景解析（编辑场景接收人不变）
        List<Long> recipientIds = isNew ? resolveRecipients(dto) : null;
        //正文为内容型字段（富文本产生，存在页面/推送多个渲染出口）：写入即净化，
        //覆盖人工发送与管理界面编辑两个入口，脚本推送（FlowScriptAssistant）与安全告警同样汇聚到本方法
        dto.setContent(contentSanitizer.sanitize(ContentKind.HTML, dto.getContent()));
        var entity = dto.toEntity();
        //编辑场景的当前接收人（enable等可编辑字段会影响未读数，用于未读数缓存失效；新增为空列表）
        var oldRecipientIds = isNew ? List.<Long>of()
                : db.queryable(SysNoticeUserEntity.class)
                .where(noticeUser -> noticeUser.noticeId().eq(entity.getId()))
                .select(noticeUser -> noticeUser.userId())
                .toList();
        if (isNew) {
            //scopeIds存原始ID（不展开），用于编辑时还原接收人
            if (dto.getScopeType() == NoticeScopeType.DEPT) {
                entity.setScopeIds(dto.getDeptIds().stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse(null));
            } else if (dto.getScopeType() == NoticeScopeType.USER) {
                entity.setScopeIds(dto.getUserIds().stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse(null));
            } else {
                entity.setScopeIds(null);
            }
        } else {
            //接收范围不可变：保留原scopeIds
            var dbNotice = queryById(entity.getId());
            AssertUtils.notNull(dbNotice, "ID[" + entity.getId() + "]不存在");
            entity.setScopeIds(dbNotice.getScopeIds());
            //来源同样不可变，否则编辑一次就会让该条在通知管理列表中凭空出现或消失
            entity.setSource(dbNotice.getSource());
        }
        //compId/createBy/createTime等审计字段由EasyQueryInterceptor从登录上下文自动填充，无需手动设置
        if (isNew) {
            entity.setId(IdUtils.getId());
            dto.setId(entity.getId());
            insert(entity);
        } else {
            update(entity);
        }
        //物化接收记录（仅新增；公开的全员通知不落记录）
        if (isNew && !dto.getIsPublic()) {
            AssertUtils.isTrue(!recipientIds.isEmpty(), "接收人不能为空");
            materializeRecipients(entity.getId(), recipientIds);
        }
        if (dto.getUrgent()) {//紧急通知，写入缓存
            createUrgentNoticeCache(dto);
        } else {
            removeUrgentNoticeCache(entity.getId());
        }
        //未读数缓存失效（移至事务提交后执行，防脏回填窗口，见afterTranCommit）：
        //定向通知接收人已知（新增=新接收人，编辑=当前接收人），物理精确清除；
        //全员公告不物化接收行、无法枚举接收人，前移版本戳使所有旧版本key自然miss
        afterTranCommit(() -> {
            if (dto.getIsPublic()) {
                bumpUnreadCountVersion();
            } else {
                removeUnreadCountCache(isNew ? recipientIds : oldRecipientIds);
            }
        });
    }

    @Override
    @Lock(LockKey.NOTICE_EDIT)
    public void addOrUpdate(@Validated @NotNull(message = "数据不能为空") SysNoticeDTO dto) {
        var isNew = dto.getId() == null;
        //来源由服务端按入口判定，不接受前端传值（管理界面发出的都是人工发送）
        if (isNew) {
            dto.setSource(NoticeSource.MANUAL);
        }
        SysNoticeDTO dbNotice = null;
        if (!isNew) {
            dbNotice = query().whereById(dto.getId()).select(SysNoticeDTO.class).firstOrNull();
            AssertUtils.notNull(dbNotice, "ID[" + dto.getId() + "]不存在");
            //前端编辑时禁止修改类型/发布范围，前端限制不可信，后端同样强制：
            //type必填（@NotNull），篡改直接拒绝；scopeType/isPublic未传（null）才容忍回填，传了必须与库一致
            AssertUtils.isTrue(dto.getType() == dbNotice.getType(), "编辑时不允许修改通知类型");
            if (dto.getScopeType() != null) {
                AssertUtils.isTrue(dto.getScopeType() == dbNotice.getScopeType(), "编辑时不允许修改发布范围");
            } else {
                dto.setScopeType(dbNotice.getScopeType());
            }
            if (dto.getIsPublic() != null) {
                AssertUtils.isTrue(Objects.equals(dto.getIsPublic(), dbNotice.getIsPublic()), "编辑时不允许修改发布范围");
            } else {
                dto.setIsPublic(dbNotice.getIsPublic());
            }
            //DEPT/USER范围下接收部门/人员列表同样不可改：传了必须与库中scopeIds无序集合相等
            //（前端回显后原样提交不受影响），篡改拒绝；列表仅用于此处校验，编辑一律保留原接收记录
            if (dbNotice.getScopeType() == NoticeScopeType.DEPT && ListUtils.isNotEmpty(dto.getDeptIds())) {
                AssertUtils.isTrue(parseScopeIds(dbNotice.getScopeIds()).equals(new HashSet<>(dto.getDeptIds())),
                        "编辑时不允许修改接收部门");
            }
            if (dbNotice.getScopeType() == NoticeScopeType.USER && ListUtils.isNotEmpty(dto.getUserIds())) {
                AssertUtils.isTrue(parseScopeIds(dbNotice.getScopeIds()).equals(new HashSet<>(dto.getUserIds())),
                        "编辑时不允许修改接收人员");
            }
        }
        self.sendNotice(dto);
        if (!isNew && dbNotice.getEnable() && dbNotice.getUrgent()
                && (!dto.getEnable() || !dto.getUrgent())) {//由启用紧急通知改成停用或非紧急
            removeUrgentNoticeCache(dto.getId());
        }
    }

    @Override
    @Lock(LockKey.NOTICE_EDIT)
    public void changeStatus(@NotNull(message = "id不能为空") Long id,
                             @NotNull(message = "是否启用不能为空") Boolean enable) {
        //先查出通知（判存在+取isPublic/urgent），供紧急通知缓存与未读数缓存失效使用
        var dbNotice = query().whereById(id).select(SysNoticeDTO.class).firstOrNull();
        AssertUtils.notNull(dbNotice, "ID[" + id + "]不存在");
        updatable()
                .setColumns(notice -> notice.enable().set(enable))
                .whereById(id)
                .executeRows();
        if (!enable) {
            removeUrgentNoticeCache(id);
        } else if (dbNotice.getUrgent()) {//是紧急通知
            createUrgentNoticeCache(dbNotice);
        }
        //启用状态影响未读数：清除接收人缓存；全员公告由版本戳整体失效（均移至事务提交后，无事务时立即执行）
        afterTranCommit(() -> removeUnreadCountCache(id, Boolean.TRUE.equals(dbNotice.getIsPublic())));
    }

    @Override
    @Lock(LockKey.NOTICE_EDIT)
    public void delete(@NotNull(message = "id不能为空") Long id) {
        var notice = query().whereById(id).select(SysNoticeDTO.class).firstOrNull();
        AssertUtils.notNull(notice, "ID[" + id + "]不存在");
        if (notice.getEnable() && notice.getUrgent()) {
            removeUrgentNoticeCache(id);
        }
        deleteById(id);
        //删除影响未读数，清除接收人缓存；全员公告由版本戳整体失效（均移至事务提交后，无事务时立即执行）
        afterTranCommit(() -> removeUnreadCountCache(id, Boolean.TRUE.equals(notice.getIsPublic())));
    }

    @Override
    @Lock(LockKey.NOTICE_USER_EDIT)
    public void setAsRead(@NotNull(message = "noticeId不能为空") Long noticeId,
                          @NotNull(message = "userId不能为空") Long userId) {
        var notice = query().whereById(noticeId).firstOrNull();
        AssertUtils.notNull(notice, "通知不存在");
        AssertUtils.isTrue(Boolean.TRUE.equals(notice.getEnable()), "通知不存在");
        AssertUtils.isTrue(userService.isSuperAdmin(userId) || db.queryable(SysUserEntity.class).whereById(userId).any(), "userId[" + userId + "]不存在");
        //可见性判定：公开通知任何人可标已读；定向通知必须已存在本人接收行（接收行只由发布/物化流程写入，
        //用户侧不允许补插，避免自建接收行越权阅读定向通知）
        var visible = Boolean.TRUE.equals(notice.getIsPublic())
                || db.queryable(SysNoticeUserEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(
                        EasyQueryConfigType.IGNORE_DELETED, List.of(SysNoticeUserEntity.class))))
                .where(noticeUser -> {
                    noticeUser.noticeId().eq(noticeId);
                    noticeUser.userId().eq(userId);
                }).any();
        AssertUtils.isTrue(visible, "通知不存在");
        //upsert：存在则更新已读，不存在则插入（仅公开通知会走到插入）；
        //冲突更新带deleted：历史编辑逻辑可能逻辑删除过接收行（deleted=1仍占唯一键），用户阅读即复活该行
        var nu = new SysNoticeUserEntity();
        nu.setId(IdUtils.getId());
        nu.setNoticeId(noticeId);
        nu.setUserId(userId);
        nu.setIsRead(true);
        nu.setReadTime(LocalDateTime.now());
        db.insertable(nu)
                .onConflictThen((SysNoticeUserEntityProxy o) -> o.FETCHER.isRead().readTime().deleted())
                .executeRows();
        //未读数变化，清除该用户缓存（getDetail自动标已读走self.setAsRead，天然被此清除覆盖）；
        //本方法无@Transaction（单SQL自动提交，无脏回填窗口），包装afterTranCommit后无事务时立即执行、
        //若未来被外层事务包裹则自动降级为提交后失效，防御性统一
        afterTranCommit(() -> removeUnreadCountCache(userId));
    }

    @Override
    public void markFlowTodoReadByTask(Long userId, Long taskId) {
        if (userId == null || taskId == null) {
            return;
        }
        markFlowTodoRead(userId, query()
                .where(notice -> notice.flowTaskId().eq(taskId))
                .select(notice -> notice.id())
                .toList());
    }

    @Override
    public void markFlowTodoReadByInstance(Long userId, Long instanceId) {
        if (userId == null || instanceId == null) {
            return;
        }
        markFlowTodoRead(userId, query()
                .where(notice -> notice.flowInstanceId().eq(instanceId))
                .select(notice -> notice.id())
                .toList());
    }

    @Override
    @Transaction
    public void revokeFlowMessagesByTasks(List<Long> taskIds) {
        if (ListUtils.isEmpty(taskIds)) {
            return;
        }
        boolean removed = false;
        for (var batch : ListUtils.splitList(taskIds, 500)) {
            //只撤回流程自动推送的任务类消息；人工发送的公告/消息不关联任务，天然不受影响
            var noticeIds = query()
                    .where(notice -> {
                        notice.source().eq(NoticeSource.FLOW);
                        notice.flowTaskId().in(batch);
                    })
                    .select(notice -> notice.id())
                    .toList();
            for (var noticeBatch : ListUtils.splitList(noticeIds, 500)) {
                //接收行不随主表级联，须显式清理
                db.deletable(SysNoticeUserEntity.class)
                        .where(noticeUser -> noticeUser.noticeId().in(noticeBatch))
                        .executeRows();
                db.deletable(SysNoticeEntity.class)
                        .where(notice -> notice.id().in(noticeBatch))
                        .executeRows();
                removed = true;
            }
        }
        if (!removed) {
            return;
        }
        //受影响用户不可枚举（流程消息定向推送），版本戳整体失效；无事务包裹时提交后立即执行
        afterTranCommit(this::bumpUnreadCountVersion);
    }

    /**
     * 批量置读当前用户在指定消息上的未读接收行（幂等，无变更时不触发缓存清除）
     *
     * @param userId    用户ID
     * @param noticeIds 消息ID列表（为空时不处理）
     */
    private void markFlowTodoRead(Long userId, List<Long> noticeIds) {
        if (ListUtils.isEmpty(noticeIds)) {
            return;
        }
        var now = LocalDateTime.now();
        boolean changed = false;
        for (var batch : ListUtils.splitList(noticeIds, 500)) {
            var rows = db.updatable(SysNoticeUserEntity.class)
                    .setColumns(noticeUser -> {
                        noticeUser.isRead().set(true);
                        noticeUser.readTime().set(now);
                    })
                    .where(noticeUser -> {
                        noticeUser.userId().eq(userId);
                        noticeUser.noticeId().in(batch);
                        noticeUser.isRead().eq(false);
                    })
                    .executeRows();
            changed = changed || rows > 0;
        }
        if (changed) {
            afterTranCommit(() -> removeUnreadCountCache(userId));
        }
    }

    @Override
    @Lock(LockKey.NOTICE_USER_EDIT)
    @Transaction
    public void setAllAsRead(@NotNull(message = "类型不能为空") NoticeType type,
                             @NotNull(message = "用户ID不能为空") Long userId) {
        AssertUtils.isTrue(userService.isSuperAdmin(userId) || db.queryable(SysUserEntity.class).whereById(userId).any(), "用户ID[" + userId + "]不存在");
        var now = LocalDateTime.now();
        //1.公开且本人尚无接收行的通知：补插已读记录
        var publicNoticeIds = query()
                .where(notice -> {
                    notice.enable().eq(true);
                    notice.type().eq(type);
                    notice.isPublic().eq(true);
                    notice.expression().notExists(db.queryable(SysNoticeUserEntity.class)
                            .where(noticeUser -> {
                                noticeUser.userId().eq(userId);
                                noticeUser.noticeId().eq(notice.id());
                            }));
                })
                .select(notice -> notice.id())
                .toList();
        if (!publicNoticeIds.isEmpty()) {
            var list = new ArrayList<SysNoticeUserEntity>(publicNoticeIds.size());
            publicNoticeIds.forEach(noticeId -> {
                var nu = new SysNoticeUserEntity();
                nu.setId(IdUtils.getId());
                nu.setNoticeId(noticeId);
                nu.setUserId(userId);
                nu.setIsRead(true);
                nu.setReadTime(now);
                list.add(nu);
            });
            //分批插入，避免单批过大；冲突更新带deleted：历史编辑逻辑可能残留逻辑删除行（deleted=1仍占唯一键），复活并标已读
            ListUtils.splitList(list, 500).forEach(batch -> db.insertable(batch)
                    .onConflictThen((SysNoticeUserEntityProxy o) -> o.FETCHER.isRead().readTime().deleted())
                    .batch().executeRows());
        }
        //2.本人已存在的未读接收行（定向通知发布时物化的is_read=false行）：更新为已读
        var unreadRows = db.queryable(SysNoticeUserEntity.class)
                .where(noticeUser -> {
                    noticeUser.userId().eq(userId);
                    noticeUser.isRead().eq(false);
                    noticeUser.expression().exists(db.queryable(SysNoticeEntity.class)
                            .where(notice -> {
                                notice.id().eq(noticeUser.noticeId());
                                notice.enable().eq(true);
                                notice.type().eq(type);
                            }));
                })
                .toList();
        if (!unreadRows.isEmpty()) {
            unreadRows.forEach(nu -> {
                nu.setIsRead(true);
                nu.setReadTime(now);
            });
            //分批更新，避免单批过大
            ListUtils.splitList(unreadRows, 500).forEach(batch -> db.updatable(batch).batch().executeRows());
        }
        //未读数变化，清除该用户缓存（DTO为公告+消息两计数整体，整体清除由下次轮询回源重算）；
        //本方法有@Transaction，清除必须移至提交后执行，否则提交前miss回源会读到旧数据回填、提交后脏值最长存活一个TTL不自愈
        afterTranCommit(() -> removeUnreadCountCache(userId));
    }

    @Override
    public void clearFlowMessages(@NotNull(message = "days不能为null") @Min(value = 1, message = "days至少为1") Integer days) {
        var deadline = LocalDateTime.now().minusDays(days);
        //先收集过期流程消息ID：流程脚本推送量大，禁止无界单条DELETE，收集后分批处理
        var noticeIds = query()
                .where(notice -> {
                    notice.source().eq(NoticeSource.FLOW);
                    notice.createTime().le(deadline);
                })
                .select(notice -> notice.id())
                .toList();
        if (noticeIds.isEmpty()) {
            return;
        }
        //接收行不随主表级联，须显式清理（流程消息scopeType恒为USER，必物化接收行）
        for (var batch : ListUtils.splitList(noticeIds, 500)) {
            db.deletable(SysNoticeUserEntity.class)
                    .where(noticeUser -> noticeUser.noticeId().in(batch))
                    .executeRows();
            db.deletable(SysNoticeEntity.class)
                    .where(notice -> notice.id().in(batch))
                    .executeRows();
        }
        //受影响用户不可枚举（流程消息定向推送），前移未读数版本戳整体失效；无事务包裹时afterTranCommit立即执行
        afterTranCommit(this::bumpUnreadCountVersion);
    }

    /**
     * 可见性条件：公开的通知 或 本人有接收记录
     */
    protected void visibleWhere(SysNoticeEntityProxy notice, Long userId) {
        notice.or(() -> {
            notice.isPublic().eq(true);
            notice.expression().exists(db.queryable(SysNoticeUserEntity.class)
                    .where(noticeUser -> {
                        noticeUser.userId().eq(userId);
                        noticeUser.noticeId().eq(notice.id());
                    }));
        });
    }

    /**
     * trim后空串视为null（搜索参数通用处理）
     */
    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /**
     * 列表投影（不含content长文本）；user/time由联表投影直出，无额外查询（与详情的投影规则一致）
     *
     * @param userId 当前用户ID，null时不投影已读状态（管理列表无个人阅读语义）
     */
    protected SQLSelectAsExpression[] listProjection(SysNoticeEntityProxy notice, SysUserEntityProxy user,
                                                     SysAdminEntityProxy admin, Long userId) {
        var projections = new ArrayList<SQLSelectAsExpression>();
        projections.add(notice.FETCHER.id().type().title().routePath().scopeType()
                .urgent().urgentExp().top().topSort().enable().isPublic());
        projections.add(operatorUserProjection(notice, user, admin, SysNoticeListDTO.Fields.user));
        projections.add(operatorTimeProjection(notice, SysNoticeListDTO.Fields.time));
        if (userId != null) {
            //read = EXISTS(sys_notice_user中user_id=当前用户 AND notice_id=该条 AND is_read=true)，
            //与getUnreadCount的notExists未读判定完全互补；exists()返回void仅能用于条件，故用caseWhen包装投影
            projections.add(notice.expression()
                    .caseWhen(() -> notice.expression().exists(db.queryable(SysNoticeUserEntity.class)
                            .where(noticeUser -> {
                                noticeUser.userId().eq(userId);
                                noticeUser.noticeId().eq(notice.id());
                                noticeUser.isRead().eq(true);
                            })))
                    .then(true)
                    .elseEnd(false)
                    .as(SysNoticeListDTO.Fields.read));
        }
        return projections.toArray(SQLSelectAsExpression[]::new);
    }

    /**
     * 操作人展示名投影：联表命中优先（sys_user与sys_admin的ID均为雪花ID全局唯一，至多命中其一），
     * sys_user侧含已删除用户（查询链已configure IGNORE_DELETED临时解除其逻辑删除过滤），已删除的按LogService惯例追加“(已删除)”；均未命中则null（LEFT JOIN列全空时stringFormat结果即null）
     */
    protected SQLSelectAsExpression operatorUserProjection(SysNoticeEntityProxy notice, SysUserEntityProxy user,
                                                           SysAdminEntityProxy admin, String propertyName) {
        return notice.expression().caseWhen(() -> user.id().isNotNull())
                //已删除的追加“(已删除)”后缀；嵌套caseWhen经elseEnd收口后即为AnyTypeExpression，可直接作为then/elseEnd参数并链.as()
                .then(user.expression().caseWhen(() -> user.deleted().eq(true))
                        .then(user.expression().stringFormat("{0}({1})(已删除)", user.account(), user.name()))
                        .elseEnd(user.expression().stringFormat("{0}({1})", user.account(), user.name())))
                .elseEnd(admin.expression().caseWhen(() -> admin.id().isNotNull())
                        .then(admin.expression().stringFormat("{0}({1})", admin.account(), admin.name()))
                        .elseEnd(null))
                .as(propertyName);
    }

    /**
     * 最后操作时间投影：update_time（为空则create_time）
     */
    protected SQLSelectAsExpression operatorTimeProjection(SysNoticeEntityProxy notice, String propertyName) {
        return notice.expression()
                .caseWhen(() -> notice.updateTime().isNull())
                .then(notice.createTime())
                .elseEnd(notice.updateTime())
                .as(propertyName);
    }

    /**
     * 解析库中scopeIds（逗号分隔）为ID集合，供编辑时接收人不可变校验做无序相等比较（与getDetail编辑模式还原接收人的解析规则一致）
     */
    protected Set<Long> parseScopeIds(String scopeIds) {
        if (scopeIds == null || scopeIds.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(scopeIds.split(","))
                .map(String::trim).filter(s -> !s.isEmpty())
                .map(Long::valueOf)
                .collect(Collectors.toSet());
    }

    /**
     * 按接收范围解析接收人ID列表
     */
    protected List<Long> resolveRecipients(SysNoticeDTO dto) {
        if (dto.getScopeType() == NoticeScopeType.ALL) {//全员公开，不物化接收记录
            return List.of();
        }
        List<Long> userIds;
        if (dto.getScopeType() == NoticeScopeType.DEPT) {
            AssertUtils.isTrue(ListUtils.isNotEmpty(dto.getDeptIds()), "接收部门不能为空");
            var userQuery = new UserListQuery();
            userQuery.setDeptIds(dto.getDeptIds());
            userQuery.setIncludeSub(true);//包含子部门
            userQuery.setEnable(true);//仅启用的用户
            userIds = userService.getSimpleList(userQuery).stream()
                    .map(SimpleSysUserDTO::getId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
        } else {
            userIds = dto.getUserIds();
        }
        return userIds == null ? List.of() : userIds.stream().filter(Objects::nonNull).distinct().toList();
    }

    /**
     * 批量物化接收记录（500/批）
     */
    protected void materializeRecipients(Long noticeId, List<Long> userIds) {
        var list = new ArrayList<SysNoticeUserEntity>(userIds.size());
        userIds.forEach(uid -> {
            var nu = new SysNoticeUserEntity();
            nu.setId(IdUtils.getId());
            nu.setNoticeId(noticeId);
            nu.setUserId(uid);
            nu.setIsRead(false);
            list.add(nu);
        });
        //冲突更新带deleted：历史编辑逻辑可能残留逻辑删除行（deleted=1仍占唯一键），复活且is_read重置为false（新一轮通知重置未读，与重新物化语义一致）
        ListUtils.splitList(list, 500).forEach(batch -> db.insertable(batch)
                .onConflictThen((SysNoticeUserEntityProxy o) -> o.FETCHER.isRead().readTime().deleted())
                .batch().executeRows());
    }

    /**
     * 未读数缓存key（版本拼在key里，bump后旧版本key自然miss，靠TTL自然淘汰）
     */
    protected String unreadCountCacheKey(Long userId, String version) {
        return CacheKey.NOTICE_UNREAD_COUNT + userId + ":v" + version;
    }

    /**
     * 回源查询未读数并写入缓存
     */
    protected NoticeUnreadCountDTO loadAndStoreUnreadCount(Long userId, String version) {
        var result = loadUnreadCount(userId);
        cacheService.store(unreadCountCacheKey(userId, version), result, UNREAD_COUNT_CACHE_SECONDS);
        return result;
    }

    /**
     * 回源查询未读数：拆为两条简单count查询（公告+消息各一条），
     * 可见=公开或本人有接收行，未读=本人无is_read=true接收行
     */
    protected NoticeUnreadCountDTO loadUnreadCount(Long userId) {
        var result = new NoticeUnreadCountDTO();
        //公告未读数
        result.setAnnouncementCount(countUnread(userId, NoticeType.ANNOUNCEMENT));
        //消息未读数
        result.setMessageCount(countUnread(userId, NoticeType.MESSAGE));
        return result;
    }

    /**
     * 单类型未读数count查询：可见（公开 OR 本人有接收行）且未读（本人无is_read=true接收行）
     */
    private long countUnread(Long userId, NoticeType type) {
        return query()
                .where(notice -> {
                    notice.enable().eq(true);
                    notice.type().eq(type);
                    visibleWhere(notice, userId);
                    notice.expression().notExists(db.queryable(SysNoticeUserEntity.class)
                            .where(noticeUser -> {
                                noticeUser.userId().eq(userId);
                                noticeUser.noticeId().eq(notice.id());
                                noticeUser.isRead().eq(true);
                            }));
                })
                .count();
    }

    /**
     * 清除指定用户的未读数缓存（单用户写路径：setAsRead/setAllAsRead），通配清除所有版本
     */
    protected void removeUnreadCountCache(Long userId) {
        cacheService.removeKeys(CacheKey.NOTICE_UNREAD_COUNT + userId + ":*");
    }

    /**
     * 批量清除用户的未读数缓存（接收人已知：发布定向通知的新接收人、编辑定向通知的当前接收人）
     */
    protected void removeUnreadCountCache(Collection<Long> userIds) {
        if (ListUtils.isNotEmpty(userIds)) {
            cacheService.removeKeys(userIds.stream()
                    .map(uid -> CacheKey.NOTICE_UNREAD_COUNT + uid + ":*").toList());
        }
    }

    /**
     * 清除指定通知接收人的未读数缓存（删除/停用/启用通知）；
     * 全员公告不物化接收行、无法枚举接收人，前移版本戳使所有旧版本key自然miss
     */
    protected void removeUnreadCountCache(Long noticeId, boolean isPublic) {
        if (isPublic) {
            bumpUnreadCountVersion();
        }
        //定向通知：精确清除接收人缓存（key含版本号，通配清除所有版本）
        var recipientIds = db.queryable(SysNoticeUserEntity.class)
                .where(noticeUser -> noticeUser.noticeId().eq(noticeId))
                .select(noticeUser -> noticeUser.userId())
                .toList();
        if (ListUtils.isNotEmpty(recipientIds)) {
            cacheService.removeKeys(recipientIds.stream()
                    .map(uid -> CacheKey.NOTICE_UNREAD_COUNT + uid + ":*").toList());
        }
    }

    /**
     * 未读数缓存全局版本戳（值=毫秒时间戳，逻辑单调自增）；
     * miss（首次访问/过期/被逐出）自愈为"0"，仅引发一次回源，无脏数据
     */
    protected String getUnreadCountVersion() {
        var version = cacheService.getString(CacheKey.NOTICE_UNREAD_VERSION);
        return version == null ? "0" : version;
    }

    /**
     * 未读数缓存版本戳前移（覆盖写当前时间戳）：影响不可枚举人群的事件（全员公告发布/删除/停用）时调用，
     * 仅在事务提交后执行（见afterTranCommit）；
     * 之后所有用户的旧版本key自然miss，下次轮询回源重算
     */
    protected void bumpUnreadCountVersion() {
        cacheService.store(CacheKey.NOTICE_UNREAD_VERSION, System.currentTimeMillis(), UNREAD_VERSION_CACHE_SECONDS);
    }

    /**
     * 缓存紧急通知：按「通知维度」只写一份（key 后拼接通知 ID），不随接收人数放大。
     * <p>历史实现遍历租户全部用户逐个写入 key（上万用户即上万次缓存写，Redis 下为上万次 SET，
     * 且发生在发布同步链路上），键空间也被「通知数 × 用户数」填满。改为单键后写入量降为常数，
     * 超大租户无需再设阈值；读取侧（前端轮询/详情）按 userId 判定本人是否为接收人
     * （公开通知，或 sys_notice_user 存在本人接收行）后再弹出。</p>
     *
     * @param dto 紧急通知
     */
    protected void createUrgentNoticeCache(SysNoticeDTO dto) {
        AssertUtils.notNull(dto.getUrgentExp(), "紧急通知过期时间不能为空");
        var diff = Duration.between(LocalDateTime.now(), dto.getUrgentExp()).getSeconds();
        if (diff > 0) {
            cacheService.store(CacheKey.URGENT_NOTICE + dto.getId(), dto, (int) diff);
        }
    }

    /**
     * 清除紧急通知缓存：先删通知维度的单键，再清理历史遗留的按用户维度键
     *
     * @param noticeId 通知ID
     */
    protected void removeUrgentNoticeCache(Long noticeId) {
        cacheService.remove(CacheKey.URGENT_NOTICE + noticeId);
        cacheService.removeKeys(CacheKey.URGENT_NOTICE + noticeId + ":*");
    }

    /**
     * 在事务提交后执行action（缓存失效专用，仅用于bump/精确清除等写路径）：
     * Solon无Spring式TransactionSynchronization，但有等价钩子TranListener（TranUtils.listen，since 2.5）——
     * 注册到当前事务的监听器，其afterCommit在物理Connection.commit()完成后同步回调（DbTran.commit内，
     * 仍在原请求线程、租户上下文仍在），回滚时只触发afterCompletion(STATUS_ROLLED_BACK)不触发afterCommit，
     * 正好满足"回滚不失效"；listener异常被TranListenerSet逐个吞掉记warn，此处再兑一层保证不影响业务主流程。
     * 不在事务中（单SQL已自动提交）则立即执行。
     * 为何必须延后：事务内bump/删除对缓存立即可见而DB未提交，窗口内miss回源读到未提交旧数据回填，
     * 事务提交后该脏值最长存活一个TTL(30分钟)不自愈
     */
    protected void afterTranCommit(Runnable action) {
        if (TranUtils.inTrans()) {
            TranUtils.listen(new TranListener() {
                @Override
                public void afterCommit() {
                    runCacheInvalidationQuietly(action);
                }
            });
        } else {
            runCacheInvalidationQuietly(action);
        }
    }

    /**
     * 缓存失效静默执行：失败仅记日志，不影响业务主流程（失效遗漏由TTL兜底）
     */
    protected void runCacheInvalidationQuietly(Runnable action) {
        try {
            action.run();
        } catch (Throwable e) {
            log.warn("未读数缓存失效执行失败（不影响业务主流程）", e);
        }
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysNoticeEntity.class, SysNoticeUserEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
