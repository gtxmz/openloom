package com.openloom.core.domain.configSync;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 正式区初始化清零入参：当前登录超管的动态码 + 输入型确认文案。
 * <p>
 * 清零是首次接管前的一次性动作：把正式区的业务配置恢复到「未接管」状态，
 * 之后这些配置只能由测试区同步写入。仅冻结态（正式区）可执行。
 */
@Data
public class SyncBootstrapDTO {
    /**
     * 登录令牌（TOTP）动态码：未绑定登录令牌的超管一律拒绝
     */
    @NotBlank(message = "动态码不能为空")
    private String totpCode;
    /**
     * 输入型确认文案（须与页面提示完全一致，防止误触）
     */
    @NotBlank(message = "确认文案不能为空")
    private String confirmText;
}
