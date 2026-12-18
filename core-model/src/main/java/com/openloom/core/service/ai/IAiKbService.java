package com.openloom.core.service.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.ai.AiKbQuery;
import com.openloom.core.domain.ai.SysAiKbDTO;
import com.openloom.core.domain.ai.SysAiKbListDTO;
import com.openloom.core.kernel.common.LabelValue;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * AI知识库服务
 */
public interface IAiKbService {
    /**
     * 根据ID查询知识库详情
     *
     * @param id 知识库id
     * @return 知识库详情
     */
    @Nullable
    SysAiKbDTO getDtoById(Long id);

    /**
     * 获取知识库分页列表
     *
     * @param query 查询条件
     * @return 知识库分页列表
     */
    @NonNull
    EasyPageResult<SysAiKbListDTO> getPageList(AiKbQuery query);

    /**
     * 获取知识库下拉列表
     *
     * @return 知识库下拉列表
     */
    @NonNull
    List<LabelValue> getLabelValueList();

    /**
     * 新增知识库
     *
     * @param dto 知识库配置
     */
    void add(SysAiKbDTO dto);

    /**
     * 更新知识库（向量化模型或分块参数变更时，库内文档自动重新编码）
     *
     * @param dto 知识库配置
     */
    void update(SysAiKbDTO dto);

    /**
     * 删除知识库（级联删除库内文档与编码数据）
     *
     * @param ids 知识库id列表
     */
    void delete(List<Long> ids);
}
