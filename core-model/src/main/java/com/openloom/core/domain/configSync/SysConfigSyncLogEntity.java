package com.openloom.core.domain.configSync;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.configSync.proxy.SysConfigSyncLogEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 配置同步记录：谁在什么时候、把什么配置从哪里同步到了哪里、结果如何。
 * <p>
 * 测试区与正式区各自记录、各自查询，互不依赖：测试区记「导出同步包」「在线同步」（发起视角），
 * 正式区记「接收同步」「离线包应用」「初始化清零」（执行视角）。
 * <p>
 * 该表不参与配置同步，也不在正式区冻结清单内（自身是同步的留痕，不是被同步的业务配置）；
 * 继承 {@link Entity} 而不带租户：记录是跨租户的全局运维数据，且接收端没有租户上下文。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_config_sync_log", comment = "配置同步记录表")
@TableIndex(name = "idx_config_sync_log_time", fields = {"createTime"}, comment = "列表按记录时间倒序")
@EasyAlias("configSyncLog")
@EntityFileProxy
@FieldNameConstants
public class SysConfigSyncLogEntity extends Entity implements ProxyEntityAvailable<SysConfigSyncLogEntity, SysConfigSyncLogEntityProxy> {
    /**
     * 动作类型枚举名（见 {@link SyncLogAction}）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "动作类型")
    private String action;
    /**
     * 动作中文名（后端给文案，避免前后端枚举映射漂移）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "动作名称")
    private String actionLabel;
    /**
     * 发起人：发起端为当前登录人，接收端为同步包内记录的测试区发起人
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "发起人")
    private String operatorName;
    /**
     * 本环境执行时的认证账号（正式区视角的「谁」，接收端与离线包应用填写）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "本环境认证账号")
    private String targetAccount;
    /**
     * 来源环境名称（正式区：同步包内的来源环境）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 128, comment = "来源环境")
    private String sourceName;
    /**
     * 目标环境名称（测试区：推送目标环境的登记名）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 128, comment = "目标环境")
    private String targetName;
    /**
     * 目标环境地址（测试区，仅留痕）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 512, comment = "目标环境地址")
    private String targetUrl;
    /**
     * 同步包生成时间（同步发起时刻，来源侧时钟）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "同步包生成时间")
    private LocalDateTime syncTime;
    /**
     * 本次执行开始时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "执行开始时间")
    private LocalDateTime startTime;
    /**
     * 本次执行结束时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "执行结束时间")
    private LocalDateTime endTime;
    /**
     * 执行耗时（毫秒）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "耗时毫秒")
    private Long costMs;
    /**
     * 是否成功
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否成功")
    private Boolean success;
    /**
     * 结果摘要或失败原因（超长截断）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "结果说明")
    private String message;
    /**
     * 同步对象总行数（同步动作取包内主对象行数，其余取明细条数）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "对象行数")
    private Integer objectCount;
    /**
     * 新增行数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "新增行数")
    private Integer createdCount;
    /**
     * 更新行数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "更新行数")
    private Integer updatedCount;
    /**
     * 删除行数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "删除行数")
    private Integer deletedCount;
    /**
     * 失败（阻断）行数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "失败行数")
    private Integer failedCount;
    /**
     * 明细 JSON：同步类为逐行结论，导出为文件与对象清单，清零为逐表结果
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "明细JSON")
    private String detail;
    /**
     * 提示项 JSON（如物理表同步失败项）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "提示项JSON")
    private String warnings;
}
