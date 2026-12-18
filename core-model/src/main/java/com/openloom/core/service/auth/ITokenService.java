package com.openloom.core.service.auth;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.security.SysTokenDTO;
import com.openloom.core.domain.security.TokenQuery;

import java.util.Collection;
import java.util.List;

/**
 * 主要用于管理提供给外部系统的token
 */
public interface ITokenService {
    /**
     * 添加或更新Token
     *
     * @param token Token信息
     */
    void addOrUpdate(SysTokenDTO token);

    /**
     * 修改Token状态
     *
     * @param id     Token ID
     * @param enable 是否启用
     */
    void changeStatus(Long id, Boolean enable);

    /**
     * 删除Token
     *
     * @param id Token ID
     */
    void delete(Long id);

    /**
     * 分页获取Token列表
     *
     * @param query 查询条件
     * @return Token列表
     */
    EasyPageResult<SysTokenDTO> getPageList(TokenQuery query);

    /**
     * 根据Token ID获取Token
     *
     * @param tokenId Token ID
     * @return Token信息
     */
    SysTokenDTO getToken(Long tokenId);

    /**
     * 根据Token获取Token信息
     *
     * @param token Token
     * @return Token信息
     */
    SysTokenDTO getToken(String token);

    /**
     * 根据Token ID获取用户ID
     *
     * @param tokenId Token ID
     * @return 用户ID
     */
    Long getUserId(Long tokenId);

    /**
     * 根据Token获取用户ID
     *
     * @param token Token
     * @return 用户ID
     */
    Long getUserId(String token);

    /**
     * 刷新用户权限
     * 普通用户在登录时会刷新权限，API对应的用户可能不会通过网页登录，其权限变动后token对应的权限不会立即生效，需要刷新下
     *
     * @param userId 用户ID
     */
    void refreshPerms(Long userId);

    /**
     * 指定用户在各租户下的全部长期 token 原文（来自 sys_token，注销与残留清理用）
     *
     * @param userId 用户ID
     * @return token 清单（无记录时返回空清单）
     */
    List<String> tokensOfUser(Long userId);

    /**
     * 刷新token的缓存
     */
    void refreshCache();

    /**
     * 确保指定 token 的登录缓存已建立（缓存缺失时按库重建）。
     * <p>单机内存缓存重启即丢失，外部调用（如 MCP 端点）无法预先写入缓存，
     * 需在鉴权前凭库中有效 token 重建，否则续期会因缓存缺失被判为未登录</p>
     *
     * @param token 明文 token
     * @return token 有效且缓存已建立返回true
     */
    /**
     * 校验指定用户是否可被删除：已绑定令牌的用户不允许删除
     *
     * @param userIds 待删除用户ID
     */
    void checkUsersDeletable(Collection<Long> userIds);

    boolean ensureApiCache(String token);
}
