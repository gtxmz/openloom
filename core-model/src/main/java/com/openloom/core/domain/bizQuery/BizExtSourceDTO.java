package com.openloom.core.domain.bizQuery;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 外部只读数据源模型配置（一个模型一份配置，与模型ID一一对应）。
 *
 * <p>配置只描述「从哪个动态数据源、读哪个表/视图、如何隔离租户」，
 * 具体字段到外部列的映射保存在模型字段行的 extColumn 上。</p>
 */
@Data
public class BizExtSourceDTO {
    /**
     * 配置ID（保存时为空=新增）
     */
    private Long id;
    /**
     * 数据模型ID
     */
    @NotNull(message = "数据模型ID不能为空")
    private Long modelId;
    /**
     * 动态数据源ID（必须存在且已启用）
     */
    @NotNull(message = "数据源ID不能为空")
    private Long datasourceId;
    /**
     * 对象类型：TABLE 表 / VIEW 视图
     */
    @Length(max = 20, message = "对象类型长度不能超过20个字符")
    private String objectType;
    /**
     * 外部表或视图名（单段标识符，不含 schema 前缀）
     */
    @Length(max = 200, message = "对象名长度不能超过200个字符")
    private String objectName;
    /**
     * 附加参数JSON（预留，对象形式；空=不配置）
     */
    private String paramJson;
    /**
     * 租户隔离列（空=不追加租户条件；配置后所有读取都追加 列=当前租户ID）
     */
    @Length(max = 50, message = "租户隔离列长度不能超过50个字符")
    private String tenantColumn;
    /**
     * 是否只读（外部源恒为 true，服务端写入时强制）
     */
    private Boolean readOnly;

    /**
     * 转换为实体（readOnly 由服务端在保存时强制为 true，请求值不信任）
     *
     * @return 实体
     */
    public SysBizExtSourceEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizExtSourceEntity.class);
    }
}
