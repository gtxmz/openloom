package com.openloom.core.service.user;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.expression.lambda.SQLActionExpression1;
import com.openloom.core.domain.user.*;
import com.openloom.core.domain.user.proxy.SysUserEntityProxy;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 用户信息服务
 */
public interface IUserService {
    /**
     * 新增用户
     *
     * @param sysUser 用户
     */
    void add(SysUserDTO sysUser) throws Exception;

    /**
     * 修改用户
     *
     * @param sysUser 用户
     */
    void update(SysUserDTO sysUser) throws Exception;

    /**
     * 受控变更用户岗位（审批回写专用）：完整集替换，锁/缓存失效/事件与人工编辑同链路
     *
     * @param userId     用户ID
     * @param postIds    目标岗位ID全集（空集=清空岗位）
     * @param mainPostId 主岗位ID（postIds 非空时必填且必须属于 postIds）
     */
    void changeUserPosts(Long userId, List<Long> postIds, Long mainPostId);

    /**
     * 修改用户状态
     *
     * @param id     用户ID
     * @param enable 用户是否启用
     */
    void updateStatus(Long id, Boolean enable);

    /**
     * 修改用户是否是域用户
     *
     * @param id       用户ID
     * @param isAdUser 是否域用户
     */
    void updateAdUser(Long id, Boolean isAdUser);

    /**
     * 修改用户头像
     *
     * @param userId   用户ID
     * @param avatarId 头像ID
     */
    void updateAvatar(Long userId, Long avatarId);

    /**
     * 批量导入用户数据，列表数量不要太大，建议不超500，否则可能会报错
     *
     * @param userVoList 用户数据列表
     * @param cover      是否覆盖
     */
    void batchImport(List<SysUserDTO> userVoList, boolean cover);

    /**
     * 删除用户
     *
     * @param id 用户ID
     */
    void delete(Long id);

    /**
     * 批量删除用户
     *
     * @param ids 用户id列表
     */
    void delete(List<Long> ids);

    /**
     * 修改自己的密码
     *
     * @param oldPwd 旧密码
     * @param newPwd 新密码
     */
    void updatePwd(String oldPwd, String newPwd);

    /**
     * 重置用户密码
     *
     * @param id 用户ID
     * @return 重置后的密码（加密状态）
     */
    String resetPwd(Long id) throws Exception;

    /**
     * 将历史sha256格式的密码哈希静默升级为bcrypt（登录校验通过后调用）
     *
     * @param id      用户ID
     * @param rawPwd  密码明文（本次登录校验通过的密码）
     * @param oldHash 数据库中本次校验通过的历史哈希（作为乐观更新条件，防止并发重复改写）
     * @return 是否实际发生升级（false=已被并发升级或哈希已不是该值）
     */
    boolean upgradePwdToBcrypt(Long id, String rawPwd, String oldHash);

    /**
     * 根据账号查询用户信息
     *
     * @param account 账号
     * @return 用户信息
     */
    SysUserEntity getByAccount(String account);

    /**
     * 根据账号列表批量查询用户信息（忽略大小写）
     *
     * @param accounts 账号列表
     * @return 用户信息列表，无有效账号时返回空列表
     */
    List<SysUserEntity> getListByAccounts(List<String> accounts);

    /**
     * 分页查询用户列表
     *
     * @param query           查询参数
     * @param whereExpression 额外的筛选条件（可为null）
     * @return 用户信息列表
     */
    EasyPageResult<SysUserDTO> getPageList(UserPageListQuery query, @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression);

    /**
     * 分页查询用户列表
     *
     * @param query 查询参数
     * @return 用户信息列表
     */
    EasyPageResult<SysUserDTO> getPageList(UserPageListQuery query);

    /**
     * 分页查询用户列表（简单信息）
     *
     * @param query           查询参数
     * @param whereExpression 额外的筛选条件（可为null）
     * @return 用户信息列表
     */
    EasyPageResult<SimpleSysUserDTO> getSimplePageList(UserPageListQuery query, @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression);

    /**
     * 分页查询用户列表（简单信息）
     *
     * @param query 查询参数
     * @return 用户信息列表
     */
    EasyPageResult<SimpleSysUserDTO> getSimplePageList(UserPageListQuery query);

