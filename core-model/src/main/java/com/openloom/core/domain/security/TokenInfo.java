package com.openloom.core.domain.security;

import com.openloom.core.kernel.security.LoginType;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class TokenInfo {
    //token的值
    private String tokenValue;
    //用户ID
    private Long userId;
    //登录类型
    private LoginType loginType;
    //登录时的ip
    private String ip;
    //登录时间
    private LocalDateTime loginTime;
    //最后操作时间
    private LocalDateTime lastOpTime;
    //最后续期时间（上次延长缓存有效期的时刻，用于普通会话按比例滑动续期判定）
    private LocalDateTime lastRenewTime;
    //最后心跳时间
    private LocalDateTime lastHeartbeatTime;
    //公司/租户ID
    private Long compId;
    //浏览器标识
    private String browser;
    //允许的ip
    private List<String> ipAllowedList;
    //受限待办绑定的任务ID（仅LoginType.RESTRICTED时有值，越界访问其他任务直接拒绝）
    private Long boundTaskId;
    //是否需强制修改密码（仅账号密码登录时判定写入；移动端与免密登录不设置）
    private Boolean mustChangePwd;
    //缓存绝对过期时刻（毫秒时间戳，null表示永久有效；仅用于在线列表展示剩余有效期，不参与鉴权）
    private Long expireTime;
}
