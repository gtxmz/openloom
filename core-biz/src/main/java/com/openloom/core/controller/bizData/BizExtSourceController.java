package com.openloom.core.controller.bizData;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.bizQuery.BizExtSourceDTO;
import com.openloom.core.service.bizData.IBizExtSourceService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

/**
 * 外部只读数据源模型配置：一个模型一份配置，仅平台管理员使用。
 */
@Controller
@Mapping("/bizExtSource")
@Post
@Slf4j
public class BizExtSourceController {
    @Inject
    private IBizExtSourceService bizExtSourceService;

    /**
     * 按模型ID读取外部数据源配置
     *
     * @param modelId 数据模型ID
     * @return 配置；未配置时为 null
     */
    @Mapping("/getByModelId")
    @AuthPerm(Perms.BIZ_EXT_SOURCE_VIEW)
    public BizExtSourceDTO getByModelId(@NotNull(message = "数据模型ID不能为空") Long modelId) {
        return bizExtSourceService.getByModelId(modelId);
    }

    /**
     * 保存外部数据源配置（按模型ID upsert）
     *
     * @param dto 配置
     * @return 保存后的配置
     */
    @Mapping("/save")
    @AuthPerm(Perms.BIZ_EXT_SOURCE_EDIT)
    @Log(module = "外部只读数据源", businessType = BusinessType.ADD_OR_UPDATE)
    public BizExtSourceDTO save(@Validated BizExtSourceDTO dto) {
        return bizExtSourceService.save(dto);
    }

    /**
     * 按模型ID删除外部数据源配置
     *
     * @param modelId 数据模型ID
     */
    @Mapping("/deleteByModelId")
    @AuthPerm(Perms.BIZ_EXT_SOURCE_EDIT)
    @Log(module = "外部只读数据源", businessType = BusinessType.DELETE)
    public void deleteByModelId(@NotNull(message = "数据模型ID不能为空") Long modelId) {
        bizExtSourceService.deleteByModelId(modelId);
    }
}
