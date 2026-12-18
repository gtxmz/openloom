package com.openloom.core.service.dydatasource;

import com.openloom.core.domain.dydatasource.JdbcDriverDTO;
import com.openloom.core.domain.dydatasource.JdbcDriverOptionDTO;
import com.openloom.core.domain.dydatasource.JdbcDriverQuery;
import com.openloom.core.domain.dydatasource.JdbcDriverUpdateDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigDTO;
import com.openloom.core.domain.dydatasource.SysJdbcDriverEntity;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 自定义 JDBC 驱动管理：上传解析、元信息修改、启停、删除与数据源下拉选项。
 * <p>本能力允许上传并在进程内加载任意 JAR，仅超级管理员可用（控制器类级 {@code @SuperAdmin} 拦截）。</p>
 */
public interface IJdbcDriverService {
    /**
     * 全部数据库类型配置行（上传页选择类型用，不做内置驱动可用性过滤）
     *
     * @return 类型配置列表
     */
    List<SysDynamicDataSourceConfigDTO> getTypeOptions();

    /**
     * 驱动列表
     *
     * @param query 筛选条件
     * @return 驱动列表
     */
    List<JdbcDriverDTO> getList(JdbcDriverQuery query);

    /**
     * 驱动详情（含文件清单）
     *
     * @param id 驱动ID
     * @return 驱动详情
     */
    JdbcDriverDTO detail(@NotNull(message = "驱动ID不能为空") Long id);

    /**
     * 上传驱动：解析类名 → 落盘 → 写主表与文件表
     *
     * @param files    驱动 JAR（主包 + 依赖包，多文件）
     * @param configId 数据库类型配置ID
     * @param name     驱动名称
     * @param remark   备注
     * @return 新建的驱动
     */
    JdbcDriverDTO upload(UploadedFile[] files, @NotNull(message = "数据库类型不能为空") Long configId,
                         @NotBlank(message = "驱动名称不能为空") String name, String remark);

    /**
     * 修改元信息与默认驱动类（不支持替换文件）
     *
     * @param dto 修改参数
     */
    void update(JdbcDriverUpdateDTO dto);

    /**
     * 启用/停用驱动（停用只影响新建数据源选择，已建连接池不受影响）
     *
     * @param id     驱动ID
     * @param enable 启用状态
     */
    void enable(@NotNull(message = "驱动ID不能为空") Long id,
                @NotNull(message = "启用状态不能为空") Boolean enable);

    /**
     * 删除驱动（被数据源引用时拒绝）
     *
     * @param id 驱动ID
     */
    void delete(@NotNull(message = "驱动ID不能为空") Long id);

    /**
     * 按驱动ID取实体（数据源建池校验用）
     *
     * @param id 驱动ID
     * @return 实体，不存在返回 null
     */
    SysJdbcDriverEntity getById(Long id);

    /**
     * 批量取各类型下启用的自定义驱动选项（数据源类型下拉用）
     *
     * @param configIds 类型配置ID集合
     * @return configId → 驱动选项（无驱动的类型不出现在结果中）
     */
    Map<Long, List<JdbcDriverOptionDTO>> getEnabledOptionsByConfigIds(Collection<Long> configIds);

    /**
     * 批量取驱动名称（数据源列表回显驱动名用）
     *
     * @param ids 驱动ID集合
     * @return driverId → 驱动名称
     */
    Map<Long, String> getNamesByIds(Collection<Long> ids);
}