    /**
     * 查询用户列表（不分页）
     *
     * @param query           查询参数
     * @param whereExpression 额外的筛选条件（可为null）
     * @return 用户信息列表
     */
    List<SimpleSysUserDTO> getSimpleList(UserListQuery query, @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression);

    /**
     * 查询用户列表（不分页）
     *
     * @param query 查询参数
     * @return 用户信息列表
     */
    List<SimpleSysUserDTO> getSimpleList(UserListQuery query);

    /**
     * 按人员范围（角色/岗位/部门交集）过滤用户ID，返回命中范围的子集。
     * 三组范围均为空时不过滤原样返回；岗位/部门范围包含下级；
     * 与人员选择器过滤共用同一查询构建器（同租户、同含下级口径），保证「能选=能提」
     *
     * @param userIds 待过滤用户ID列表（为空返回空列表）
     * @param roleIds 角色ID列表（可为null/空）
     * @param postIds 岗位ID列表（含下级岗位，可为null/空）
     * @param deptIds 部门ID列表（含下级部门，可为null/空）
     * @return 命中范围的用户ID列表（查询结果顺序）
     */
    List<Long> matchUserScope(List<Long> userIds, List<Long> roleIds, List<Long> postIds, List<Long> deptIds);

    /**
     * 查询用户列表（不分页）
     *
     * @param query           查询参数
     * @param whereExpression 额外的筛选条件（可为null）
     * @return 用户信息列表
     */
    List<SysUserDTO> getList(UserSortQuery query, @Nullable SQLActionExpression1<SysUserEntityProxy> whereExpression);

    /**
     * 查询用户列表（不分页）
     *
     * @param query 查询参数
     * @return 用户信息列表
     */
    List<SysUserDTO> getList(UserSortQuery query);

    /**
     * 根据菜单ID查询用户列表
     *
     * @param menuId 菜单ID
     * @return 用户信息列表
     */
    List<SysUserDTO> getListByMenu(Long menuId);

    /**
     * 根据id查询用户
     *
     * @param id 用户的id
     * @return 用户信息
     */
    SysUserEntity getById(Long id);

    /**
     * 根据id查询用户简单信息
     *
     * @param id 用户的id
     * @return 用户信息
     */
    SimpleUserInfo getUserInfo(Long id);


    /**
     * 根据id列表及公司/租户ID查询用户列表
     *
     * @param ids    ids
     * @param compId 公司/租户ID
     * @return 用户信息列表
     */
    List<SimpleSysUserDTO> getByIds(List<Long> ids, Long compId);

    /**
     * 根据账号列表及公司/租户ID查询用户简要信息。
     * <p>账号匹配忽略大小写（与账号唯一性校验同口径），供按业务键（账号）存储的人员引用回显使用。</p>
     *
     * @param accounts 账号列表
     * @param compId   公司/租户ID（为空时取当前登录者所属租户）
     * @return 用户简要信息列表
     */
    List<SimpleSysUserDTO> getListByAccounts(List<String> accounts, Long compId);

    /**
     * 根据id查询指定公司/租户下的用户（getById函数会自动加上当前用户所在的公司/租户的筛选条件，本函数不会）
     *
     * @param id 用户的id
     * @return 用户信息
     */
    SysUserEntity getByIdWithCompId(Long id, Long compId);

    /**
     * 根据id查询用户（包含逻辑删除的）
     *
     * @param id 用户的id
     * @return 用户信息
     */
    SysUserEntity getByIdWithDeleted(Long id);

    /**
     * 是否是管理员
     *
     * @param userId 用户ID
     */
    boolean isAdmin(Long userId);

    /**
     * 是否是超级管理员
     *
     * @param userId 用户ID
     */
    boolean isSuperAdmin(Long userId);

    /**
     * 根据用户ID列表查询用户与岗位对照关系列表
     *
     * @param userIds 用户ID列表
     * @return 用户与岗位对照关系列表
     */
    List<SysUserPostEntity> getUserPostList(List<Long> userIds);

    /**
     * 根据用户ID查询其对应的岗位ID列表
     *
     * @param userId 用户ID
     * @return 岗位ID列表
     */
    List<Long> getPostIdList(Long userId);
}
