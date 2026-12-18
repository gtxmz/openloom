package com.openloom.core.domain.configSync;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 离线包导入入参：上传后由文件服务托管的包文件 ID（执行时另需动态码二次确认）。
 */
@Data
public class SyncImportDTO {
    /**
     * 上传文件 ID（同步包文件）
     */
    @NotNull(message = "请先上传同步包文件")
    private Long fileId;
    /**
     * 登录令牌（TOTP）动态码（仅执行时需要；预检不落库，可不传）
     */
    private String totpCode;
}
