package com.openloom.core.controller.dydatasource;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.service.dydatasource.IDynamicDataSourceService;
import com.openloom.core.service.impl.dydatasource.DynamicDataSourceClusterSync;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.Context;

/**
 * 节点内部动态数据源同步接口：仅节点间调用，凭一次性令牌访问，不对外登录鉴权
 */
@Controller
@Mapping("/internal/dyDataSource")
@Post
@XSlf4j
public class DynamicDataSourceInternalController {
    @Inject
    private IDynamicDataSourceService dyDataSourceService;
    @Inject
    private DynamicDataSourceClusterSync clusterSync;

    /**
     * 在本节点准备指定动态数据源的连接池
     *
     * @param ctx http上下文（令牌取自请求头，数据源ID取自查询参数）
     * @return 成功结果
     */
    @Mapping("/prepare")
    @AuthIgnore
    @AccessLogIgnore
    public Object prepare(Context ctx) {
        return handle(ctx, DynamicDataSourceClusterSync.ACTION_PREPARE);
    }

    /**
     * 关闭本节点指定动态数据源的运行态
     *
     * @param ctx http上下文（令牌取自请求头，数据源ID取自查询参数）
     * @return 成功结果
     */
    @Mapping("/rollback")
    @AuthIgnore
    @AccessLogIgnore
    public Object rollback(Context ctx) {
        return handle(ctx, DynamicDataSourceClusterSync.ACTION_ROLLBACK);
    }

    private Object handle(Context ctx, String action) {
        ctx.headerSet(DynamicDataSourceClusterSync.NODE_ID_HEADER, clusterSync.currentNodeId());
        var id = parseId(ctx.param("id"));
        clusterSync.validateAndConsumeToken(ctx.header(DynamicDataSourceClusterSync.TOKEN_HEADER), id, action);
        if (DynamicDataSourceClusterSync.ACTION_PREPARE.equals(action)) {
            dyDataSourceService.prepareLocal(id);
        } else {
            dyDataSourceService.rollbackLocal(id);
        }
        return ApiResult.ok();
    }

    private static Long parseId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ArgumentException("数据源ID不能为空");
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new ArgumentException("数据源ID格式非法");
        }
    }
}
