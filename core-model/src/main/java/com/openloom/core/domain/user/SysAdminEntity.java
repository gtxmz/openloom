package com.openloom.core.domain.user;

import com.easy.query.core.annotation.*;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.user.proxy.SysAdminEntityProxy;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import com.openloom.common.annotation.JsonField;

/**
 * 超级管理员，公司管理员在SysUserEntity中
 */
@Data
@Table(value = "sys_admin", comment = "超级管理员列表")
@TableIndex(name = "idx_admin_account", fields = {"account"}, comment = "超管登录按账号查")
@EasyAlias("admin")
@EntityFileProxy
public class SysAdminEntity implements ProxyEntityAvailable<SysAdminEntity, SysAdminEntityProxy>, UserEntity {
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    /**
     * 账号
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "账号")
    private String account;
    /**
     * 姓名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30, comment = "姓名")
    private String name;
    /**
     * 密码（bcrypt哈希，历史数据为sha256hex摘要）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "密码（bcrypt哈希，历史数据为sha256hex摘要）")
    private String password;
    /**
     * 头像
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "头像")
    private Long avatar;
    /**
     * 密码盐（bcrypt行为固定标记bcrypt）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "密码盐（bcrypt行为固定标记bcrypt）")
    private String salt;
    /**
     * 登录令牌（TOTP）密钥（Base32编码的共享密钥，数据库中加密存储；明文固定 32 字符）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，不支持Like查询
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "登录令牌（TOTP）密钥（Base32编码，加密存储）")
    @UpdateIgnore
    private String totpSecret;
    /**
     * 登录时是否校验令牌动态码（绑定令牌后默认开启，解绑或关闭后不校验）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "登录时是否校验令牌动态码")
    @UpdateIgnore
    private Boolean totpLoginEnabled;
    /**
     * 密码是否需强制修改（管理员设密场景打标，用户改密成功后清除）
     */
    @Column("must_change_pwd")
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "密码是否需强制修改（管理员设密场景打标，用户改密成功后清除）")
    private Boolean mustChangePwd;
    @ColumnIgnore
    @JsonField(encode = false)
    private Boolean superAdmin = true;//超级管理员
    @ColumnIgnore
    @JsonField(encode = false)
    private Boolean compAdmin = true;//公司管理员
    @ColumnIgnore
    @JsonField(encode = false)
    private Long compId;
    @ColumnIgnore
    @JsonField(encode = false)
    private Boolean adUser = false;
}
