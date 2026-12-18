package com.openloom.core.controller.bizQuery;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.bizQuery.BizQueryPlanListDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptDebugQuery;
import com.openloom.core.domain.bizQuery.BizQueryScriptListDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptPageSortQuery;
import com.openloom.core.domain.bizQuery.BizQueryScriptVersionDTO;
import com.openloom.core.query.QueryScriptResult;
import com.openloom.core.service.bizQuery.IBizQueryScriptService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * 业务查询脚本：脚本工作副本维护、版本发布/回滚与试运行（平台设计端使用）。
 */
@Controller
@Mapping("/bizQueryScript")
@Post
@XSlf4j
public class QueryScriptController {
    @Inject
    private IBizQueryScriptService bizQueryScriptService;

    /**
     * 查询脚本分页列表
     *
     * @param query 分页与筛选条件
     * @return 脚本分页结果（不含脚本内容）
     */
    @Mapping("/page")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_DEV)
    public EasyPageResult<BizQueryScriptListDTO> page(@Validated @NotNull(message = "查询参数不能为空") BizQueryScriptPageSortQuery query) {
        return bizQueryScriptService.page(query);
    }

    /**
     * 查询脚本详情
     *
     * @param id 脚本ID
     * @return 脚本工作副本
     */
    @Mapping("/getById")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_DEV)
    public BizQueryScriptDTO getById(@NotNull(message = "id不能为空") Long id) {
        return bizQueryScriptService.getById(id);
    }

    /**
     * 新增或更新查询脚本（仅保存工作副本，不改变生效版本）
     *
     * @param dto 脚本详情
     * @return 脚本ID（前端「保存并发布」据此续接发布）
     */
    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_DEV)
    @Log(module = "bizQueryScript", businessType = BusinessType.ADD_OR_UPDATE)
    public Long addOrUpdate(@Validated @NotNull(message = "参数不能为空") BizQueryScriptDTO dto) {
        return bizQueryScriptService.addOrUpdate(dto);
    }

    /**
     * 删除查询脚本（被方案绑定时拒绝）
     *
     * @param id 脚本ID
     */
    @Mapping("/delete")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_DEV)
    @Log(module = "bizQueryScript", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "id不能为空") Long id) {
        bizQueryScriptService.delete(id);
    }

    /**
     * 查询脚本发布历史
     *
     * @param scriptId 脚本ID
     * @param pageNum  页码
     * @param pageSize 每页行数
     * @return 版本分页结果
     */
    @Mapping("/pageVersions")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_DEV)
    public EasyPageResult<BizQueryScriptVersionDTO> pageVersions(@NotNull(message = "脚本ID不能为空") Long scriptId,
                                                                 @NotNull(message = "页码不能为空") Integer pageNum,
                                                                 @NotNull(message = "每页行数不能为空") Integer pageSize) {
        return bizQueryScriptService.pageVersions(scriptId, pageNum, pageSize);
    }

    /**
     * 发布查询脚本
     *
     * @param id 脚本ID
     */
    @Mapping("/publish")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_PUBLISH)
    @Log(module = "bizQueryScript", businessType = BusinessType.UPDATE)
    public void publish(@NotNull(message = "id不能为空") Long id) {
        bizQueryScriptService.publish(id);
    }

    /**
     * 回滚查询脚本到指定历史版本
     *
     * @param id      脚本ID
     * @param version 目标版本号
     */
    @Mapping("/rollback")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_PUBLISH)
    @Log(module = "bizQueryScript", businessType = BusinessType.UPDATE)
    public void rollback(@NotNull(message = "id不能为空") Long id,
                         @NotNull(message = "版本号不能为空") Integer version) {
        bizQueryScriptService.rollback(id, version);
    }

    /**
     * 查询绑定了该脚本的启用方案（删除前影响面提示）
     *
     * @param id 脚本ID
     * @return 受影响方案列表
     */
    @Mapping("/affectedPlans")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_DEV)
    public List<BizQueryPlanListDTO> affectedPlans(@NotNull(message = "id不能为空") Long id) {
        return bizQueryScriptService.affectedPlans(id);
    }

    /**
     * 试运行查询脚本
     *
     * @param query 试运行参数
     * @return 执行结果（含耗时、行数与列对照告警）
     */
    @Mapping("/debug")
    @AuthPerm(Perms.BIZ_QUERY_SCRIPT_DEBUG)
    public QueryScriptResult debug(@Validated @NotNull(message = "参数不能为空") BizQueryScriptDebugQuery query) {
        return bizQueryScriptService.debug(query);
    }
}
