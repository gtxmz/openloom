package com.openloom.core.domain.log;

import com.easy.query.core.annotation.*;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.annotation.CompId;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.log.proxy.SysLoginLogEntityProxy;
import com.openloom.core.domain.security.LoginEventType;
import com.openloom.core.domain.security.LoginMethod;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 登录日志
 */
@Data
@Table(value = "sys_login_log", comment = "登录日志")
@TableIndex(name = "idx_log_login_time", fields = {"time"}, comment = "清理任务按时间删除")
@TableIndex(name = "idx_log_login_comp_time", fields = {"compId", "time"}, comment = "租户范围列表（含按时间过滤）")
@TableIndex(name = "idx_log_login_user_time", fields = {"userId", "time"}, comment = "按用户查登录历史")
@EasyAlias("loginLog")
@EntityFileProxy
@FieldNameConstants
public class SysLoginLogEntity implements ProxyEntityAvailable<SysLoginLogEntity, SysLoginLogEntityProxy> {
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    @Column(comment = "用户ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long userId;
    @Column(comment = "登录IP", nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    private String ip;
    @Column(comment = "浏览器信息")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    private String browser;
    @Column(comment = "登录方式")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20)
    private LoginMethod loginMethod;
    @Column(comment = "登录事件", nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20)
    private LoginEventType loginEvent;
    @Column(comment = "登录时间", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    private LocalDateTime time;
    @CompId
    @Column(comment = "公司/租户ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long compId;
    @Column(comment = "登录地址")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255)
    private String addr;
    @Column(comment = "设备指纹")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    private String browserId;
}
