package com.openloom.core.domain.mcp;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Size;

import java.time.LocalDateTime;
import java.util.List;

/**
 * MCP 密钥保存入参：新建与编辑共用，授权工具清单全量重写
 */
@Data
public class McpKeySaveDTO {
    /**
     * 主键ID（空=新建）
     */
    private Long id;
    /**
     * 密钥名称
     */
    @NotBlank(message = "密钥名称不能为空")
    @Length(max = 100, message = "密钥名称不能超过100个字符")
    private String name;
    /**
     * 归属账号ID
     */
    @NotNull(message = "归属账号不能为空")
    private Long userId;
    /**
     * 允许访问的IP列表（空=不限）
     */
    @Size(max = 10, message = "允许的IP列表不能超过10个")
    private List<String> allowedIpList;
    /**
     * 过期时间（空=长期有效）
     */
    private LocalDateTime overdueTime;
    /**
     * 是否启用
     */
    @NotNull(message = "`是否启用`不能为空")
    private Boolean enable;
    /**
     * 备注
     */
    @Length(max = 255, message = "备注不能超过255个字符")
    private String remark;
    /**
     * 授权工具ID清单（至少1个，服务归属以库中数据为准）
     */
    @NotEmpty(message = "请至少授权一个工具")
    private List<Long> toolIds;
}