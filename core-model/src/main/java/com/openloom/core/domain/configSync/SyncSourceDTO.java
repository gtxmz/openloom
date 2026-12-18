package com.openloom.core.domain.configSync;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 配置同步目标环境（测试区维护）。
 */
@Data
public class SyncSourceDTO {
    /**
     * 主键 ID（新增时为空）
     */
    private Long id;
    /**
     * 环境名称
     */
    @NotBlank(message = "环境名称不能为空")
    private String name;
    /**
     * 环境访问地址（如 https://prod.example.com，末尾不含斜杠）
     */
    @NotBlank(message = "环境地址不能为空")
    private String url;
    /**
     * 是否内网直连（允许非 HTTPS 地址）
     */
    private Boolean innerNet;
    /**
     * 是否启用
     */
    private Boolean enable;
    /**
     * 备注
     */
    private String remark;
}
