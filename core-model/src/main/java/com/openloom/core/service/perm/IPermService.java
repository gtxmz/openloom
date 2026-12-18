package com.openloom.core.service.perm;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.menu.MenuPerms;
import com.openloom.core.domain.menu.MenuPlatform;
import com.openloom.core.domain.menu.SysMenuRouterDTO;
import com.openloom.core.domain.perm.BizPermQuery;
import com.openloom.core.domain.perm.BizPermRow;
import com.openloom.core.domain.perm.BizPermUserRow;
import com.openloom.core.domain.perm.PermOpType;
import com.openloom.core.domain.perm.PermUser;
import com.openloom.core.domain.perm.PermUserQuery;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface IPermService {
    /**
     * 查询指定用户具备权限的所有菜单列表（包括权限按钮）
     */
    List<SysMenuRouterDTO> getMenuPermsByUser(Long userId);

    /**
     * 查询指定用户具备权限的所有菜单列表（包括权限按钮）
     */
    List<SysMenuRouterDTO> getMenuPermsByUser(Long userId, MenuPlatform platform);

    /**
     * 根据菜单ID查询具备该权限的所有人
     *
     * @param query 筛选的参数
     * @return 用户列表
     */
    EasyPageResult<PermUser> getUsersByMenu(PermUserQuery query);

    /**
     * 人员→业务数据权限查询（业务数据权限主体仅角色；行粒度=用户×角色×业务，含来源链路）
     *
     * @param query 查询参数（userId 可选，account/name 模糊过滤）
     * @return 分页结果
     */
    EasyPageResult<BizPermRow> getBizPermByUser(BizPermQuery query);

    /**
     * 业务→人员数据权限查询（业务数据权限主体仅角色；按用户聚合去重一人一行，权限来源链路（业务⇒角色⇒[岗位]⇒用户方向）收集于 allSource）
     *
     * @param query 查询参数（businessId/moduleId 二选一，都空=全部业务；account/name 模糊过滤）
     * @return 分页结果
     */
    EasyPageResult<BizPermUserRow> getUsersByBizPerm(BizPermQuery query);

    /**
     * 业务→人员数据权限明细行（不分页全量，行粒度=业务×角色×用户，含来源链路；权限导出专用）
     *
     * @param query 查询参数（businessId/moduleId 二选一，都空=全部业务；account/name 模糊过滤）
     * @return 明细行列表
     */
    List<BizPermRow> listBizPermDetails(BizPermQuery query);

    /**
     * 查询被取消权限的菜单列表（包括按钮）
     *
     * @param userId 用户ID
     */
    List<Long> getDisabledByUser(Long userId);

    /**
     * 根据当前账号权限查询所有菜单、按钮等权限列表
     *
     * @return 菜单按钮权限列表
     */
    MenuPerms getMenuPerms(MenuPlatform platform);

    /**
     * 根据用户ID查询所有按钮权限列表
     *
     * @param userId 用户ID
     * @return 按钮权限列表
     */
    List<String> getBtnList(Long userId);

    /**
     * 查询用户拥有的角色编码列表（含用户直接关联的角色、通过岗位关联的角色以及全局角色，与登录时装载权限的口径一致）
     *
     * @param userId 用户ID
     * @return 角色编码列表
     */
    List<String> getRoleCodes(Long userId);

    /**
     * 查询用户拥有的角色ID列表（人员直连 + 岗位关联 + 全局角色，仅启用角色；与 {@link #getRoleCodes} 同一查询谓词）
     *
     * @param userId 用户ID
     * @return 角色ID列表（字符串形态，与前端 longAsString 口径一致）
     */
    List<String> getRoleIdsByUserId(Long userId);

    /**
     * 按角色编码批量查询角色ID（工作流等配置按业务编码引用角色，运行时按当前环境解析为ID）
     *
     * @param roleCodes 角色编码集合（可为null/空）
     * @return 角色ID列表；无有效编码时返回空列表
     */
    List<Long> getRoleIdsByCodes(Collection<String> roleCodes);

    /**
     * 按角色编码批量查询角色名称（仅供字段权限说明展示）
     *
     * @param roleCodes 角色编码集合（可为null/空）
     * @return 角色编码 → 角色名称；无有效编码时返回空 Map
     */
    Map<String, String> getRoleNamesByCodes(Collection<String> roleCodes);

    /**
     * 按角色ID批量查询角色名称（仅供字段权限说明展示）
     *
     * @param roleIds 角色ID集合（字符串形态）
     * @return 角色ID → 角色名称；无有效ID时返回空 Map
     */
    Map<String, String> getRoleNames(Collection<String> roleIds);

    /**
     * 校验指定用户是否有某个动态页面Schema的加载权限（即用户的权限清单中是否有类型为DYNAMIC_PAGE
     * 且dynamicPageId为指定ID的菜单），底层依赖带缓存的菜单权限查询结果，正常情况下不会读表，
     * 权限变更时随权限缓存一起自动失效。本方法仅按权限清单判断，管理员账号需由调用方自行放行
     *
     * @param userId        用户ID
     * @param dynamicPageId 动态页面ID
     * @return 是否有加载权限
     */
    boolean hasDynamicPagePerm(Long userId, Long dynamicPageId);

    /**
     * 对用户与某个菜单的权限进行操作（禁用、取消禁用、授权）
     *
     * @param userId 用户ID
     * @param menuId 菜单ID
     * @param type   操作类型
     */
    void operate(Long userId, Long menuId, PermOpType type);

    /**
     * 清空所有用户的菜单权限查询结果缓存（权限相关数据变更时会自动失效，本方法供手动清理使用）
     */
    void clearPermCache();

    /**
     * 清空指定用户的菜单权限查询结果缓存（所有平台）
     *
     * @param userId 用户ID
     */
    void clearPermCache(Long userId);
}
