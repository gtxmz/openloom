package com.openloom.core.domain.log;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.log.proxy.SysErrorLogEntityProxy;
import com.openloom.core.domain.user.SysUserEntity;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

@Data
@Table(value = "sys_error_log", comment = "错误日志")
@TableIndex(name = "idx_log_error_time", fields = {"createTime"}, comment = "清理任务按时间删除")
@TableIndex(name = "idx_log_error_comp_time", fields = {"compId", "createTime"}, comment = "租户范围列表（含按时间过滤）")
@TableIndex(name = "idx_log_error_trace", fields = {"traceId"}, comment = "按链路追踪ID聚合同请求错误")
@EasyAlias("errLog")
@EntityFileProxy
@FieldNameConstants
public class SysErrorLogEntity implements ProxyEntityAvailable<SysErrorLogEntity, SysErrorLogEntityProxy> {
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    @Column(comment = "错误信息")
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT)
    private String stackTrace;
    @Column(comment = "创建时间", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    private LocalDateTime createTime;
    @Column(comment = "跟踪ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long traceId;
    @Column(comment = "用户ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long userId;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
    @Column(comment = "公司ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long compId;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.compId)
    private SysCompEntity company;
}
