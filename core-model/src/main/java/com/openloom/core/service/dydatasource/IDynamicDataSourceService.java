package com.openloom.core.service.dydatasource;

import com.openloom.core.domain.dydatasource.SysDataSourceSimpleDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceEntity;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import javax.sql.DataSource;
import java.util.List;

/**
 * 动态数据源服务
 */
public interface IDynamicDataSourceService {
    List<SysDynamicDataSourceDTO> getList();

    /**
     * 读取数据源精简清单（含系统内置数据源），内部只读接口
     * <p>只返回ID、名称、类型与启停状态，不含连接串/账号/池指标；
     * 供模块内部做数据源选择与授权配置，禁止直接暴露到 Controller。</p>
     *
     * @return 数据源精简清单
     */
    List<SysDataSourceSimpleDTO> getSimpleList();
    void add(@Validated SysDynamicDataSourceDTO vo);
    void update(@Validated SysDynamicDataSourceDTO vo);
    void start(@NotNull(message = "id不能为空") Long id);
    void stop(@NotNull(message = "id不能为空") Long id);
    void delete(@NotNull(message = "id不能为空") Long id);
    List<SysDynamicDataSourceConfigDTO> getDataSourceConfigs();

    /**
     * 按ID读取已启用的动态数据源配置（外部只读模型取数前的前置校验）
     *
     * @param id 动态数据源ID
     * @return 数据源配置实体
     * @throws com.openloom.common.exception.ArgumentException 数据源不存在或未启用时抛出
     */
    SysDynamicDataSourceEntity getEnabledById(@NotNull(message = "id不能为空") Long id);

    /**
     * 按ID获取已启动的连接池（外部只读模型取数用）
     *
     * @param id 动态数据源ID
     * @return 连接池
     * @throws com.openloom.common.exception.ArgumentException 数据源不存在、未启用或连接池不可用时抛出
     */
    DataSource getDataSource(@NotNull(message = "id不能为空") Long id);

    /**
     * 在本节点按数据库期望态拉起指定已启用数据源的连接池（节点间同步准备调用，失败抛出明确原因）
     *
     * @param id 数据源ID
     */
    void prepareLocal(Long id);

    /**
     * 关闭本节点指定数据源的运行态（不写数据库状态，节点间同步回滚调用，幂等）
     *
     * @param id 数据源ID
     */
    void rollbackLocal(Long id);
}
