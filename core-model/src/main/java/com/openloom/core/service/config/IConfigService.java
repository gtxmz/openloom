package com.openloom.core.service.config;

import com.openloom.core.domain.config.SimpleConfigDTO;
import com.openloom.core.domain.config.SysConfigDTO;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface IConfigService {
    /**
     * 根据键名查询配置值
     *
     * @param key 键名
     * @return 键值
     */
    String getString(String key);

    /**
     * 批量查询配置值：先一次读缓存，缓存未命中的键再查库回填；键缺失时对应值为 null
     *
     * @param keys 键名列表
     * @return 键名到配置值的映射（包含全部入参键）
     */
    Map<String, String> getStrings(Collection<String> keys);

    Integer getInteger(String key);

    Long getLong(String key);

    Boolean getBoolean(String key);

    Float getFloat(String key);

    /**
     * 根据键名查询配置值并转为双精度浮点
     *
     * @param key 键名
     * @return 键值；缺失或非数字时返回 null
     */
    Double getDouble(String key);

    List<String> getStringList(String key);

    List<SysConfigDTO> getList(SysConfigDTO query);

    /**
     * 根据键名从数据库查询配置的对应实体对象
     *
     * @param key 键名
     */
    SysConfigDTO getConfig(String key);

    /**
     * 根据键名更新配置值
     *
     * @param key 键名
     * @param val 配置值
     */
    void updateValue(String key, String val);

    /**
     * 通过实体对象来更新数据
     *
     * @param config 系统配置的实体对象
     */
    void addOrUpdate(SysConfigDTO config);

    /**
     * 批量更新配置
     * @param list 配置列表
     */
    void batchUpdate(List<SimpleConfigDTO> list);
    /**
     * 根据键名删除指定的配置
     *
     * @param key 键名
     */
    void remove(String key);

    /**
     * 根据id删除指定的配置
     * @param id id
     */
    void remove(Long id);

    /**
     * 重载缓存
     */
    void reloadCache();
}
