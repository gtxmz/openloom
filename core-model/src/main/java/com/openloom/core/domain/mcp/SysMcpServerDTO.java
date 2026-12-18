package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Pattern;

import java.time.LocalDateTime;

/**
 * MCP 服务 DTO：管理端编辑与列表展示共用
 */
@Data
public class SysMcpServerDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 服务键（URL 路径段，客户端接入地址 {@code /api/mcp/{serverKey}}）
     */
    @NotBlank(message = "服务键不能为空")
    @Length(max = 50, message = "服务键不能超过50个字符")
    @Pattern(value = "^[A-Za-z0-9-]+$", message = "服务键只能包含字母、数字与连字符")
    private String serverKey;
    /**
     * 服务名称
     */
    @NotBlank(message = "服务名称不能为空")
    @Length(max = 100, message = "服务名称不能超过100个字符")
    private String name;
    /**
     * 备注说明
     */
    @Length(max = 255, message = "备注说明不能超过255个字符")
    private String remark;
    /**
     * 是否启用
     */
    @NotNull(message = "`是否启用`不能为空")
    private Boolean enable;
    /**
     * 是否对内供给平台 AI（默认否）
     */
    private Boolean aiEnabled;
    /**
     * 工具名前缀（空=不加前缀）
     */
    @Length(max = 50, message = "工具名前缀不能超过50个字符")
    @Pattern(value = "^$|^[A-Za-z0-9_-]+$", message = "工具名前缀只能包含字母、数字、下划线与连字符")
    private String toolNamePrefix;
    /**
     * 已挂载工具数（列表展示，非库字段）
     */
    @ColumnIgnore
    private Integer toolCount;
    /**
     * 已授权密钥数（列表展示，非库字段）
     */
    @ColumnIgnore
    private Integer tokenCount;
    /**
     * 创建时间
     */
    private LocalDateTime createTime;
    /**
     * 更新时间
     */
    private LocalDateTime updateTime;

    /**
     * 转为实体
     *
     * @return 服务实体
     */
    public SysMcpServerEntity toEntity() {
        return BeanUtils.copyProperties(this, SysMcpServerEntity.class);
    }
}