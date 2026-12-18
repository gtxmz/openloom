package com.openloom.core.controller.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.ai.AiAppQuery;
import com.openloom.core.domain.ai.SysAiAppDTO;
import com.openloom.core.domain.ai.SysAiAppListDTO;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.service.ai.IAiAppService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * AI应用
 */
@Controller
@Mapping("/aiApp")
@Valid
@XSlf4j
@Post
public class AiAppController {
    @Inject
    private IAiAppService aiAppService;

    /**
     * 分页查询应用列表
     *
     * @param query 查询条件
     * @return 应用分页列表
     */
    @Mapping("/list")
    @AuthPerm(Perms.AI_APP_LIST)
    public EasyPageResult<SysAiAppListDTO> list(AiAppQuery query) {
        return aiAppService.getPageList(query);
    }

    /**
     * 查询应用详情（含关联知识库id列表）
     *
     * @param id 应用ID
     * @return 应用详情
     */
    @Mapping("/get")
    @AuthPerm(Perms.AI_APP_LIST)
    public SysAiAppDTO get(@NotNull(message = "id不能为空") Long id) {
        return aiAppService.getDtoById(id);
    }

    /**
     * 查询已发布应用下拉列表（供动态页面设计器选择）
     *
     * @return 下拉列表
     */
    @Mapping("/publishedList")
    @AuthPerm(Perms.AI_APP_LIST)
    public List<LabelValue> publishedList() {
        return aiAppService.getPublishedList();
    }

    /**
     * 新增应用（初始状态为草稿）
     *
     * @param dto 应用配置
     */
    @Mapping("/add")
    @SuperAdmin
    @Log(businessType = BusinessType.ADD, module = "AI应用")
    public void add(@Validated @NotNull(message = "参数不能为null") SysAiAppDTO dto) {
        aiAppService.add(dto);
    }

    /**
     * 更新应用（kbIds为null表示不修改关联知识库）
     *
     * @param dto 应用配置
     */
    @Mapping("/update")
    @SuperAdmin
    @Log(businessType = BusinessType.UPDATE, module = "AI应用")
    public void update(@Validated @NotNull(message = "参数不能为null") SysAiAppDTO dto) {
        aiAppService.update(dto);
    }

    /**
     * 删除应用（关联的知识库关系一并删除，历史会话保留）
     *
     * @param ids 应用ID列表
     */
    @Mapping("/delete")
    @SuperAdmin
    @Log(businessType = BusinessType.DELETE, module = "AI应用")
    public void delete(@NotNull(message = "参数不能为null") @Validated List<Long> ids) {
        aiAppService.delete(ids);
    }

    /**
     * 发布应用（校验对话模型可用）
     *
     * @param id 应用ID
     */
    @Mapping("/publish")
    @SuperAdmin
    @Log(businessType = BusinessType.UPDATE, module = "AI应用")
    public void publish(@NotNull(message = "id不能为空") Long id) {
        aiAppService.publish(id);
    }

    /**
     * 取消发布应用（回到草稿状态，不可被聊天组件选用；已配置页面的对话将不可用）
     *
     * @param id 应用ID
     */
    @Mapping("/unpublish")
    @SuperAdmin
    @Log(businessType = BusinessType.UPDATE, module = "AI应用")
    public void unpublish(@NotNull(message = "id不能为空") Long id) {
        aiAppService.unpublish(id);
    }
}
