package com.openloom.core.service.impl.user;

import cn.hutool.core.util.ReUtil;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.basic.api.select.Query;
import com.easy.query.core.expression.lambda.SQLActionExpression1;
import com.easy.query.core.proxy.core.draft.Draft3;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.ConfigNotFoundException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.utils.*;
import com.openloom.common.annotation.Lock;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.constant.ValidMsg;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.dept.SysDeptDTO;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.file.SysFileEntity;
import com.openloom.core.domain.post.SysPostDTO;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.domain.user.*;
import com.openloom.core.domain.user.proxy.SysUserEntityProxy;
import com.openloom.core.event.user.*;
import com.openloom.core.service.*;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.ValidUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import com.openloom.core.service.auth.ITokenService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.security.LoginSecurityMonitor;
import com.openloom.core.service.post.IPostService;
import com.openloom.core.service.role.IRoleService;
import com.openloom.core.service.user.IAdminService;
import com.openloom.core.service.user.IUserService;

@Component
@Valid
@XSlf4j
public class UserService extends BaseService<SysUserEntity, SysUserEntityProxy> implements IUserService, TableSyncProvider {
    @Inject
    protected IConfigService configService;
    @Inject
    protected IPostService postService;
    @Inject
    protected IRoleService roleService;
    @Inject
    protected IAdminService adminService;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IEventBusService eventBusService;
    @Inject
    protected ITokenService tokenService;
    @Inject
    protected ILockService lockService;
    @Inject
    protected IFileService fileService;
    @Inject
    protected LoginSecurityMonitor loginSecurityMonitor;
    protected final String businessName = "用户";
    /**
     * 审批等级取值范围
     */
    private static final int MIN_APPROVAL_LEVEL = 0;
    private static final int MAX_APPROVAL_LEVEL = 999;
    /**
     * 校验上级链时最大上溯层数，超过不再继续（防止数据异常时无限上溯）
     */
    private static final int MAX_LEVEL_LINK_DEPTH = 50;
    /**
     * 管理员/超级管理员判定的缓存秒数：权限判定影响授权结果，按标签失效可能被集群下的登记表竞态漏删，
     * 故在标签失效之外再加分钟级兜底过期（10 分钟），不再使用小时级 TTL
     */
    private static final int PERM_CACHE_SECONDS = 600;

