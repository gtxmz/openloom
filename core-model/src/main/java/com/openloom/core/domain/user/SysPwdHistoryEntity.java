package com.openloom.core.domain.user;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.user.proxy.SysPwdHistoryEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 用户密码的历史记录表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_pwd_history", comment = "用户密码的历史记录表")
@TableIndex(name = "pwd_his_compid", fields = {"compId"}, comment = "按公司检索密码历史")
@TableIndex(name = "idx_pwd_hist_user_time", fields = {"userId", "createTime"}, comment = "用户密码历史按时间倒序")
@EasyAlias("ph")
@EntityFileProxy
@FieldNameConstants
public class SysPwdHistoryEntity extends CompEntity implements ProxyEntityAvailable<SysPwdHistoryEntity, SysPwdHistoryEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, comment = "用户表的ID")
    private Long userId;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "账号")
    private String account;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "密码（bcrypt哈希，历史数据为sha256hex摘要）")
    private String password;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "密码盐（bcrypt行为固定标记bcrypt）")
    private String salt;
}
