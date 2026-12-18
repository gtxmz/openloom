package com.openloom.core.service.bizData;

import com.openloom.core.domain.bizQuery.BizExtSourceDTO;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 外部只读数据源模型配置服务。
 *
 * <p>一个数据模型最多一份配置；配置保存时校验数据源存在且已启用、对象类型与对象名合法，
 * 读取时按模型ID缓存（外部源增删改按 tag 整体失效）。</p>
 */
public interface IBizExtSourceService {
    /**
     * 按模型ID读取外部源配置
     *
     * @param modelId 数据模型ID
     * @return 配置；模型未配置外部源时返回 null
     */
    BizExtSourceDTO getByModelId(@NotNull(message = "数据模型ID不能为空") Long modelId);

    /**
     * 保存外部源配置（按模型ID upsert，readOnly 恒为 true）
     *
     * @param dto 配置
     * @return 保存后的配置（含配置ID）
     */
    BizExtSourceDTO save(@NotNull(message = "参数不能为空") BizExtSourceDTO dto);

    /**
     * 按模型ID删除外部源配置（模型删除时一并清理）
     *
     * @param modelId 数据模型ID
     */
    void deleteByModelId(@NotNull(message = "数据模型ID不能为空") Long modelId);
}
