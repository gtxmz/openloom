package com.openloom.core.service.bizQuery;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.bizQuery.BizQueryPlanListDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptDebugQuery;
import com.openloom.core.domain.bizQuery.BizQueryScriptDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptListDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptPageSortQuery;
import com.openloom.core.domain.bizQuery.BizQueryScriptVersionDTO;
import com.openloom.core.query.QueryScriptResult;

import java.util.List;

/**
 * 查询脚本服务：维护脚本工作副本、发布版本链与方案绑定关系。
 * <p>工作副本（主表 content 等四类声明）只供编辑器读写；运行期一律经 {@link #getPublished(Long)}
 * 取「当前生效版本」的版本快照，保证未发布的改动不会直接影响线上。</p>
 */
public interface IBizQueryScriptService {
    /**
     * 查询脚本分页列表（不含脚本内容）
     *
     * @param query 分页与筛选条件
     * @return 脚本分页结果
     */
    EasyPageResult<BizQueryScriptListDTO> page(BizQueryScriptPageSortQuery query);

    /**
     * 查询脚本详情（主表工作副本，编辑态回显）
     *
     * @param id 脚本ID
     * @return 脚本详情
     */
    BizQueryScriptDTO getById(Long id);

    /**
     * 新增或更新脚本工作副本（名称同类型内唯一；编译失败或能力声明缺失时拒绝保存）
     *
     * @param dto 脚本详情
     * @return 脚本ID（新增时由服务端生成，供「保存并发布」直接续接发布）
     */
    Long addOrUpdate(BizQueryScriptDTO dto);

    /**
     * 删除脚本（被查询方案绑定时拒绝删除，版本行保留）
     *
     * @param id 脚本ID
     */
    void delete(Long id);

    /**
     * 查询脚本发布历史（版本号倒序）
     *
     * @param scriptId 脚本ID
     * @param pageNum  页码
     * @param pageSize 每页行数
     * @return 版本分页结果
     */
    EasyPageResult<BizQueryScriptVersionDTO> pageVersions(Long scriptId, Integer pageNum, Integer pageSize);

    /**
     * 发布脚本：编译校验通过后把工作副本快照写入新版本行，并推进当前生效版本指针
     *
     * @param id 脚本ID
     */
    void publish(Long id);

    /**
     * 回滚到指定历史版本：当前生效版本指针与主表工作副本都回到该版本快照
     *
     * @param id      脚本ID
     * @param version 目标版本号
     */
    void rollback(Long id, Integer version);

    /**
     * 查询绑定了该脚本的启用方案（方案脚本/查询前钩子/查询后钩子任一），删除前影响面提示用
     *
     * @param id 脚本ID
     * @return 受影响方案列表
     */
    List<BizQueryPlanListDTO> affectedPlans(Long id);

    /**
     * 试运行脚本（只读；不做能力与方案校验，权限由接口层控制）
     *
     * @param query 试运行参数
     * @return 执行结果（含耗时、行数与列对照告警）
     */
    QueryScriptResult debug(BizQueryScriptDebugQuery query);

    /**
     * 取脚本当前生效版本（运行期唯一入口），未发布时抛业务异常
     *
     * @param id 脚本ID
     * @return 生效版本的脚本快照
     */
    BizQueryScriptDTO getPublished(Long id);
}
