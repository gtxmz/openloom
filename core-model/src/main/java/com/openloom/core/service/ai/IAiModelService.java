package com.openloom.core.service.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.ai.AiModelQuery;
import com.openloom.core.domain.ai.AiModelTypeEnum;
import com.openloom.core.domain.ai.SysAiModelDTO;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.domain.ai.SysAiModelListDTO;
import com.openloom.core.kernel.common.LabelValue;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * AI模型配置服务
 */
public interface IAiModelService {
    /**
     * 根据ID查询模型实体（含解密后的密钥，仅限服务端内部调用，禁止对外返回）
     *
     * @param id 模型ID
     * @return 模型实体
     */
    @Nullable
    SysAiModelEntity getById(Long id);

    /**
     * 根据ID查询模型详情（不含密钥）
     *
     * @param id 模型ID
     * @return 模型详情
     */
    @Nullable
    SysAiModelDTO getDtoById(Long id);

    /**
     * 获取模型分页列表（不含密钥）
     *
     * @param query 查询条件
     * @return 模型分页列表
     */
    @NonNull
    EasyPageResult<SysAiModelListDTO> getPageList(AiModelQuery query);

    /**
     * 获取指定类型的启用模型下拉列表
     *
     * @param type 模型类型（为null时不限类型）
     * @return 下拉列表
     */
    @NonNull
    List<LabelValue> getLabelValueList(AiModelTypeEnum type);

    /**
     * 测试模型连通性
     * 传入的apiKey为空且id非空时使用已保存的密钥
     *
     * @param dto 模型配置
     */
    void test(SysAiModelDTO dto);

    /**
     * 新增模型配置
     *
     * @param dto 模型配置
     */
    void add(SysAiModelDTO dto);

    /**
     * 更新模型配置（apiKey为空表示不修改）
     *
     * @param dto 模型配置
     */
    void update(SysAiModelDTO dto);

    /**
     * 删除模型配置
     *
     * @param ids 模型ID列表
     */
    void delete(List<Long> ids);
}
