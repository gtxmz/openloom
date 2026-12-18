package com.openloom.core.service.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.ai.AiAppQuery;
import com.openloom.core.domain.ai.SysAiAppDTO;
import com.openloom.core.domain.ai.SysAiAppListDTO;
import com.openloom.core.kernel.common.LabelValue;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * AI应用服务
 */
public interface IAiAppService {
    /**
     * 根据ID查询应用详情（含关联知识库id列表）
     *
     * @param id 应用ID
     * @return 应用详情
     */
    @Nullable
    SysAiAppDTO getDtoById(Long id);

    /**
     * 获取应用分页列表
     *
     * @param query 查询条件
     * @return 应用分页列表
     */
    @NonNull
    EasyPageResult<SysAiAppListDTO> getPageList(AiAppQuery query);

    /**
     * 获取已发布应用下拉列表（供动态页面设计器选择）
     *
     * @return 下拉列表
     */
    @NonNull
    List<LabelValue> getPublishedList();

    /**
     * 新增应用（初始状态为草稿）
     *
     * @param dto 应用配置
     */
    void add(SysAiAppDTO dto);

    /**
     * 更新应用（kbIds为null表示不修改关联知识库）
     *
     * @param dto 应用配置
     */
    void update(SysAiAppDTO dto);

    /**
     * 删除应用（关联的知识库关系一并删除，历史会话保留）
     *
     * @param ids 应用ID列表
     */
    void delete(List<Long> ids);

    /**
     * 发布应用（校验对话模型可用）
     *
     * @param id 应用ID
     */
    void publish(Long id);

    /**
     * 取消发布应用（回到草稿状态，不可被聊天组件选用）
     *
     * @param id 应用ID
     */
    void unpublish(Long id);
}
