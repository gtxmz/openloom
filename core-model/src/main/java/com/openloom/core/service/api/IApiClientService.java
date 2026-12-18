package com.openloom.core.service.api;

import com.openloom.core.domain.api.SysApiClientEntity;
import com.openloom.core.domain.api.SysApiClientDTO;
import okhttp3.OkHttpClient;

import java.util.List;

/**
 * okhttp客户端配置服务
 */
public interface IApiClientService {
    /**
     * 根据id获取OkHttpClient的builder
     *
     * @param id id
     * @return OkHttpClient
     */
    OkHttpClient getHttpClientById(Long id);

    /**
     * 根据实体构建OkHttpClient的builder
     *
     * @param entity okhttp客户端配置实体
     * @return OkHttpClient
     */
    OkHttpClient getHttpClientByEntity(SysApiClientEntity entity);

    /**
     * 根据实体构建OkHttpClient，不走缓存，适合直接传入内存配置的临时客户端
     *
     * @param entity okhttp客户端配置实体
     * @return OkHttpClient
     */
    OkHttpClient buildHttpClient(SysApiClientEntity entity);

    /**
     * 根据名称查询
     *
     * @param name 名称
     * @return okhttp客户端配置
     */
    SysApiClientEntity getByName(String name);

    /**
     * 根据id查询
     *
     * @param id id
     * @return okhttp客户端配置
     */
    SysApiClientEntity getById(Long id);

    /**
     * 查询列表
     *
     * @return okhttp客户端配置列表
     */
    List<SysApiClientEntity> getList();

    /**
     * 更新okhttp客户端配置
     *
     * @param dto okhttp客户端配置
     */
    void update(SysApiClientDTO dto);

    /**
     * 新增okhttp客户端配置
     *
     * @param dto okhttp客户端配置
     */
    void add(SysApiClientDTO dto);

    /**
     * 删除okhttp客户端配置
     *
     * @param ids okhttp客户端配置的id列表
     */
    void delete(List<Long> ids);

    /**
     * 查询vo列表
     *
     * @return okhttp客户端配置vo列表
     */
    List<SysApiClientDTO> getVoList();
}
