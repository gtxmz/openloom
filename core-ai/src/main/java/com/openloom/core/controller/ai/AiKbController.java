package com.openloom.core.controller.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.ai.AiKbQuery;
import com.openloom.core.domain.ai.SysAiKbDTO;
import com.openloom.core.domain.ai.SysAiKbListDTO;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.service.ai.IAiKbService;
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
 * AI知识库
 */
@Controller
@Mapping("/aiKb")
@Valid
@XSlf4j
@Post
public class AiKbController {
    @Inject
    private IAiKbService aiKbService;

    /**
     * 分页查询知识库列表
     *
     * @param query 查询条件
     * @return 知识库分页列表
     */
    @Mapping("/list")
    @AuthPerm(Perms.AI_KB_LIST)
    public EasyPageResult<SysAiKbListDTO> list(AiKbQuery query) {
        return aiKbService.getPageList(query);
    }

    /**
     * 查询知识库详情
     *
     * @param id 知识库id
     * @return 知识库详情
     */
    @Mapping("/get")
    @AuthPerm(Perms.AI_KB_LIST)
    public SysAiKbDTO get(@NotNull(message = "id不能为空") Long id) {
        return aiKbService.getDtoById(id);
    }

    /**
     * 查询知识库下拉列表
     *
     * @return 下拉列表
     */
    @Mapping("/labelValueList")
    @AuthPerm(Perms.AI_KB_LIST)
    public List<LabelValue> labelValueList() {
        return aiKbService.getLabelValueList();
    }

    /**
     * 新增知识库
     *
     * @param dto 知识库配置
     */
    @Mapping("/add")
    @SuperAdmin
    @Log(businessType = BusinessType.ADD, module = "AI知识库")
    public void add(@Validated @NotNull(message = "参数不能为null") SysAiKbDTO dto) {
        aiKbService.add(dto);
    }

    /**
     * 更新知识库（向量化模型或分块参数变更时，库内文档自动重新编码）
     *
     * @param dto 知识库配置
     */
    @Mapping("/update")
    @SuperAdmin
    @Log(businessType = BusinessType.UPDATE, module = "AI知识库")
    public void update(@Validated @NotNull(message = "参数不能为null") SysAiKbDTO dto) {
        aiKbService.update(dto);
    }

    /**
     * 删除知识库（级联删除库内文档与编码数据）
     *
     * @param ids 知识库id列表
     */
    @Mapping("/delete")
    @SuperAdmin
    @Log(businessType = BusinessType.DELETE, module = "AI知识库")
    public void delete(@NotNull(message = "参数不能为null") @Validated List<Long> ids) {
        aiKbService.delete(ids);
    }
}
