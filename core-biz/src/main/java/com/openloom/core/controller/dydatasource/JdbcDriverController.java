package com.openloom.core.controller.dydatasource;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.dydatasource.JdbcDriverDTO;
import com.openloom.core.domain.dydatasource.JdbcDriverQuery;
import com.openloom.core.domain.dydatasource.JdbcDriverUpdateDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigDTO;
import com.openloom.core.service.dydatasource.IJdbcDriverService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * 自定义 JDBC 驱动管理。
 * <p>上传的 JAR 会在进程内加载并执行，属于最高风险操作，全部接口仅超级管理员可用（类级 {@code @SuperAdmin}）。</p>
 */
@Controller
@Mapping("/master/jdbcDriver")
@Post
@XSlf4j
@SuperAdmin
public class JdbcDriverController {
    @Inject
    private IJdbcDriverService jdbcDriverService;

    /**
     * 全部数据库类型配置行（上传页选择类型用）
     *
     * @return 类型配置列表
     */
    @Mapping("/types")
    public List<SysDynamicDataSourceConfigDTO> types() {
        return jdbcDriverService.getTypeOptions();
    }

    /**
     * 驱动列表
     *
     * @param query 筛选条件（类型、名称）
     * @return 驱动列表
     */
    @Mapping("/list")
    public List<JdbcDriverDTO> list(JdbcDriverQuery query) {
        return jdbcDriverService.getList(query);
    }

    /**
     * 驱动详情（含文件清单）
     *
     * @param id 驱动ID
     * @return 驱动详情
     */
    @Mapping("/detail")
    public JdbcDriverDTO detail(@NotNull(message = "驱动ID不能为空") Long id) {
        return jdbcDriverService.detail(id);
    }

    /**
     * 上传驱动 JAR（支持主包 + 依赖包多文件）
     *
     * @param files    驱动 JAR
     * @param configId 数据库类型配置ID
     * @param name     驱动名称
     * @param remark   备注
     * @return 新建的驱动
     */
    @Mapping("/upload")
    @Log(module = "JDBC驱动", businessType = BusinessType.ADD)
    public JdbcDriverDTO upload(UploadedFile[] files,
                                @NotNull(message = "数据库类型不能为空") Long configId,
                                @NotBlank(message = "驱动名称不能为空") String name,
                                String remark) {
        return jdbcDriverService.upload(files, configId, name, remark);
    }

    /**
     * 修改元信息与默认驱动类（不支持替换文件）
     *
     * @param dto 修改参数
     */
    @Mapping("/update")
    @Log(module = "JDBC驱动", businessType = BusinessType.UPDATE)
    public void update(@Validated JdbcDriverUpdateDTO dto) {
        jdbcDriverService.update(dto);
    }

    /**
     * 启用/停用驱动
     *
     * @param id     驱动ID
     * @param enable 启用状态
     */
    @Mapping("/enable")
    @Log(module = "JDBC驱动", businessType = BusinessType.UPDATE)
    public void enable(@NotNull(message = "驱动ID不能为空") Long id,
                       @NotNull(message = "启用状态不能为空") Boolean enable) {
        jdbcDriverService.enable(id, enable);
    }

    /**
     * 删除驱动（被数据源引用时拒绝）
     *
     * @param id 驱动ID
     */
    @Mapping("/delete")
    @Log(module = "JDBC驱动", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "驱动ID不能为空") Long id) {
        jdbcDriverService.delete(id);
    }
}
