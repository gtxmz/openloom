package com.openloom.core.service.api;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.api.*;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.domain.log.SysReqLogEntity;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.liquor.eval.CodeSpec;

import java.util.List;

/**
 * API（调用外部的）配置服务
 */
public interface IApiConfigService {
    /**
     * 根据编码查询API配置信息
     *
     * @param code API配置编码
     * @return API配置信息
     */
    @Nullable
    SysApiConfigEntity getByCode(String code);

    /**
     * 根据编码获取处理请求的脚本代码申明
     *
     * @param code API配置编码
     * @return 脚本的代码申明
     */
    @Nullable
    CodeSpec getRequestScriptCodeSpec(String code);

    /**
     * 根据编码获取处理结果分析的脚本代码申明
     *
     * @param code API配置编码
     * @return 脚本的代码申明
     */
    @Nullable
    CodeSpec getResultAnalyzerCodeSpec(String code);

    /**
     * 根据ID查询API配置信息
     *
     * @param id API配置ID
     * @return API配置信息
     */
    @Nullable
    SysApiConfigEntity getById(Long id);

    /**
     * 获取API配置列表
     *
     * @return API配置列表
     */
    @NonNull
    List<SysApiConfigDTO> getList();

    /**
     * 获取API配置分页列表
     *
     * @param query 查询参数
     * @return API配置分页列表
     */
    @NonNull
    EasyPageResult<SysApiConfigDTO> getPageList(ApiConfigQuery query);

    /**
     * 更新API配置信息
     *
     * @param dto API配置信息
     */
    void update(SysApiConfigDTO dto);

    /**
     * 新增API配置信息
     *
     * @param dto API配置信息
     */
    void add(SysApiConfigDTO dto);

    /**
     * 删除API配置信息
     *
     * @param ids API配置ID列表
     */
    void delete(List<Long> ids);

    /**
     * 保存API请求日志
     *
     * @param logEntity API请求日志
     */
    void saveLog(SysReqLogEntity logEntity);

    /**
     * 新增或更新API客户端信息
     *
     * @param dto API客户端信息
     */
    void addOrUpdateClient(SysApiClientDTO dto);

    /**
     * 删除API客户端信息
     *
     * @param ids API客户端ID列表
     */
    void deleteClient(List<Long> ids);

    /**
     * 获取API配置下拉列表
     */
    List<LabelValue> getLabelValueList();

    /**
     * 获取API客户端列表
     */
    List<SysApiClientDTO> getClientList();

    /**
     * 获取建议参数的API客户端列表
     */
    List<SimpleApiClientDTO> getSimpleClientList();
}
