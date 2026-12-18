package com.openloom.core.controller.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.ai.AiSceneQuery;
import com.openloom.core.domain.ai.AiSceneVersionListDTO;
import com.openloom.core.domain.ai.AiSceneVersionOpDTO;
import com.openloom.core.domain.ai.SysAiSceneDTO;
import com.openloom.core.domain.ai.SysAiSceneListDTO;
import com.openloom.core.service.ai.IAiSceneService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * AI生成场景配置
 *
 */
@Controller
@Mapping("/aiScene")
@Post
public class AiSceneController {
    /**
     * AI生成场景服务
     */
    @Inject
    protected IAiSceneService aiSceneService;

    /**
     * 分页查询场景列表
     *
     * @param query 查询条件
     * @return 场景分页列表
     */
    @Mapping("/list")
    @SuperAdmin
    public EasyPageResult<SysAiSceneListDTO> list(AiSceneQuery query) {
        return aiSceneService.getPageList(query);
    }

    /**
     * 查询场景详情
     *
     * @param id 场景id
     * @return 场景详情
     */
    @Mapping("/get")
    @SuperAdmin
    public SysAiSceneDTO get(@NotNull(message = "id不能为空") Long id) {
        return aiSceneService.getDtoById(id);
    }

    /**
     * 新增场景
     *
     * @param dto 场景配置
     */
    @Mapping("/add")
    @SuperAdmin
    @Log(module = "AI生成场景", businessType = BusinessType.ADD)
    public void add(@Validated @NotNull(message = "参数不能为null") SysAiSceneDTO dto) {
        aiSceneService.add(dto);
    }

    /**
     * 更新场景
     *
     * @param dto 场景配置
     */
    @Mapping("/update")
    @SuperAdmin
    @Log(module = "AI生成场景", businessType = BusinessType.UPDATE)
    public void update(@Validated @NotNull(message = "参数不能为null") SysAiSceneDTO dto) {
        aiSceneService.update(dto);
    }

    /**
     * 删除场景
     *
     * @param ids 场景id列表
     */
    @Mapping("/delete")
    @SuperAdmin
    @Log(module = "AI生成场景", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "参数不能为null") @Validated List<Long> ids) {
        aiSceneService.delete(ids);
    }

    /**
     * 启用或停用场景
     *
     * @param id      场景id
     * @param enabled 是否启用
     */
    @Mapping("/setEnabled")
    @SuperAdmin
    @Log(module = "AI生成场景", businessType = BusinessType.UPDATE)
    public void setEnabled(@NotNull(message = "id不能为空") Long id, @NotNull(message = "启用状态不能为空") Boolean enabled) {
        aiSceneService.setEnabled(id, enabled);
    }

    /**
     * 查询场景的历史版本列表
     *
     * @param id 场景id
     * @return 版本列表（版本号倒序）
     */
    @Mapping("/versionList")
    @SuperAdmin
    public List<AiSceneVersionListDTO> versionList(@NotNull(message = "id不能为空") Long id) {
        return aiSceneService.getVersionList(id);
    }

    /**
     * 发布指定版本
     *
     * @param dto 场景id与目标版本号
     */
    @Mapping("/publish")
    @SuperAdmin
    @Log(module = "AI生成场景", businessType = BusinessType.UPDATE)
    public void publish(@Validated @NotNull(message = "参数不能为null") AiSceneVersionOpDTO dto) {
        aiSceneService.publish(dto);
    }

    /**
     * 回滚到指定版本（写入新版本草稿，需再发布才生效）
     *
     * @param dto 场景id与目标版本号
     */
    @Mapping("/rollback")
    @SuperAdmin
    @Log(module = "AI生成场景", businessType = BusinessType.UPDATE)
    public void rollback(@Validated @NotNull(message = "参数不能为null") AiSceneVersionOpDTO dto) {
        aiSceneService.rollback(dto);
    }
}