    /**
     * 新增用户
     * 如果多个账号同时新增同一个用户，但是用户名不是数据库主键，会导致逻辑上的问题，故增加了同步锁
     *
     * @param sysUser 用户
     */
    @Override
    @Transaction
    @Lock(value = LockKey.USER_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.USER_TAG)
    @SuppressWarnings("deprecation")
    public void add(@Validated @NotNull SysUserDTO sysUser) throws Exception {
        var id = AuthSupport.getCompIdNotNull();
        AssertUtils.isFalse(query(user -> user.account().toUpper().eq(sysUser.getAccount().toUpperCase())).any(),
                StringUtils.format(ValidMsg.ACCOUNT_EXIST, sysUser.getAccount()));
        // 人员类型空值与空白串按默认值归一，再校验与域用户的组合
        sysUser.setPersonType(normalizePersonType(sysUser.getPersonType(), SysUserEntity.PERSON_TYPE_INTERNAL));
        checkPersonTypeAdUser(sysUser.getPersonType(), sysUser.getAduser());
        AssertUtils.isFalse(StringUtils.isEmpty(sysUser.getPassword()) && !sysUser.getAduser(), ValidMsg.USER_ADD_PWD_EMPTY);
        // 本地密码用户（非域用户）在此解密出明文并校验强度；域用户密码由LDAP托管，pwd 保持为 null
        String pwd = null;
        if (!sysUser.getAduser()) {
            pwd = RsaUtils.isOaepMode() ? RsaUtils.decryptByPrivateKeyOaep(sysUser.getPassword()) : RsaUtils.decryptByPrivateKey(sysUser.getPassword());
            checkPwdStrength(pwd, sysUser.getAccount());
        }
        checkUser(sysUser);
        if (sysUser.getCompAdmin() == null) {
            sysUser.setCompAdmin(false);
        }
        if (sysUser.getCompAdmin()) {
            AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), ValidMsg.CURRENT_USER_CAN_NOT_EDIT_ADMIN);
        }
        // 不论前端提交的数据是否包含ID，都给它生成一个，避免前端提交的ID是错误的
        sysUser.setId(IdUtils.getId());
        //审批等级列非空，未传时按最低等级兜底
        if (sysUser.getApprovalLevel() == null) {
            sysUser.setApprovalLevel(MIN_APPROVAL_LEVEL);
        }
        checkLevelLink(sysUser);
        SysUserEntity entity = sysUser.toEntity();
        // pwd 非空即表示本次走本地密码链路，落库bcrypt哈希；域用户不写本地密码列
        if (pwd != null) {
            // bcrypt自带随机盐，盐列写固定标记（盐列NOT NULL，且Oracle中空串等价NULL）
            entity.setSalt(PasswordUtils.BCRYPT_SALT);
            entity.setPassword(PasswordUtils.encode(pwd));
        }
        entity.setCompId(id);
        // 管理员设密的非域用户标记首次登录强制修改（域用户密码走LDAP、不支持修改）
        if (!sysUser.getAduser()) {
            entity.setMustChangePwd(true);
        }
        if (insert(entity) == 0) {
            throw new InsertException();
        }
        // 发布用户新增事件（事务提交后发布，避免订阅方读到未提交数据）
        afterTranCommit(() -> eventBusService.publishAsync(new UserEvent(BusinessType.ADD, List.of(entity))));
        // 用户与岗位绑定关系
        if (sysUser.getPosts() != null && !sysUser.getPosts().isEmpty()) {
            AssertUtils.notNull(sysUser.getMainPost(), ValidMsg.MAIN_POST_EMPTY);
            var userPostList = sysUser.toUserPostEntity(postService.getListByIds(sysUser.getPosts()), sysUser.getMainPost());
            if (!userPostList.isEmpty()) {
                db.insertable(userPostList).batch().executeRows();
                afterTranCommit(() -> eventBusService.publishAsync(new UserPostEvent(BusinessType.ADD, userPostList)));
            }
        }
        // 用户与角色绑定关系
        if (sysUser.getRoles() != null && !sysUser.getRoles().isEmpty()) {
            var userRoleList = sysUser.toUserRoleEntity(roleService.getListByIds(sysUser.getRoles()));
            if (!userRoleList.isEmpty()) {
                db.insertable(userRoleList).batch().executeRows();
                afterTranCommit(() -> eventBusService.publishAsync(new UserRoleEvent(BusinessType.ADD, userRoleList)));
            }
        }
    }

    /**
     * 修改用户
     *
     * @param sysUser 用户
     */
    @Override
    @Transaction
    @Lock(value = LockKey.USER_EDIT, name = "用户信息")
    @CacheRemove(tags = CacheKey.USER_TAG)
    @SuppressWarnings("deprecation")
    public void update(@Validated @NotNull SysUserDTO sysUser) throws Exception {
        AssertUtils.notNull(sysUser.getId(), ValidMsg.ID_EMPTY);
        checkUser(sysUser);
        if (sysUser.getCompAdmin() == null) {
            sysUser.setCompAdmin(false);
        }
        // 查询数据库中的用户信息，不存在则抛出异常
        var userEntity = query().whereById(sysUser.getId()).firstOrNull();
        AssertUtils.notNull(userEntity, StringUtils.format(ValidMsg.USER_ID_NOT_EXIST, sysUser.getId()));
        // 人员类型：DTO 有值用 DTO，否则沿用库值；再校验域用户组合与登录密码边界
        var personType = normalizePersonType(sysUser.getPersonType(),
                normalizePersonType(userEntity.getPersonType(), SysUserEntity.PERSON_TYPE_INTERNAL));
        sysUser.setPersonType(personType);
        var aduser = sysUser.getAduser() != null ? sysUser.getAduser() : userEntity.getAdUser();
        sysUser.setAduser(aduser);
        checkPersonTypeAdUser(personType, aduser);
        checkPersonTypePassword(personType, userEntity.getPassword(), sysUser.getPassword(), sysUser.getAccount());
        checkLevelLink(sysUser);
        if (!Objects.equals(sysUser.getCompAdmin(), userEntity.getCompAdmin())) {
            AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), ValidMsg.CURRENT_USER_CAN_NOT_EDIT_ADMIN);
        }
        // VO转实体
        SysUserEntity entity = sysUser.toEntity();
        // 密码不为空，说明改了密码
        boolean revokeSessions = false;
        if (StringUtils.isNotEmpty(sysUser.getPassword()) && !sysUser.getAduser()) {
            // bcrypt自带随机盐，盐列写固定标记（盐列NOT NULL，且Oracle中空串等价NULL）
            entity.setSalt(PasswordUtils.BCRYPT_SALT);
            String pwd = RsaUtils.isOaepMode() ? RsaUtils.decryptByPrivateKeyOaep(sysUser.getPassword()) : RsaUtils.decryptByPrivateKey(sysUser.getPassword());
            checkPwdStrength(pwd, sysUser.getAccount());
            AssertUtils.isFalse(checkPwdRepeat(userEntity.getId(), pwd), ValidMsg.PWD_REPEAT_IN_HISTORY);
            // 设置bcrypt后的密码
            entity.setPassword(PasswordUtils.encode(pwd));
            // 当前数据库中的密码不为空则存档到历史密码表中
            savePwdToHistory(userEntity);
            // 管理员改密打标：该用户下次登录时强制修改
            entity.setMustChangePwd(true);
            // 管理员改他人密码后旧会话必须失效，否则旧token仍可继续使用
            revokeSessions = true;
        }
        // 过期时间不为空且过期时间小于当前时间或者人员被禁用
        if ((entity.getOverdueTime() != null && entity.getOverdueTime().isBefore(LocalDateTime.now())) || !sysUser.getEnable()) {
            //账号失效同样需要吊销会话
            revokeSessions = true;
        }
        // 账号被工作流等配置按业务键引用，创建后不允许修改
        if (!userEntity.getAccount().equals(sysUser.getAccount())) {
            throw new ArgumentException("用户账号创建后不允许修改");
        }
        if (entity.getPassword() == null) {
            entity.setPassword(userEntity.getPassword());
            entity.setSalt(userEntity.getSalt());
        }
        entity.setCompId(AuthSupport.getCompIdNotNull());
        updatable(entity).executeRows();
        // 改密或账号失效必须吊销该用户全部会话；事务提交后清理，避免回滚后误杀在线会话
        if (revokeSessions) {
            afterTranCommit(() -> AuthSupport.logout(entity.getId()));
        }
        // 上级与审批等级带 @UpdateIgnore（避免 Excel 导入等全量对象更新误清空），用户管理改值需显式列更新
        updatable().setColumns(user -> {
            user.parentUserId().set(sysUser.getParentUserId());
            if (sysUser.getApprovalLevel() != null) {
                user.approvalLevel().set(sysUser.getApprovalLevel());
            }
        }).whereById(entity.getId()).executeRows();
        afterTranCommit(() -> eventBusService.publishAsync(new UserEvent(BusinessType.UPDATE, List.of(entity))));
        /* 用户与岗位关联关系更新 */
        // 计算出用户与岗位关联关系列表
        lockService.tryLock(LockKey.USER_POST_EDIT, () -> {
            var newUserPostList = new ArrayList<SysUserPostEntity>();
            if (sysUser.getPosts() != null && !sysUser.getPosts().isEmpty()) {
                AssertUtils.notNull(sysUser.getMainPost(), ValidMsg.MAIN_POST_EMPTY);
                newUserPostList.addAll(sysUser.toUserPostEntity(postService.getListByIds(sysUser.getPosts()), sysUser.getMainPost()));
            }
            // 数据库中的该人员与岗位的关系列表
            var dbUserPostList = db.queryable(SysUserPostEntity.class)
                    .where(userPost -> userPost.userId().eq(sysUser.getId()))
                    .toList();
            // 要新增的人员岗位关联关系列表
            var userPostAddList = new ArrayList<SysUserPostEntity>();
            // 要删除的人员岗位关联关系列表
            var userPostDelList = new ArrayList<SysUserPostEntity>();
            // 根据新旧用户岗位关联列表计算出要删除的与要新增的
            updateUserPost(dbUserPostList, newUserPostList, userPostAddList, userPostDelList);
            if (!userPostAddList.isEmpty()) {
                db.insertable(userPostAddList).batch().executeRows();
                afterTranCommit(() -> eventBusService.publishAsync(new UserPostEvent(BusinessType.ADD, userPostAddList)));
            }
            if (!userPostDelList.isEmpty()) {
                db.deletable(userPostDelList).executeRows();
                afterTranCommit(() -> eventBusService.publishAsync(new UserPostEvent(BusinessType.DELETE, userPostDelList)));
            }
        });
        /* 用户与角色关联关系更新 */
        lockService.tryLock(LockKey.USER_ROLE_EDIT, () -> {
            var newUserRoleList = new ArrayList<SysUserRoleEntity>();
            if (sysUser.getRoles() != null && !sysUser.getRoles().isEmpty()) {
                newUserRoleList.addAll(sysUser.toUserRoleEntity(roleService.getListByIds(sysUser.getRoles())));
            }
            // 数据库中的人员与角色的关系列表
            var dbUserRoleList = db.queryable(SysUserRoleEntity.class)
                    .where(userRole -> userRole.userId().eq(sysUser.getId()))
                    .toList();
            // 要新增的人员角色关联关系列表
            var userRoleAddList = new ArrayList<SysUserRoleEntity>();
            // 要删除的人员角色关联关系列表
            var userRoleDelList = new ArrayList<SysUserRoleEntity>();
            // 根据新旧用户角色关联列表计算出要删除的与要新增的
            updateUserRole(dbUserRoleList, newUserRoleList, userRoleAddList, userRoleDelList);
            if (!userRoleAddList.isEmpty()) {
                db.insertable(userRoleAddList).batch().executeRows();
                afterTranCommit(() -> eventBusService.publishAsync(new UserRoleEvent(BusinessType.ADD, userRoleAddList)));
            }
            if (!userRoleDelList.isEmpty()) {
                db.deletable(userRoleDelList).executeRows();
                afterTranCommit(() -> eventBusService.publishAsync(new UserRoleEvent(BusinessType.DELETE, userRoleDelList)));
            }
        });
        AuthSupport.mutateUserInfo(sysUser.getId(), userInfo -> {
            if (userInfo == null) {
                return null;
            }
            userInfo.setUserName(sysUser.getAccount());
            userInfo.setName(sysUser.getName());
            userInfo.setCompAdmin(sysUser.getCompAdmin());
            return userInfo;
        });
    }

    /**
     * 受控变更用户岗位（审批回写专用）：完整集替换，锁/缓存失效/事件与人工编辑同链路
     *
     * @param userId     用户ID
     * @param postIds    目标岗位ID全集（空集=清空岗位）
     * @param mainPostId 主岗位ID（postIds 非空时必填且必须属于 postIds）
     */
    @Override
    @Transaction
    @Lock(value = LockKey.USER_EDIT, name = "用户信息")
    @CacheRemove(tags = CacheKey.USER_TAG)
    public void changeUserPosts(@NotNull(message = ValidMsg.USER_ID_CAN_NOT_BE_NULL) Long userId,
                                List<Long> postIds, Long mainPostId) {
        AssertUtils.isTrue(query().whereById(userId).any(), StringUtils.format(ValidMsg.USER_ID_NOT_EXIST, userId));
        lockService.tryLock(LockKey.USER_POST_EDIT, () -> {
            var newUserPostList = new ArrayList<SysUserPostEntity>();
            if (ListUtils.isNotEmpty(postIds)) {
                var targetPostIds = postIds.stream().distinct().toList();
                AssertUtils.notNull(mainPostId, ValidMsg.MAIN_POST_EMPTY);
                AssertUtils.isTrue(targetPostIds.contains(mainPostId), "主岗位必须属于所选岗位");
                AssertUtils.isTrue(postService.getListByIds(targetPostIds).size() == targetPostIds.size(),
                        "存在无效的岗位ID");
                for (var postId : targetPostIds) {
                    var userPost = new SysUserPostEntity();
                    userPost.setUserId(userId);
                    userPost.setPostId(postId);
                    userPost.setMainPost(postId.equals(mainPostId));
                    newUserPostList.add(userPost);
                }
            }
            var dbUserPostList = db.queryable(SysUserPostEntity.class)
                    .where(userPost -> userPost.userId().eq(userId)).toList();
            var addList = new ArrayList<SysUserPostEntity>();
            var delList = new ArrayList<SysUserPostEntity>();
            updateUserPost(dbUserPostList, newUserPostList, addList, delList);
            if (!addList.isEmpty()) {
                db.insertable(addList).batch().executeRows();
                afterTranCommit(() -> eventBusService.publishAsync(new UserPostEvent(BusinessType.ADD, addList)));
            }
            if (!delList.isEmpty()) {
                db.deletable(delList).executeRows();
                afterTranCommit(() -> eventBusService.publishAsync(new UserPostEvent(BusinessType.DELETE, delList)));
            }
        });
    }

    /**
     * 入口级统一校验当前操作者是否有权管理目标用户：目标为公司管理员时要求超级管理员（普通管理员不得越权管理管理员账号），
     * 停用/删除等操作同时禁止对当前登录者自身执行，避免管理员互删与自我锁死
     *
     * @param id         目标用户ID
     * @param forbidSelf 是否禁止操作当前登录者自身（停用、删除时为 true）
     * @return 目标用户实体（已确认存在）
     */
    private SysUserEntity checkManageTarget(@NotNull(message = ValidMsg.USER_ID_CAN_NOT_BE_NULL) Long id,
                                            boolean forbidSelf) {
        if (forbidSelf) {
            var loginId = AuthSupport.getLoginId();
            AssertUtils.isFalse(loginId != null && loginId.equals(id), ValidMsg.CURRENT_USER_CAN_NOT_OPERATE_SELF);
        }
        var target = query().whereById(id).firstOrNull();
        AssertUtils.notNull(target, StringUtils.format(ValidMsg.USER_ID_NOT_EXIST, id));
        if (Boolean.TRUE.equals(target.getCompAdmin())) {
            AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), ValidMsg.CURRENT_USER_CAN_NOT_EDIT_ADMIN);
        }
        return target;
    }

    @Override
    @CacheRemove(tags = CacheKey.USER_TAG)
    public void updateStatus(@NotNull(message = ValidMsg.USER_ID_CAN_NOT_BE_NULL) Long id,
                             @NotNull(message = ValidMsg.USER_STATUS_CAN_NOT_BE_NULL) Boolean enable) {
        //停用时禁止对自己操作（启用自己无实际风险，仅校验目标是否为管理员）
        checkManageTarget(id, !enable);
        var counts = updatable().setColumns(user -> user.enable().set(enable)).whereById(id).executeRows();
        if (counts > 0) {
            var userEntity = new SysUserEntity();
            userEntity.setId(id);
            userEntity.setEnable(enable);
            eventBusService.publishAsync(new UserEvent(BusinessType.UPDATE, List.of(userEntity)));
        }
        if (!enable) {
            // 如果用户被停用，注销该用户的全端登录信息（含用户信息缓存缺失时的残留token兜底清理）
            AuthSupport.logout(id);
        }
    }

    @Override
    @CacheRemove(tags = CacheKey.USER_TAG)
    public void updateAdUser(@NotNull(message = ValidMsg.USER_ID_CAN_NOT_BE_NULL) Long id,
                             @NotNull(message = ValidMsg.DOMAIN_USER_CAN_NOT_BE_NULL) Boolean isAdUser) {
        var dbUser = checkManageTarget(id, false);
        if (Boolean.TRUE.equals(isAdUser)) {
            AssertUtils.isTrue(SysUserEntity.PERSON_TYPE_INTERNAL.equals(dbUser.getPersonType()),
                    "仅内部员工可设置为域用户");
        }
        updatable().setColumns(user -> user.adUser().set(isAdUser)).whereById(id).executeRows();
        var userEntity = new SysUserEntity();
        userEntity.setId(id);
        userEntity.setAdUser(isAdUser);
        eventBusService.publishAsync(new UserEvent(BusinessType.UPDATE, List.of(userEntity)));
    }

    @Override
    public void updateAvatar(@NotNull(message = "用户ID不能为空") Long userId,
                             Long avatarId) {
        AssertUtils.isTrue(avatarId == null || db.queryable(SysFileEntity.class).whereById(avatarId).any(),
                StringUtils.format(ValidMsg.FILE_ID_NOT_EXIST, avatarId));
        var dbUser = queryById(userId);
        if (dbUser != null) {
            updatable()
                    .setColumns(user -> user.avatar().set(avatarId))
                    .whereById(userId)
                    .executeRows();
            if (dbUser.getAvatar() != null && !dbUser.getAvatar().equals(avatarId)) {
                try {
                    fileService.delete(dbUser.getAvatar());
                } catch (Exception _) {
                }
            }
        } else {
            var dbAdmin = db.queryable(SysAdminEntity.class).whereById(userId).firstOrNull();
            if (dbAdmin != null) {
                db.updatable(SysAdminEntity.class)
                        .setColumns(admin -> admin.avatar().set(avatarId))
                        .whereById(userId)
                        .executeRows();
                if (dbAdmin.getAvatar() != null && !dbAdmin.getAvatar().equals(avatarId)) {
                    try {
                        fileService.delete(dbAdmin.getAvatar());
                    } catch (Exception _) {
                    }
                }
            } else {
                throw new ArgumentException(StringUtils.format(ValidMsg.USER_ID_NOT_EXIST, userId));
            }
        }
    }

    /**
     * 批量导入用户数据
     *
     * @param userVoList 用户数据列表
     * @param cover      是否覆盖
     */
    @Override
    @Lock(value = LockKey.USER_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.USER_TAG)
    public void batchImport(@Validated List<SysUserDTO> userVoList,
                            boolean cover) {
        // id为空则说明该数据是要新增的
        var addList = userVoList.stream().filter(o -> o.getId() == null).toList();
        // id不为空则说明是更新数据
        var updateList = userVoList.stream().filter(o -> o.getId() != null).toList();
        AssertUtils.isFalse(!updateList.isEmpty() && !cover, ValidMsg.USER_EXIST_CHANGE_COVER);
        if (!addList.isEmpty()) {
            addBatch(addList);
        }
        if (!updateList.isEmpty()) {
            updateBatch(updateList);
        }
    }

    /**
     * 单个删除用户
     *
     * @param id 用户ID
     */
    @Override
    @Lock(value = LockKey.USER_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.USER_TAG)
    public void delete(Long id) {
        if (id == null) {
            return;
        }
        delete(List.of(id));
    }

    /**
     * 批量删除用户
     *
     * @param ids 用户id列表
     */
    @Override
    @Lock(value = LockKey.USER_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.USER_TAG)
    @Transaction
    public void delete(List<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return;
        }
        List<Long> newIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        //批量删除逐条校验：禁止删除自己，目标为管理员时要求超管
        newIds.forEach(id -> checkManageTarget(id, true));
        // 已绑定令牌的用户禁止删除：前置显式校验，失败整批回滚
        tokenService.checkUsersDeletable(newIds);
        // 删除用户与菜单绑定关系
        var userMenuList = db.queryable(SysUserMenuEntity.class)
                .where(userMenu -> userMenu.userId().in(newIds)).toList();
        if (!userMenuList.isEmpty()) {
            db.deletable(userMenuList).executeRows();
        }
        // 删除用户与岗位绑定关系
        var userPostList = db.queryable(SysUserPostEntity.class)
                .where(userPost -> userPost.userId().in(newIds)).toList();
        if (!userPostList.isEmpty()) {
            db.deletable(userPostList).executeRows();
        }
        // 删除用户与资源绑定关系
        var userResList = db.queryable(SysUserResEntity.class)
                .where(userRes -> userRes.userId().in(newIds)).toList();
        if (!userResList.isEmpty()) {
            db.deletable(userResList).executeRows();
        }
        // 删除用户与角色绑定关系
        var userRoleList = db.queryable(SysUserRoleEntity.class)
                .where(userRole -> userRole.userId().in(newIds)).toList();
        if (!userRoleList.isEmpty()) {
            db.deletable(userRoleList).executeRows();
        }
        var dbList = queryByIds(newIds);
        delete(user -> user.id().in(newIds));
        // 事务提交后再广播事件并吊销会话，避免回滚后误广播/误杀在线会话
        afterTranCommit(() -> {
            if (!userMenuList.isEmpty()) {
                eventBusService.publishAsync(new UserMenuEvent(BusinessType.DELETE, userMenuList));
            }
            if (!userPostList.isEmpty()) {
                eventBusService.publishAsync(new UserPostEvent(BusinessType.DELETE, userPostList));
            }
            if (!userResList.isEmpty()) {
                eventBusService.publishAsync(new UserResEvent(BusinessType.DELETE, userResList));
            }
            if (!userRoleList.isEmpty()) {
                eventBusService.publishAsync(new UserRoleEvent(BusinessType.DELETE, userRoleList));
            }
            eventBusService.publishAsync(new UserEvent(BusinessType.DELETE, dbList));
            AuthSupport.logout(newIds);
        });
    }

    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.USER_TAG + "," + CacheKey.SYSADMIN_TAG)
    public void updatePwd(@NotBlank(message = ValidMsg.OLD_PWD_EMPTY) String oldPwd,
                          @NotBlank(message = ValidMsg.NEW_PWD_EMPTY) String newPwd) {
        AssertUtils.isFalse(oldPwd.equals(newPwd), ValidMsg.NEW_PWD_EQUAL_OLD_PWD);
        // 新密码不得等于系统默认密码配置值（防被强制改密的用户改回默认密码形成死循环），配置为空时跳过
        var defaultPwd = configService.getString(ConfigKey.DEFAULT_PWD);
        AssertUtils.isFalse(StringUtils.isNotEmpty(defaultPwd) && defaultPwd.equals(newPwd), ValidMsg.NEW_PWD_EQUAL_DEFAULT_PWD);
        var userInfo = AuthSupport.getUserInfoNotNull();
        if (!userInfo.isSuperAdmin()) {
            var userEntity = getById(userInfo.getUserId());
            AssertUtils.notNull(userEntity, StringUtils.format(ValidMsg.USER_ID_NOT_EXIST, userInfo.getUserId()));
            AssertUtils.isFalse(userEntity.getAdUser(), ValidMsg.DOMAIN_USER_CAN_NOT_CHANGE_PWD);
            AssertUtils.isTrue(PasswordUtils.matches(oldPwd, userEntity.getPassword(), userEntity.getSalt(), userEntity.getId()), ValidMsg.OLD_PWD_ERR);
            checkPwdStrength(newPwd, userEntity.getAccount());
            AssertUtils.isFalse(checkPwdRepeat(userEntity.getId(), newPwd), ValidMsg.PWD_REPEAT_IN_HISTORY);
            updatable().setColumns(user -> {
                user.password().set(PasswordUtils.encode(newPwd));
                // bcrypt自带随机盐，盐列写固定标记（盐列NOT NULL，且Oracle中空串等价NULL）
                user.salt().set(PasswordUtils.BCRYPT_SALT);
                // 改密成功清除强制修改标记
                user.mustChangePwd().set(false);
            }).whereById(userEntity.getId()).executeRows();
            savePwdToHistory(userEntity);
        } else {
            var userEntity = adminService.getById(userInfo.getUserId());
            AssertUtils.notNull(userEntity, StringUtils.format(ValidMsg.USER_ID_NOT_EXIST, userInfo.getUserId()));
            AssertUtils.isTrue(PasswordUtils.matches(oldPwd, userEntity.getPassword(), userEntity.getSalt(), userEntity.getId()), ValidMsg.OLD_PWD_ERR);
            checkPwdStrength(newPwd, userEntity.getAccount());
            AssertUtils.isFalse(checkPwdRepeat(userEntity.getId(), newPwd), ValidMsg.PWD_REPEAT_IN_HISTORY);
            db.updatable(SysAdminEntity.class).setColumns(admin -> {
                admin.password().set(PasswordUtils.encode(newPwd));
                admin.salt().set(PasswordUtils.BCRYPT_SALT);
                admin.mustChangePwd().set(false);
            }).whereById(userEntity.getId()).executeRows();
            // 超管密码历史按登录租户comp_id分区存储；无租户上下文时跳过，不允许历史写入把改密搞失败
            if (AuthSupport.getCompId() != null) {
                savePwdToHistory(userEntity);
            } else {
                log.warn("超管[{}]改密无租户上下文，跳过密码历史落库", userEntity.getAccount());
            }
        }
        // 改密后吊销该用户全部会话（TokenInfo 一并删除，mustChangePwd 快照随之失效），被盗 token 不能继续使用（当前端随之下线，需重新登录）；事务提交后清理
        afterTranCommit(() -> AuthSupport.logout(userInfo.getUserId()));
    }

    @Override
    @SuppressWarnings("deprecation")
    @CacheRemove(tags = CacheKey.USER_TAG)
    public String resetPwd(@NotNull(message = ValidMsg.USER_ID_CAN_NOT_BE_NULL) Long id) {
        //重置密码属于账号接管类操作，目标为管理员时同样要求超管
        var entity = checkManageTarget(id, false);
        // 域用户密码走LDAP、不支持重置（前端按钮已禁用，此处补后端拦截）
        AssertUtils.isFalse(Boolean.TRUE.equals(entity.getAdUser()), ValidMsg.DOMAIN_USER_CAN_NOT_CHANGE_PWD);
        var newPwd = StringUtils.randomPwd(8);
        updatable().setColumns(user -> {
            user.password().set(PasswordUtils.encode(newPwd));
            user.salt().set(PasswordUtils.BCRYPT_SALT);
            // 重置密码为管理员设密，标记下次登录强制修改
            user.mustChangePwd().set(true);
        }).whereById(id).executeRows();
        savePwdToHistory(entity);
        // 管理员重置他人密码后，该用户全部旧会话必须失效（当前请求无事务时立即执行）
        afterTranCommit(() -> AuthSupport.logout(id));
        return RsaUtils.isOaepMode() ? RsaUtils.encryptByPublicKeyOaep(newPwd) : RsaUtils.encryptByPublicKey(newPwd);
    }

    /**
     * 根据账号查询用户信息
     *
     * @param account 账号
     * @return 用户信息
     */
    @Override
    @Cache(key = CacheKey.USER + ":${account}", seconds = 3600, tags = CacheKey.USER_TAG)
    public SysUserEntity getByAccount(@NotBlank(message = ValidMsg.ACCOUNT_CAN_NOT_BE_NULL) String account) {
        return query(user -> user.account().eq(account)).firstOrNull();
    }

    /**
     * 根据账号列表批量查询用户信息（忽略大小写，与账号唯一性校验口径一致）
     *
     * @param accounts 账号列表
     * @return 用户信息列表，无有效账号时返回空列表
     */
    @Override
    public List<SysUserEntity> getListByAccounts(List<String> accounts) {
        if (accounts == null || accounts.isEmpty()) {
            return new ArrayList<>();
        }
        var upperAccounts = accounts.stream()
                .filter(StringUtils::isNotEmpty)
                .map(String::toUpperCase)
                .distinct()
                .toList();
        if (upperAccounts.isEmpty()) {
            return new ArrayList<>();
        }
        return query(user -> user.account().toUpper().in(upperAccounts)).toList();
    }

    /**
     * 分页查询用户列表
     *
     * @param query 查询信息
     * @return 用户信息列表
     */
    @Override
    public EasyPageResult<SysUserDTO> getPageList(@Validated @NotNull(message = ValidMsg.PARAM_CAN_NOT_BE_NULL) UserPageListQuery query, @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression) {
        // 根据请求参数分页查询用户信息
        var result = getQueryable(query, SysUserDTO.class, whereExpression).toPageResult(query.getPageNum(), query.getPageSize());
        // 从查询结果中提取出用户ID列
        var userIds = result.getData().stream().map(SysUserDTO::getId).toList();
        // 查询这些用户对应的岗位
        var userPostList = getUserPostList(userIds);
        // 查询这些用户对应的角色
        var userRoleList = db.queryable(SysUserRoleEntity.class)
                .where(userRole -> userRole.userId().in(userIds))
                .orderBy(userRole -> {
                    userRole.id().asc();
                    userRole.roleId().desc();
                }).toList();
        // 查询前面查到的岗位对应的部门
        var postDeptList = db.queryable(SysPostDeptEntity.class)
                .where(postDept -> postDept.postId().in(userPostList.stream().map(SysUserPostEntity::getPostId).toList())).toList();
        var deptList = db.queryable(SysDeptEntity.class).select(SysDeptDTO.class).toList();
        // 通用角色ID列表（每个人都具备通用角色）
        var commonRoleIds = db.queryable(SysRoleEntity.class)
                .where(role -> role.global().eq(true))
                .select(role -> role.id()).toList();
        // 查询已绑定登录令牌（TOTP）的用户ID集合（仅取ID列，密钥列仅作非空判定不下发）
        var totpBoundIds = db.queryable(SysUserEntity.class)
                .where(user -> user.id().in(userIds))
                .where(user -> user.totpSecret().isNotNull())
                .select(user -> user.id())
                .toList();
        // 遍历查询到的人员数据
        result.getData().forEach(i -> {
            // 查询该人员的岗位数据
            var postIds = userPostList.stream().filter(o -> o.getUserId().equals(i.getId()))
                    .map(userPost -> userPost.getPostId()).toList();
            // 赋值该人员的岗位数据
            i.setPosts(postIds);
            // 设置主岗位
            i.setMainPost(userPostList.stream().filter(o -> o.getUserId().equals(i.getId()) && o.getMainPost().equals(true))
                    .map(userPost -> userPost.getPostId()).findFirst().orElse(null));
            // 查询该人员的角色数据
            var roleIds = new ArrayList<>(userRoleList.stream().filter(o -> o.getUserId().equals(i.getId()))
                    .map(userRole -> userRole.getRoleId()).toList());
            // 加上通用角色ID列表
            roleIds.addAll(commonRoleIds);
            // 设置该人员的角色数据
            i.setRoles(roleIds);
            // 查询该人员的部门数据（根据岗位ID）
            var deptIds = postDeptList.stream().filter(o -> postIds.contains(o.getPostId()))
                    .map(postDept -> postDept.getDeptId()).toList();
            var deptNames = new ArrayList<String>();
            for (int index = 0; index < deptIds.size(); index++) {
                int finalIndex = index;
                deptNames.add(deptList.stream().filter(dept -> dept.getId().equals(deptIds.get(finalIndex)))
                        .map(dept -> dept.getName())
                        .findFirst().orElse(null));
            }
            // 设置该人员的部门数据
            i.setDepts(deptIds);
            i.setDeptNames(deptNames);
            // 设置该人员的登录令牌绑定状态
            i.setTotpBound(totpBoundIds.contains(i.getId()));
        });
        return result;
    }

    @Override
    public EasyPageResult<SysUserDTO> getPageList(UserPageListQuery query) {
        return getPageList(query, null);
    }

    @Override
    public EasyPageResult<SimpleSysUserDTO> getSimplePageList(UserPageListQuery query,
                                                              @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression) {
        // 根据请求参数分页查询用户信息
        var result = getQueryable(query, SimpleSysUserDTO.class, whereExpression).toPageResult(query.getPageNum(), query.getPageSize());
        addPostAndDeptNames(result.getData());
        return result;
    }

    @Override
    public EasyPageResult<SimpleSysUserDTO> getSimplePageList(UserPageListQuery query) {
        return getSimplePageList(query, null);
    }

    @Override
    public List<SimpleSysUserDTO> getSimpleList(UserListQuery query, @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression) {
        // 根据请求参数分页查询用户信息
        var result = getQueryable(query, SimpleSysUserDTO.class, whereExpression).toList();
        addPostAndDeptNames(result);
        return result;
    }

    @Override
    public List<SimpleSysUserDTO> getSimpleList(UserListQuery query) {
        return getSimpleList(query, null);
    }

    @Override
    public List<Long> matchUserScope(List<Long> userIds, List<Long> roleIds, List<Long> postIds, List<Long> deptIds) {
        if (ListUtils.isEmpty(userIds)) {
            return List.of();
        }
        if (ListUtils.isEmpty(roleIds) && ListUtils.isEmpty(postIds) && ListUtils.isEmpty(deptIds)) {
            return userIds;
        }
        var query = new UserListQuery();
        query.setIds(userIds);
        query.setRoleIds(roleIds);
        query.setPostIds(postIds);
        query.setDeptIds(deptIds);
        //与人员选择器过滤同口径：岗位/部门含下级；停用用户不直接判越界（由调用方按既有空人员策略处理）
        query.setIncludeSub(true);
        query.setAllowDisabledUser(true);
        return getQueryable(query, SimpleSysUserDTO.class, null).toList().stream()
                .map(SimpleSysUserDTO::getId).toList();
    }

    /**
     * 查询用户列表
     *
     * @param query 查询参数
     * @return 用户信息列表
     */
    @Override
    public List<SysUserDTO> getList(@Validated @NotNull(message = ValidMsg.PARAM_CAN_NOT_BE_NULL) UserSortQuery query,
                                    @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression) {
        //根据请求参数查询用户列表
        var list = getQueryable(query, SysUserDTO.class, whereExpression).toList();
        //查询用户与岗位关联信息，返回用户ID、岗位ID、岗位编码三个字段
        var draftList1 = db.queryable(SysUserPostEntity.class)
                .leftJoin(SysPostEntity.class, (userPost, post) -> userPost.postId().eq(post.id()))
                .select((userPost, post) -> Select.DRAFT.of(userPost.userId(), userPost.postId(), post.code()))
                .toList();
        //查询用户与角色关联信息，返回用户ID，角色ID，角色编码三个字段
        var draftList2 = db.queryable(SysUserRoleEntity.class)
                .leftJoin(SysRoleEntity.class, (userRole, role) -> userRole.roleId().eq(role.id()))
                .select((userRole, role) -> Select.DRAFT.of(userRole.userId(), userRole.roleId(), role.code()))
                .toList();
        list.forEach(i -> {
            //查询当前用户的岗位ID列表
            var postIds = draftList1.stream().filter(o -> o.getValue1().equals(i.getId())).
                    map(Draft3::getValue2).toList();
            //设置当前用户的岗位ID列表
            i.setPosts(postIds);
            //查询当前用户的岗位编码列表
            var postCodes = draftList1.stream().filter(o -> o.getValue1().equals(i.getId())).
                    map(Draft3::getValue3).toList();
            //设置当前用户的岗位编码列表（Excel导入导出需要用到编码而不是ID）
            i.setExcelPosts(postCodes);
            //查询当前用户的角色ID列表
            var roleIds = draftList2.stream().filter(o -> o.getValue1().equals(i.getId())).
                    map(Draft3::getValue2).toList();
            //设置当前用户角色ID列表
            i.setRoles(roleIds);
            //查询当前用户的角色编码列表
            var roleCodes = draftList2.stream().filter(o -> o.getValue1().equals(i.getId())).
                    map(Draft3::getValue3).toList();
            //设置当前用户的角色编码列表（Excel导入导出需要用到编码而不是ID）
            i.setExcelRoles(roleCodes);
        });
        return list;
    }

    @Override
    public List<SysUserDTO> getList(UserSortQuery query) {
        return getList(query, null);
    }

    @Override
    public List<SysUserDTO> getListByMenu(Long menuId) {
        if (menuId == null) {
            return List.of();
        }
        return query(user -> user.menus().any(menu -> menu.id().eq(menuId)))
                .select(SysUserDTO.class).toList();
    }

    @Override
    @Cache(key = CacheKey.USER + ":${id}", seconds = 3600, tags = CacheKey.USER_TAG)
    public SysUserEntity getById(Long id) {
        if (id == null) {
            return null;
        }
        return queryById(id);
    }

    @Override
    public SimpleUserInfo getUserInfo(Long id) {
        if (id == null) {
            return null;
        }
        var userInfo = query(user -> user.id().eq(id))
                .select(user -> Select.of(SimpleUserInfo.class, user.FETCHER.id().account().name().avatar()))
                .firstOrNull();
        if (userInfo == null) {
            userInfo = db.queryable(SysAdminEntity.class)
                    .where(admin -> admin.id().eq(id))
                    .select(user -> Select.of(SimpleUserInfo.class, user.FETCHER.id().account().name().avatar()))
                    .firstOrNull();
            if (userInfo == null) {
                return null;
            }
            // 超级管理员填充公司管理员标志与登录令牌绑定状态、登录验证开关（仅状态布尔，不下发密钥）
            var admin = adminService.getById(id);
            if (admin != null) {
                userInfo.setCompAdmin(true);
                userInfo.setTotpBound(StringUtils.isNotEmpty(admin.getTotpSecret()));
                userInfo.setTotpLoginEnabled(admin.getTotpLoginEnabled());
            }
        } else {
            // 普通用户填充公司管理员标志与登录令牌绑定状态、登录验证开关（仅状态布尔，不下发密钥）
            var user = getById(id);
            if (user != null) {
                userInfo.setCompAdmin(Boolean.TRUE.equals(user.getCompAdmin()));
                userInfo.setTotpBound(StringUtils.isNotEmpty(user.getTotpSecret()));
                userInfo.setTotpLoginEnabled(user.getTotpLoginEnabled());
            }
        }
        SimpleUserInfo finalUserInfo = userInfo;
        var postList = db.queryable(SysPostEntity.class)
                .leftJoin(SysUserPostEntity.class, (post, userPost) -> post.id().eq(userPost.postId()))
                .where((_, userPost) -> userPost.userId().eq(finalUserInfo.getId()))
                .select(SysPostDTO.class).toList();
        userInfo.setPostName(String.join(",", postList.stream().map(SysPostDTO::getName).toList()));
        var deptList = db.queryable(SysDeptEntity.class)
                .leftJoin(SysPostDeptEntity.class, (dept, postDept) -> dept.id().eq(postDept.deptId()))
                .where((_, postDept) -> postDept.postId().in(postList.stream().map(SysPostDTO::getId).toList()))
                .select(SysDeptDTO.class).toList();
        userInfo.setDeptName(String.join(",", deptList.stream().map(SysDeptDTO::getName).toList()));
        // 从当前会话快照填充强制修改密码标志（查询非当前登录用户时为null）
        if (Objects.equals(id, AuthSupport.getLoginId())) {
            var tokenInfo = AuthSupport.getTokenInfo();
            userInfo.setMustChangePwd(tokenInfo != null && Boolean.TRUE.equals(tokenInfo.getMustChangePwd()));
        }
        return userInfo;
    }

    @Override
    public List<SimpleSysUserDTO> getByIds(List<Long> ids, Long compId) {
        if (ListUtils.isEmpty(ids)) {
            return List.of();
        }
        var currentCompId = AuthSupport.getCompId();
        if (compId == null) {
            compId = currentCompId;
        }
        AssertUtils.notNull(compId, "compId不能为空");
        if (!compId.equals(currentCompId)) {
            AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), "非超级管理员不能查询跨公司/租户的数据");
        }
        Long finalCompId = compId;
        var result = query().configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysUserEntity.class))))
                .where(user -> {
                    user.id().in(ids);
                    user.compId().eq(finalCompId);
                }).select(SimpleSysUserDTO.class).toList();
        addPostAndDeptNames(result);
        var superAdminResult = db.queryable(SysAdminEntity.class)
                .where(admin -> admin.id().in(ids))
                .select(SimpleSysUserDTO.class).toList();
        result.addAll(superAdminResult);
        return result;
    }

    @Override
    public List<SimpleSysUserDTO> getListByAccounts(List<String> accounts, Long compId) {
        if (ListUtils.isEmpty(accounts)) {
            return List.of();
        }
        //账号比对忽略大小写：库内存量账号大小写不统一，按账号回显/解析时统一取大写值比对
        var upperAccounts = accounts.stream()
                .filter(StringUtils::isNotEmpty)
                .map(account -> account.toUpperCase(Locale.ROOT))
                .distinct().toList();
        if (upperAccounts.isEmpty()) {
            return List.of();
        }
        var currentCompId = AuthSupport.getCompId();
        if (compId == null) {
            compId = currentCompId;
        }
        AssertUtils.notNull(compId, "compId不能为空");
        if (!compId.equals(currentCompId)) {
            AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), "非超级管理员不能查询跨公司/租户的数据");
        }
        Long finalCompId = compId;
        var result = query().configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysUserEntity.class))))
                .where(user -> {
                    user.account().toUpper().in(upperAccounts);
                    user.compId().eq(finalCompId);
                }).select(SimpleSysUserDTO.class).toList();
        addPostAndDeptNames(result);
        var superAdminResult = db.queryable(SysAdminEntity.class)
                .where(admin -> admin.account().toUpper().in(upperAccounts))
                .select(SimpleSysUserDTO.class).toList();
        result.addAll(superAdminResult);
        return result;
    }

    @Override
    public SysUserEntity getByIdWithCompId(Long id, @NotNull(message = ValidMsg.COMPID_EMPTY) Long compId) {
        if (id == null) {
            return null;
        }
        AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), "非超级管理员不能查询跨公司/租户的数据");
        return query().configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysUserEntity.class))))
                .where(user -> {
                    user.id().eq(id);
                    user.compId().eq(compId);
                }).firstOrNull();
    }

    @Override
    @Cache(key = CacheKey.USER_WITH_DELETED + ":${id}", seconds = 3600, tags = CacheKey.USER_TAG)
    public SysUserEntity getByIdWithDeleted(Long id) {
        if (id == null) {
            return null;
        }
        return query()
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                .whereById(id).firstOrNull();
    }

    /**
     * 是否是管理员
     *
     * @param userId 用户ID
     */
    @Override
    @Cache(key = CacheKey.USER_IS_ADMIN + ":${userId}", seconds = PERM_CACHE_SECONDS, tags = CacheKey.USER_TAG)
    public boolean isAdmin(Long userId) {
        if (userId == null) {
            return false;
        }
        if (isSuperAdmin(userId)) {
            return true;
        }
        var user = queryById(userId);
        if (user == null) {
            return false;
        }
        return user.getCompAdmin() != null && user.getCompAdmin();
    }

    /**
     * 是否是超级管理员
     *
     * @param userId 用户ID
     */
    @Override
    @Cache(key = CacheKey.USER_IS_SUPER_ADMIN + ":${userId}", seconds = PERM_CACHE_SECONDS, tags = CacheKey.USER_TAG)
    public boolean isSuperAdmin(Long userId) {
        if (userId == null) {
            return false;
        }
        return db.queryable(SysAdminEntity.class).whereById(userId).any();
    }

    /**
     * 根据用户ID列表查询用户与岗位对照关系列表
     *
     * @param userIds 用户ID列表
     * @return 用户与岗位对照关系列表
     */
    @Override
    public List<SysUserPostEntity> getUserPostList(List<Long> userIds) {
        AssertUtils.notNull(userIds, ValidMsg.USER_ID_LIST_CAN_NOT_BE_NULL);
        return db.queryable(SysUserPostEntity.class).where(userPost -> userPost.userId().in(userIds)).toList();
    }

    /**
     * 根据用户ID查询其对应的岗位ID列表
     *
     * @param userId 用户ID
     * @return 岗位ID列表
     */
    @Override
    public List<Long> getPostIdList(Long userId) {
        AssertUtils.notNull(userId, ValidMsg.USER_ID_CAN_NOT_BE_NULL);
        return db.queryable(SysUserPostEntity.class).where(userPost -> userPost.userId().eq(userId))
                .selectColumn(userPost -> userPost.postId()).toList();
    }

    /**
     * 根据账号/昵称、岗位id、部门id进行查询条件的构建
     *
     * @param query 查询参数
     * @return 查询条件
     */
    protected <T> Query<T> getQueryable(UserSortQuery query, Class<T> clazz, @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression) {
        return query()
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysUserEntity.class))))
                .whereObject(query)
                .where(whereExpression != null, whereExpression)
                .where(user -> {
                    if (ListUtils.isNotEmpty(query.getIds())) {
                        user.id().in(query.getIds());
                    }
                    if (StringUtils.isNotEmpty(query.getUserName())) {
                        user.or(() -> {
                            user.account().like(query.getUserName());
                            user.name().like(query.getUserName());
                        });
                    }
                    //岗位ID不为空则筛选岗位id
                    if (query.getPostId() != null) {
                        //定义针对岗位的子查询
                        var postQueryable = db.queryable(SysPostEntity.class)
                                .leftJoin(SysUserPostEntity.class, (post, userPost) -> post.id().eq(userPost.postId()))
                                .where((post, _) -> post.or(() -> {
                                    //祖籍列表里有这个岗位ID，也就是查询的岗位的子岗位也要算进去
                                    if (query.getIncludeSub() == null || query.getIncludeSub()) {
                                        //祖籍串首尾带逗号，like(",id,")精确分段匹配
                                        post.ancestors().like("," + query.getPostId() + ",");
                                    }
                                    post.id().eq(query.getPostId());
                                }));
                        user.expression().exists(postQueryable.where((_, userPost) -> userPost.userId().eq(user.id())));
                    } else if (ListUtils.isNotEmpty(query.getPostIds())) {
                        List<Long> postIds = query.getPostIds();
                        if (query.getIncludeSub() == null || query.getIncludeSub()) {//包含岗位的下级
                            postIds = db.queryable(SysPostEntity.class)
                                    .where(post -> post.or(() -> {
                                        post.id().in(query.getPostIds());
                                        for (Long postId : query.getPostIds()) {
                                            //祖籍串首尾带逗号，like(",id,")精确分段匹配
                                            post.ancestors().like("," + postId + ",");
                                        }
                                    })).select(post -> post.id()).toList();
                        }
                        //定义针对岗位的子查询
                        List<Long> finalPostIds = postIds;
                        var postQueryable = db.queryable(SysPostEntity.class)
                                .leftJoin(SysUserPostEntity.class, (post, userPost) -> post.id().eq(userPost.postId()))
                                .where((post, _) -> post.id().in(finalPostIds));
                        user.expression().exists(postQueryable.where((_, userPost) -> userPost.userId().eq(user.id())));
                    }
                    //部门id不为空则筛选部门
                    if (query.getDeptId() != null) {
                        //定义针对部门的子查询
                        var deptQueryable = db.queryable(SysDeptEntity.class)
                                .leftJoin(SysPostDeptEntity.class, (dept, postDept) -> dept.id().eq(postDept.deptId()))
                                .leftJoin(SysUserPostEntity.class, (_, postDept, userPost) -> postDept.postId().eq(userPost.postId()))
                                .where((dept, _, _) -> dept.or(() -> {
                                    //祖籍列表里有这个部门ID，也就是查询的部门的子部门也要算进去
                                    if (query.getIncludeSub() == null || query.getIncludeSub()) {
                                        //祖籍串首尾带逗号，like(",id,")精确分段匹配
                                        dept.ancestors().like("," + query.getDeptId() + ",");
                                    }
                                    dept.id().eq(query.getDeptId());
                                }));
                        user.expression().exists(deptQueryable.where((_, _, userDept) -> userDept.userId().eq(user.id())));
                    } else if (ListUtils.isNotEmpty(query.getDeptIds())) {
                        List<Long> deptIds = query.getDeptIds();
                        if (query.getIncludeSub() == null || query.getIncludeSub()) {//包含部门的下级
                            deptIds = db.queryable(SysDeptEntity.class)
                                    .where(dept -> dept.or(() -> {
                                        dept.id().in(query.getDeptIds());
                                        for (Long deptId : query.getDeptIds()) {
                                            //祖籍串首尾带逗号，like(",id,")精确分段匹配
                                            dept.ancestors().like("," + deptId + ",");
                                        }
                                    })).select(dept -> dept.id()).toList();
                        }
                        //定义针对部门的子查询
                        List<Long> finalDeptIds = deptIds;
                        var deptQueryable = db.queryable(SysDeptEntity.class)
                                .leftJoin(SysPostDeptEntity.class, (dept, postDept) -> dept.id().eq(postDept.deptId()))
                                .leftJoin(SysUserPostEntity.class, (_, postDept, userPost) -> postDept.postId().eq(userPost.postId()))
                                .where((dept, _, _) -> dept.id().in(finalDeptIds));
                        user.expression().exists(deptQueryable.where((_, _, userDept) -> userDept.userId().eq(user.id())));
                    }
                    //角色ID不为空则筛选角色（与岗位/部门条件同时配置时天然取交集）
                    if (ListUtils.isNotEmpty(query.getRoleIds())) {
                        var roleQueryable = db.queryable(SysUserRoleEntity.class)
                                .where(ur -> {
                                    ur.userId().eq(user.id());
                                    ur.roleId().in(query.getRoleIds());
                                });
                        user.expression().exists(roleQueryable);
                    }
                    if (query.getAllowDisabledUser() != null && !query.getAllowDisabledUser()) {
                        user.enable().eq(true);
                        user.or(() -> {
                            user.overdueTime().isNull();
                            user.overdueTime().ge(LocalDateTime.now().minusDays(1L));
                        });
                    }
                    var compId = AuthSupport.getCompIdNotNull();
                    if (query.getCompId() != null && !compId.equals(query.getCompId())) {
                        AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), "只有超级管理员可以访问跨公司/租户的数据");
                        compId = query.getCompId();
                    }
                    user.compId().eq(compId);
                })
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                //select VO对象而非实体（前提是VO的字段名称实体中都有）
                .select(clazz);
    }

    /**
     * 人员类型空值与空白串归一
     *
     * @param personType 待归一的人员类型
     * @param fallback   缺省值
     * @return 归一后的人员类型
     */
    private String normalizePersonType(String personType, String fallback) {
        return StringUtils.isEmpty(personType) || personType.isBlank() ? fallback : personType;
    }

    /**
     * 校验人员类型与域用户组合：仅内部员工可设置为域用户
     *
     * @param personType 生效的人员类型
     * @param aduser     生效的是否域用户
     */
    private void checkPersonTypeAdUser(String personType, Boolean aduser) {
        AssertUtils.isFalse(!SysUserEntity.PERSON_TYPE_INTERNAL.equals(personType) && Boolean.TRUE.equals(aduser),
                "仅内部员工可设置为域用户");
    }

    /**
     * 校验转出内部员工后的登录密码：域用户密码存于LDAP，转为非域用户后必须已有登录密码
     *
     * @param personType  生效的人员类型
     * @param dbPassword  库中密码
     * @param newPassword 本次提交的新密码
     * @param account     账号
     */
    private void checkPersonTypePassword(String personType, String dbPassword, String newPassword, String account) {
        AssertUtils.isFalse(!SysUserEntity.PERSON_TYPE_INTERNAL.equals(personType)
                        && StringUtils.isEmpty(dbPassword) && StringUtils.isEmpty(newPassword),
                StringUtils.format("用户[{}]非内部员工必须设置登录密码", account));
    }

    /**
     * 检查用户
     *
     * @param userVo 用户
     */
    protected void checkUser(SysUserDTO userVo) {
        var errMsg1 = configService.getString(ConfigKey.AD_ACCOUNT_FORMAT_PROMPT);
        if (StringUtils.isEmpty(errMsg1)) {
            errMsg1 = ValidMsg.DOMAIN_ACCOUNT_FORMAT_ERR;
        }
        AssertUtils.isFalse(userVo.getAduser() && !Pattern.matches(configService.getString(ConfigKey.AD_ACCOUNT_FORMAT),
                userVo.getAccount()), errMsg1);
        var errMsg2 = configService.getString(ConfigKey.ACCOUNT_FORMAT_PROMPT);
        if (StringUtils.isEmpty(errMsg2)) {
            errMsg2 = ValidMsg.ACCOUNT_FORMAT_ERR;
        }
        AssertUtils.isFalse(!userVo.getAduser() &&
                        !ReUtil.isMatch(configService.getString(ConfigKey.ACCOUNT_FORMAT), userVo.getAccount()),
                errMsg2);
        AssertUtils.isNull(adminService.getByAccount(userVo.getAccount()),
                StringUtils.format(ValidMsg.ACCOUNT_EXIST, userVo.getAccount()));
    }

    /**
     * 校验上级与审批等级（用户管理可维护）
     *
     * @param userVo 用户（id 需已确定）
     */
    protected void checkLevelLink(SysUserDTO userVo) {
        var level = userVo.getApprovalLevel();
        AssertUtils.isTrue(level == null || (level >= MIN_APPROVAL_LEVEL && level <= MAX_APPROVAL_LEVEL),
                "审批等级必须在" + MIN_APPROVAL_LEVEL + "~" + MAX_APPROVAL_LEVEL + "之间");
        var parentUserId = userVo.getParentUserId();
        if (parentUserId == null) {
            return;
        }
        AssertUtils.isFalse(parentUserId.equals(userVo.getId()), "上级不能是本人");
        var parent = query().whereById(parentUserId).firstOrNull();
        AssertUtils.notNull(parent, "上级用户不存在");
        //沿上级链上溯，防止本次保存形成环，同时避免已有异常环导致上溯不收敛
        var visited = new HashSet<Long>();
        visited.add(userVo.getId());
        var cursor = parent;
        for (var hop = 0; hop < MAX_LEVEL_LINK_DEPTH && cursor != null; hop++) {
            AssertUtils.isFalse(visited.contains(cursor.getId()), "上级关系存在循环引用，请检查所选上级的上级链");
            visited.add(cursor.getId());
            cursor = cursor.getParentUserId() == null ? null : query().whereById(cursor.getParentUserId()).firstOrNull();
        }
    }

    /**
     * 检查用户列表
     *
     * @param userVoList 用户列表
     */
    protected void checkUsers(List<SysUserDTO> userVoList, boolean add) {
        //先根据注解校验数据
        ValidUtils.check(userVoList);
        //不符合域账号要求的清单
        var errAccounts1 = new ArrayList<String>();
        //不符合非域账号要求的清单
        var errAccounts2 = new ArrayList<String>();
        var admins = adminService.getList().stream().map(SysAdminDTO::getAccount).toList();
        var existAccounts = userVoList.stream().
                map(SysUserDTO::getAccount).
                filter(admins::contains).
                distinct().toList();
        if (!existAccounts.isEmpty()) {
            throw new ArgumentException("以下用户名已存在\n" + String.join(",\n", existAccounts));
        }
        var domainAccountReg = configService.getString(ConfigKey.AD_ACCOUNT_FORMAT);
        var accountReg = configService.getString(ConfigKey.ACCOUNT_FORMAT);
        userVoList.forEach(i -> {
            if (i.getAduser() && !Pattern.matches(domainAccountReg, i.getAccount())) {
                errAccounts1.add(i.getAccount());
            }
            if (!i.getAduser() && !ReUtil.isMatch(accountReg, i.getAccount())) {
                errAccounts2.add(i.getAccount());
            }
        });
        var errMsg1 = configService.getString(ConfigKey.AD_ACCOUNT_FORMAT_PROMPT);
        AssertUtils.isEmpty(errAccounts1, (StringUtils.format(StringUtils.isEmpty(errMsg1) ?
                ValidMsg.DOMAIN_ACCOUNT_FORMAT_ERR_BELOW : errMsg1 + "\n" + ValidMsg.DOMAIN_ACCOUNT_FORMAT_ERR_BELOW) +
                String.join(",\n", errAccounts1)));
        var errMsg2 = configService.getString(ConfigKey.ACCOUNT_FORMAT_PROMPT);
        AssertUtils.isEmpty(errAccounts2, (StringUtils.isEmpty(errMsg2) ? ValidMsg.ACCOUNT_FORMAT_ERR_BELOW
                : errMsg2 + "\n" + ValidMsg.ACCOUNT_FORMAT_ERR_BELOW) +
                String.join(",\n", errAccounts2));
        if (!add) {
            var idList = userVoList.stream().map(SysUserDTO::getId).distinct().toList();
            AssertUtils.isTrue(idList.size() == userVoList.size(), ValidMsg.REPEAT_IN_USER_ID_COLUMN);
        }
        var accountList = userVoList.stream().map(SysUserDTO::getAccount).distinct().toList();
        AssertUtils.isTrue(accountList.size() == userVoList.size(), ValidMsg.REPEAT_IN_ACCOUNT_COLUMN);
    }

    /**
     * 根据新旧用户与岗位列表计算出待删除与待新增的列表
     *
     * @param dbUserPostList  旧的（数据库中的）用户与岗位关系列表（已筛选过用户）
     * @param newUserPostList 新的用户与岗位关系列表
     * @param addList         待新增的用户与岗位关系列表
     * @param delList         待删除的用户与岗位关系列表
     */
    protected void updateUserPost(List<SysUserPostEntity> dbUserPostList, List<SysUserPostEntity> newUserPostList
            , List<SysUserPostEntity> addList, List<SysUserPostEntity> delList) {
        newUserPostList.forEach(i -> {
            //传进来的dbUserPostList已筛选过用户，这边只筛选岗位就行
            var dbUserPost = dbUserPostList.stream().filter(o -> o.getPostId().equals(i.getPostId())).
                    findFirst().orElse(null);
            //新的用户与岗位关联关系数据库中没有就加入待添加列表
            if (dbUserPost == null) {
                addList.add(i);
            } else {//数据库中已有则判断下是否要更新mainPost字段
                if (!dbUserPost.getMainPost().equals(i.getMainPost())) {
                    db.updatable(SysUserPostEntity.class).
                            setColumns(userPost -> userPost.mainPost().set(i.getMainPost())).
                            whereById(dbUserPost.getId()).executeRows();
                }
            }
        });
        dbUserPostList.forEach(i -> {
            if (newUserPostList.stream().noneMatch(o -> o.getPostId().equals(i.getPostId()))) {
                delList.add(i);
            }
        });
    }

    /**
     * 根据新旧用户与角色列表计算出待删除与待新增的列表
     *
     * @param dbUserRoleList  旧的（数据库中的）用户与角色关系列表
     * @param newUserRoleList 新的用户与角色关系列表
     * @param addList         待新增的用户与角色关系列表
     * @param delList         待删除的用户与角色关系列表
     */
    protected void updateUserRole(List<SysUserRoleEntity> dbUserRoleList, List<SysUserRoleEntity> newUserRoleList
            , List<SysUserRoleEntity> addList, List<SysUserRoleEntity> delList) {
        newUserRoleList.forEach(i -> {
            if (dbUserRoleList.stream().noneMatch(o -> o.getRoleId().equals(i.getRoleId()))) {
                addList.add(i);
            }
        });
        dbUserRoleList.forEach(i -> {
            if (newUserRoleList.stream().noneMatch(o -> o.getRoleId().equals(i.getRoleId()))) {
                delList.add(i);
            }
        });
    }

    /**
     * 检查用户名在系统中是否已存在
     *
     * @param account 用户名
     * @return 是否存在
     */
    protected boolean isExists(String account) {
        if (StringUtils.isEmpty(account)) {
            return false;
        }
        return query(user -> {
            user.account().eq(account);
            user.compId().eq(AuthSupport.getCompIdNotNull());
        }).any() || adminService.getByAccount(account) != null;
    }

    /**
     * 获取给定的用户列表中已经存在的用户名列表
     *
     * @param accounts 给定的用户名列表
     * @return 系统中已存在的用户名列表
     */
    protected List<String> getExistsList(List<String> accounts) {
        if (ListUtils.isEmpty(accounts)) {
            return new ArrayList<>();
        }
        var list = query(user -> {
            user.account().in(accounts);
            //用户表需要对公司/租户ID字段进行筛选，允许不同公司/租户下有相同的用户名
            user.compId().eq(AuthSupport.getCompIdNotNull());
        }).selectColumn(user -> user.account()).toList();
        list.addAll(adminService.getByAccounts(accounts).stream().map(SysAdminEntity::getAccount).toList());
        return list;
    }

    protected void addBatch(List<SysUserDTO> userVoList) {
        checkUsers(userVoList, true);
        var compId = AuthSupport.getCompIdNotNull();
        // 提取账号列并去重
        var accountList = userVoList.stream().map(SysUserDTO::getAccount).distinct().toList();
        AssertUtils.isTrue(accountList.size() == userVoList.size(), ValidMsg.REPEAT_IN_ACCOUNT_COLUMN);
        // 根据账号列表查询数据库中有无数据
        var dbUserList = getExistsList(accountList);
        AssertUtils.isTrue(dbUserList.isEmpty(), StringUtils.format(ValidMsg.ACCOUNT_EXIST_BELOW, String.join(",\n", dbUserList)));
        var entityList = new ArrayList<SysUserEntity>();
        var userPostList = new ArrayList<SysUserPostEntity>();
        var userRoleList = new ArrayList<SysUserRoleEntity>();
        var errMsgBuilder = new StringBuilder();
        var postList = postService.getList();
        var roleList = roleService.getList();
        userVoList.forEach(i -> {
            // 人员类型空值与空白串按默认值归一，并校验与域用户的组合
            i.setPersonType(normalizePersonType(i.getPersonType(), SysUserEntity.PERSON_TYPE_INTERNAL));
            if (!SysUserEntity.PERSON_TYPE_INTERNAL.equals(i.getPersonType()) && Boolean.TRUE.equals(i.getAduser())) {
                errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(i.getAccount()).append("仅内部员工可设置为域用户");
            }
            SysUserEntity entity = i.toEntity();
            if (entity.getCompAdmin() == null) {
                entity.setCompAdmin(false);
            }
            entity.setCompId(compId);
            // bcrypt自带随机盐，盐列写固定标记（盐列NOT NULL，且Oracle中空串等价NULL）
            entity.setSalt(PasswordUtils.BCRYPT_SALT);
            if (i.getAduser()) {// 是域用户则随机创建密码（用不上，只是字段要求必须有）
                i.setPassword(StringUtils.randomPwd(10));
            }
            if (StringUtils.isEmpty(i.getPassword())) {
                errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(i.getAccount()).append(ValidMsg.LINE_ERR_PWD_EMPTY);
            } else {
                try {
                    checkPwdStrength(i.getPassword(), i.getAccount());
                    entity.setPassword(PasswordUtils.encode(i.getPassword()));
                } catch (Throwable e) {
                    errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(i.getAccount()).append(e.getMessage());
                }
            }
            if (i.getCompAdmin() != null && i.getCompAdmin()) {
                if (AuthSupport.getUserInfoNotNull().isSuperAdmin()) {
                    entity.setCompAdmin(true);
                } else {
                    errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(i.getAccount()).append(ValidMsg.LINE_ERR_CURRENT_USER_CAN_NOT_EDIT_ADMIN);
                }
            }
            // 管理员设密的非域用户标记首次登录强制修改（域用户密码走LDAP、不支持修改）
            if (!i.getAduser()) {
                entity.setMustChangePwd(true);
            }
            entityList.add(entity);
            try {
                userPostList.addAll(i.toUserPostEntityByExcel(postList));
                userRoleList.addAll(i.toUserRoleEntityByExcel(roleList));
            } catch (Throwable e) {
                errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(i.getAccount()).append(ValidMsg.LINE_ERR).append(e.getMessage());
            }
        });
        String errMsg = errMsgBuilder.toString();
        AssertUtils.isEmpty(errMsg, errMsg);
        if (!entityList.isEmpty()) {
            batchInsert(entityList);
            eventBusService.publishAsync(new UserEvent(BusinessType.ADD, entityList));
        }
        if (!userPostList.isEmpty()) {
            var dbUserPostListToDel = db.queryable(SysUserPostEntity.class)
                    .where(userPost -> userPost.userId().in(userPostList.stream()
                            .map(SysUserPostEntity::getUserId).distinct().toList())).toList();
            db.deletable(dbUserPostListToDel).executeRows();
            if (!dbUserPostListToDel.isEmpty()) {
                eventBusService.publishAsync(new UserPostEvent(BusinessType.DELETE, dbUserPostListToDel));
            }
            db.insertable(userPostList).batch().executeRows();
            eventBusService.publishAsync(new UserPostEvent(BusinessType.ADD, userPostList));
        }
        if (!userRoleList.isEmpty()) {
            var dbUserRoleListToDel = db.queryable(SysUserRoleEntity.class)
                    .where(userRole -> userRole.userId().in(userRoleList.stream()
                            .map(SysUserRoleEntity::getUserId).distinct().toList())).toList();
            db.deletable(dbUserRoleListToDel).executeRows();
            if (!dbUserRoleListToDel.isEmpty()) {
                eventBusService.publishAsync(new UserRoleEvent(BusinessType.DELETE, dbUserRoleListToDel));
            }
            db.insertable(userRoleList).batch().executeRows();
            eventBusService.publishAsync(new UserRoleEvent(BusinessType.ADD, userRoleList));
        }
    }

    protected void updateBatch(List<SysUserDTO> userVoList) {
        checkUsers(userVoList, false);
        // id没有加注解校验，因为新增时不需要必填，所以这边还需要校验id是否为空
        StringBuilder errMsgBuilder = new StringBuilder();
        userVoList.forEach(i -> {
            if (i.getId() == null) {
                errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(i.getAccount()).append(ValidMsg.LINE_ERR_USER_ID_NULL);
            }
        });
        String errMsg = errMsgBuilder.toString();
        AssertUtils.isEmpty(errMsg, errMsg);
        var idList = userVoList.stream().map(SysUserDTO::getId).distinct().toList();
        // 根据账号列表查询数据库中有无数据
        var dbUserList = queryByIds(idList);
        if (dbUserList.size() != userVoList.size()) {
            StringBuilder builder = new StringBuilder();
            builder.append("id：");
            userVoList.forEach(i -> {
                if (dbUserList.stream().noneMatch(o -> o.getId().equals(i.getId()))) {
                    builder.append(i.getId()).append("\n");
                }
            });
            builder.append(ValidMsg.NOT_EXIST_CAN_NOT_UPDATE);
            throw new ArgumentException(builder.toString());
        }
        var entityList = new ArrayList<SysUserEntity>();
        var newAccountList = new ArrayList<String>();
        var dbUserPostList = db.queryable(SysUserPostEntity.class)
                .where(userPost -> userPost.userId().in(idList))
                .toList();
        var dbUserRoleList = db.queryable(SysUserRoleEntity.class)
                .where(userRole -> userRole.userId().in(idList))
                .toList();
        var userPostAddList = new ArrayList<SysUserPostEntity>();
        var userPostDelList = new ArrayList<SysUserPostEntity>();
        var userRoleAddList = new ArrayList<SysUserRoleEntity>();
        var userRoleDelList = new ArrayList<SysUserRoleEntity>();
        var postList = postService.getList();
        var roleList = roleService.getList();
        Long compId = AuthSupport.getCompIdNotNull();
        var updateUserInfoList = new ArrayList<SysUserDTO>();
        //需要吊销全部会话的用户（批量改密或账号失效）
        var revokeIds = new ArrayList<Long>();
        userVoList.forEach(sysUser -> {
            var dbUser = dbUserList.stream().filter(o -> o.getId().equals(sysUser.getId())).findFirst().orElseThrow();
            // 人员类型：DTO 有值用 DTO，否则沿用库值；再校验域用户组合与登录密码边界
            var personType = normalizePersonType(sysUser.getPersonType(),
                    normalizePersonType(dbUser.getPersonType(), SysUserEntity.PERSON_TYPE_INTERNAL));
            sysUser.setPersonType(personType);
            if (!SysUserEntity.PERSON_TYPE_INTERNAL.equals(personType) && Boolean.TRUE.equals(sysUser.getAduser())) {
                errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(sysUser.getAccount()).append("仅内部员工可设置为域用户");
            }
            if (!SysUserEntity.PERSON_TYPE_INTERNAL.equals(personType)
                    && StringUtils.isEmpty(dbUser.getPassword()) && StringUtils.isEmpty(sysUser.getPassword())) {
                errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(sysUser.getAccount()).append("非内部员工必须设置登录密码");
            }
            // 与数据库中的用户名不一致，则加入列表，后续判断更改后的用户名是不是数据库中已存在
            if (!dbUser.getAccount().equals(sysUser.getAccount())) {
                newAccountList.add(sysUser.getAccount());
                if (!updateUserInfoList.contains(sysUser)) {
                    updateUserInfoList.add(sysUser);
                }
            }
            if (!dbUser.getName().equals(sysUser.getName())) {
                if (!updateUserInfoList.contains(sysUser)) {
                    updateUserInfoList.add(sysUser);
                }
            }
            // 过期时间不为空且过期时间小于当前时间或者人员被禁用
            if ((sysUser.getOverdueTime() != null && sysUser.getOverdueTime().isBefore(LocalDateTime.now())) || !sysUser.getEnable()) {
                if (!updateUserInfoList.contains(sysUser)) {
                    updateUserInfoList.add(sysUser);
                }
            }
            if (!dbUser.getCompAdmin().equals(sysUser.getCompAdmin())) {
                AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), ValidMsg.CURRENT_USER_CAN_NOT_EDIT_ADMIN);
                if (!updateUserInfoList.contains(sysUser)) {
                    updateUserInfoList.add(sysUser);
                }
            }
            // VO转实体
            SysUserEntity entity = sysUser.toEntity();
            var user = dbUserList.stream().filter(o -> o.getId().equals(sysUser.getId())).findFirst().orElseThrow();
            entity.setPassword(user.getPassword());
            entity.setSalt(user.getSalt());
            entity.setCompId(compId);
            entity.setCompAdmin(user.getCompAdmin());
            // 密码不为空，说明改了密码
            if (StringUtils.isNotEmpty(sysUser.getPassword())) {
                try {
                    checkPwdStrength(sysUser.getPassword(), sysUser.getAccount());
                    // bcrypt自带随机盐，盐列写固定标记（盐列NOT NULL，且Oracle中空串等价NULL）
                    entity.setSalt(PasswordUtils.BCRYPT_SALT);
                    // 设置bcrypt后的密码
                    entity.setPassword(PasswordUtils.encode(sysUser.getPassword()));
                } catch (Throwable e) {
                    errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(sysUser.getAccount()).append(e.getMessage());
                }
                if (checkPwdRepeat(dbUser.getId(), sysUser.getPassword())) {
                    errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(sysUser.getAccount()).append(ValidMsg.LINE_ERR_PWD_REPEAT_IN_HISTORY);
                }
                // 当前数据库中的用户密码存档到历史密码表中
                savePwdToHistory(dbUser);
                // 批量改密后旧会话必须失效
                revokeIds.add(dbUser.getId());
            }
            entityList.add(entity);
            if (sysUser.getExcelPosts() != null) {
                try {
                    // 人员岗位关联处理
                    var newUserPostList = sysUser.toUserPostEntityByExcel(postList);
                    var userPostList = dbUserPostList.stream().filter(o -> o.getUserId().equals(sysUser.getId())).toList();
                    updateUserPost(userPostList, newUserPostList, userPostAddList, userPostDelList);
                    // 人员角色关联处理
                    var newUserRoleList = sysUser.toUserRoleEntityByExcel(roleList);
                    var userRoleList = dbUserRoleList.stream().filter(o -> o.getUserId().equals(sysUser.getId())).toList();
                    updateUserRole(userRoleList, newUserRoleList, userRoleAddList, userRoleDelList);
                } catch (Throwable e) {
                    errMsgBuilder.append("\n" + ValidMsg.ACCOUNT).append(sysUser.getAccount()).append(ValidMsg.LINE_ERR).append(e.getMessage());
                }
            }
        });
        errMsg = errMsgBuilder.toString();
        AssertUtils.isEmpty(errMsg, errMsg);
        // 若修改后的用户名列表不为空，则判断是否修改后的用户名在数据库中不存在
        if (!newAccountList.isEmpty()) {
            var list = getExistsList(newAccountList);
            AssertUtils.isTrue(list.isEmpty(), StringUtils.format(ValidMsg.ACCOUNT_EXIST_BELOW, String.join(",\n", list)));
        }
        batchUpdate(entityList);
        eventBusService.publishAsync(new UserEvent(BusinessType.UPDATE, entityList));
        if (!userPostAddList.isEmpty()) {
            db.insertable(userPostAddList).batch().executeRows();
            eventBusService.publishAsync(new UserPostEvent(BusinessType.ADD, userPostAddList));
        }
        if (!userPostDelList.isEmpty()) {
            db.deletable(userPostDelList).batch().executeRows();
            eventBusService.publishAsync(new UserPostEvent(BusinessType.DELETE, userPostDelList));
        }
        if (!userRoleAddList.isEmpty()) {
            db.insertable(userRoleAddList).batch().executeRows();
            eventBusService.publishAsync(new UserRoleEvent(BusinessType.ADD, userRoleAddList));
        }
        if (!userRoleDelList.isEmpty()) {
            db.deletable(userRoleDelList).batch().executeRows();
            eventBusService.publishAsync(new UserRoleEvent(BusinessType.DELETE, userRoleDelList));
        }
        updateUserInfoList.forEach(sysUser -> {
            // 过期时间不为空且过期时间小于当前时间或者人员被禁用
            if ((sysUser.getOverdueTime() != null && sysUser.getOverdueTime().isBefore(LocalDateTime.now())) || !sysUser.getEnable()) {
                // 账号失效同样需要吊销会话
                revokeIds.add(sysUser.getId());
            }
            AuthSupport.mutateUserInfo(sysUser.getId(), userInfo -> {
                if (userInfo == null) {
                    return null;
                }
                userInfo.setUserName(sysUser.getAccount());
                userInfo.setName(sysUser.getName());
                userInfo.setCompAdmin(sysUser.getCompAdmin() != null && sysUser.getCompAdmin());
                return userInfo;
            });
        });
        //批量改密/账号失效的会话统一吊销（无事务时立即执行，事务中提交后执行）
        if (!revokeIds.isEmpty()) {
            afterTranCommit(() -> AuthSupport.logout(revokeIds));
        }
    }

    /**
     * 将历史sha256格式的密码哈希静默升级为bcrypt（登录校验通过后调用）
     * 单条UPDATE自动提交后由@CacheRemove删除account/id相关缓存；
     * 以旧哈希为乐观更新条件：并发登录下只有一次真正改写，缓存陈旧场景亦可幂等自愈
     *
     * @param id      用户ID
     * @param rawPwd  密码明文（本次登录校验通过的密码）
     * @param oldHash 数据库中本次校验通过的历史哈希
     * @return 是否实际发生升级
     */
    @Override
    @CacheRemove(tags = CacheKey.USER_TAG)
    public boolean upgradePwdToBcrypt(Long id, String rawPwd, String oldHash) {
        if (id == null || StringUtils.isEmpty(rawPwd) || StringUtils.isEmpty(oldHash)) {
            return false;
        }
        return updatable().setColumns(user -> {
            user.password().set(PasswordUtils.encode(rawPwd));
            user.salt().set(PasswordUtils.BCRYPT_SALT);
        })
                .where(user -> user.id().eq(id))
                .where(user -> user.password().eq(oldHash))
                .executeRows() > 0;
    }

    /**
     * 检查密码强度
     *
     * @param pwd 密码明文
     */
    protected void checkPwdStrength(String pwd, String account) {
        String pwdReg = configService.getString(ConfigKey.PWD_REG);
        if (StringUtils.isEmpty(pwdReg)) {
            throw new ConfigNotFoundException(ValidMsg.PWD_REG);
        }
        //密码强度校验
        String pwdPrompt = configService.getString(ConfigKey.PWD_PROMPT);//密码强度校验失败后的提示内容
        AssertUtils.isTrue(ReUtil.isMatch(pwdReg, pwd), StringUtils.isEmpty(pwdPrompt) ? ValidMsg.PWD_COMPLEXITY_OR_LENGTH : pwdPrompt);
        Boolean pwdContinuous = configService.getBoolean(ConfigKey.PWD_CONTINUOUS);
        if (pwdContinuous == null) {
            throw new ConfigNotFoundException(ValidMsg.PWD_CONTINUOUS);
        }
        if (pwdContinuous) {//连续字符校验
            AssertUtils.isFalse(hasConsecutiveChars(pwd), ValidMsg.PWD_CONTINUOUS);
        }
        Boolean pwdNoAccount = configService.getBoolean(ConfigKey.PWD_NO_ACCOUNT);
        if (pwdNoAccount == null) {
            throw new ConfigNotFoundException(ValidMsg.PWD_NO_ACCOUNT);
        }
        if (pwdNoAccount) {//密码不能包含用户名校验
            AssertUtils.isFalse(pwd.contains(account), ValidMsg.PWD_NO_ACCOUNT);
        }
        //弱口令字典校验（改密/设密源头阻断，命中常见弱口令则拒绝）
        AssertUtils.isFalse(loginSecurityMonitor.isWeakPassword(pwd), ValidMsg.PWD_WEAK);
    }

    /**
     * 密码是否与历史密码相同
     *
     * @param userId 用户ID
     * @param pwd    密码明文
     * @return true-与历史密码有相同的情况，false-与历史密码不同
     */
    protected boolean checkPwdRepeat(Long userId, String pwd) {
        if (userId != null) {
            Integer count = configService.getInteger(ConfigKey.PWD_REPEAT_COUNT);
            if (count != null && count > 0) {
                var pwdHistoryList = db.queryable(SysPwdHistoryEntity.class)
                        .where(ph -> ph.userId().eq(userId))
                        .orderBy(ph -> ph.createTime().desc())
                        .limit(count)
                        .toList();
                return pwdHistoryList.stream().anyMatch(o -> o.getPassword()
                        != null && PasswordUtils.matches(pwd, o.getPassword(), o.getSalt(), o.getUserId()));
            }
            // PWD_REPEAT_COUNT未配置或者等于0，则不做校验
            return false;
        }
        return true;
    }

    /**
     * 将指定实体当前的密码存入密码历史表中（bcrypt与历史sha256摘要原样存档，供防重复校验比对）
     *
     * @param userEntity 数据库中的用户信息（普通用户或超管，仅使用id/account/password/salt）
     */
    protected void savePwdToHistory(UserEntity userEntity) {
        if (userEntity != null && StringUtils.isNotEmpty(userEntity.getPassword())) {
            SysPwdHistoryEntity pwdHistory = new SysPwdHistoryEntity();
            pwdHistory.setUserId(userEntity.getId());
            pwdHistory.setAccount(userEntity.getAccount());
            pwdHistory.setPassword(userEntity.getPassword());
            // 盐列NOT NULL：盐为空时写固定标记兜底（bcrypt行盐列即标记，历史行盐列原样保留）
            pwdHistory.setSalt(StringUtils.isNotEmpty(userEntity.getSalt()) ? userEntity.getSalt() : PasswordUtils.BCRYPT_SALT);
            db.insertable(pwdHistory).executeRows();
        }
    }

    protected boolean hasConsecutiveChars(String password) {
        if (password == null || password.length() < 3) {
            return false;
        }
        password = password.toLowerCase();
        for (int i = 0; i < password.length() - 2; i++) {
            char current = password.charAt(i);
            char next = password.charAt(i + 1);
            char nextNext = password.charAt(i + 2);
            // 检查数字连续
            if (Character.isDigit(current) && Character.isDigit(next) && Character.isDigit(nextNext)) {
                if (current + 1 == next && next + 1 == nextNext) {
                    return true;
                }
                if (current - 1 == next && next - 1 == nextNext) {
                    return true;
                }
            }
            // 检查字母连续
            if (Character.isLetter(current) && Character.isLetter(next) && Character.isLetter(nextNext)) {
                if (current + 1 == next && next + 1 == nextNext) {
                    return true;
                }
                if (current - 1 == next && next - 1 == nextNext) {
                    return true;
                }
            }
        }
        return false;
    }

    protected void addPostAndDeptNames(List<SimpleSysUserDTO> list) {
        // 从查询结果中提取出用户ID列
        var userIds = list.stream().map(SimpleSysUserDTO::getId).toList();
        // 查询这些用户对应的岗位
        var userPostList = getUserPostList(userIds);
        var postList = db.queryable(SysPostEntity.class)
                .where(post -> post.id().in(userPostList.stream().map(SysUserPostEntity::getPostId).toList()))
                .select(SysPostDTO.class)
                .toList();
        // 查询前面查到的岗位对应的部门
        var postDeptList = db.queryable(SysPostDeptEntity.class)
                .where(postDept -> postDept.postId().in(userPostList.stream().map(SysUserPostEntity::getPostId).toList())).toList();
        var deptList = db.queryable(SysDeptEntity.class).select(SysDeptDTO.class).toList();
        // 遍历查询到的人员数据
        list.forEach(i -> {
            // 查询该人员的岗位数据
            var postIds = userPostList.stream().filter(o -> o.getUserId().equals(i.getId()))
                    .map(userPost -> userPost.getPostId()).toList();
            var postNames = postList.stream().filter(post -> postIds.contains(post.getId())).map(post -> post.getName()).toList();
            i.setPostNames(postNames);
            // 查询该人员的部门数据（根据岗位ID）
            var deptIds = postDeptList.stream().filter(o -> postIds.contains(o.getPostId()))
                    .map(postDept -> postDept.getDeptId()).toList();
            var deptNames = new ArrayList<String>();
            for (int index = 0; index < deptIds.size(); index++) {
                int finalIndex = index;
                deptNames.add(deptList.stream().filter(dept -> dept.getId().equals(deptIds.get(finalIndex)))
                        .map(dept -> dept.getName())
                        .findFirst().orElse(null));
            }
            // 设置该人员的部门数据
            i.setDeptNames(deptNames);
        });
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysUserEntity.class, SysUserRoleEntity.class, SysUserResEntity.class,
            SysUserPostEntity.class, SysUserMenuEntity.class, SysPwdHistoryEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
