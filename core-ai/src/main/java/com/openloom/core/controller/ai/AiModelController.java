package com.openloom.core.controller.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.ai.AiModelQuery;
import com.openloom.core.domain.ai.AiModelTypeEnum;
import com.openloom.core.domain.ai.SysAiModelDTO;
import com.openloom.core.domain.ai.SysAiModelListDTO;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.service.ai.IAiModelService;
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
 * AI模型配置
 */
@Controller
@Mapping("/aiModel")
@Valid
@XSlf4j
@Post
public class AiModelController {
    @Inject
    private IAiModelService aiModelService;

    /**
     * 分页查询模型列表（不含密钥）
     *
     * @param query 查询条件
     * @return 模型分页列表
     */
    @Mapping("/list")
    @AuthPerm(Perms.AI_MODEL_LIST)
    public EasyPageResult<SysAiModelListDTO> list(AiModelQuery query) {
        return aiModelService.getPageList(query);
    }

    /**
     * 查询模型详情（不含密钥）
     *
     * @param id 模型ID
     * @return 模型详情
     */
    @Mapping("/get")
    @AuthPerm(Perms.AI_MODEL_LIST)
    public SysAiModelDTO get(@NotNull(message = "id不能为空") Long id) {
        return aiModelService.getDtoById(id);
    }

    /**
     * 查询指定类型的启用模型下拉列表
     *
     * @param type 模型类型（为空时不限类型）
     * @return 下拉列表
     */
    @Mapping("/labelValueList")
    @AuthPerm(Perms.AI_MODEL_LIST)
    public List<LabelValue> labelValueList(AiModelTypeEnum type) {
        return aiModelService.getLabelValueList(type);
    }

    /**
     * 测试模型连通性（apiKey为空且id非空时使用已保存的密钥）
     *
     * @param dto 模型配置
     */
    @Mapping("/test")
    @SuperAdmin
    public void test(@Validated @NotNull(message = "参数不能为null") SysAiModelDTO dto) {
        aiModelService.test(dto);
    }

    /**
     * 新增模型
     *
     * @param dto 模型配置
     */
    @Mapping("/add")
    @SuperAdmin
    @Log(businessType = BusinessType.ADD, module = "AI模型")
    public void add(@Validated @NotNull(message = "参数不能为null") SysAiModelDTO dto) {
        aiModelService.add(dto);
    }

    /**
     * 更新模型（apiKey为空表示不修改）
     *
     * @param dto 模型配置
     */
    @Mapping("/update")
    @SuperAdmin
    @Log(businessType = BusinessType.UPDATE, module = "AI模型")
    public void update(@Validated @NotNull(message = "参数不能为null") SysAiModelDTO dto) {
        aiModelService.update(dto);
    }

    /**
     * 删除模型（被知识库或应用引用时不可删除）
     *
     * @param ids 模型ID列表
     */
    @Mapping("/delete")
    @SuperAdmin
    @Log(businessType = BusinessType.DELETE, module = "AI模型")
    public void delete(@NotNull(message = "参数不能为null") @Validated List<Long> ids) {
        aiModelService.delete(ids);
    }
}
