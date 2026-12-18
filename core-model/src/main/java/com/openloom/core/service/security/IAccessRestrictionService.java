package com.openloom.core.service.security;

import com.openloom.core.domain.security.SysArDTO;
import org.noear.solon.core.handle.Context;

import java.util.List;

/**
 * 访问限制策略服务（仅策略的增删改查，具体限制访问的代码在GlobalFilter中）
 */
public interface IAccessRestrictionService {
    /**
     * 获取访问限制策略列表
     */
    List<SysArDTO> getList();
    List<SysArDTO> getCacheList();
    void add(SysArDTO dto);
    void update(SysArDTO dto);
    void delete(List<Long> ids);
    /**
     * 刷新缓存
     */
    void refresh();
    /**
     * 验证访问权限
     */
    boolean isAccessAllowed(Context ctx);
}
