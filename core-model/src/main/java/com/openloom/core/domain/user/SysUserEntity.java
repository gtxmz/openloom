package com.openloom.core.domain.user;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.excel.annotation.ExcelColumn;
import com.openloom.core.excel.converter.ExcelEnumConverter;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.res.SysResEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.user.proxy.SysUserEntityProxy;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;
import com.openloom.common.annotation.JsonField;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_user", comment = "用户表")
@TableIndex(name = "user_compid_deleted", fields = {"compId", "deleted"}, comment = "按公司+删除标记扫描用户列表")
@TableIndex(name = "idx_user_comp_account", fields = {"compId", "account"}, comment = "租户内按账号定位用户")
@EasyAlias("user")
@EntityFileProxy
@FieldNameConstants
public class SysUserEntity extends CompEntity implements ProxyEntityAvailable<SysUserEntity, SysUserEntityProxy>, UserEntity {
    /**
     * 人员类型：内部员工（字典 user_person_type 的内置值）
     */
    public static final String PERSON_TYPE_INTERNAL = "INTERNAL";
    /**
     * 账号
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "账号", notNull = BoolDefault.TRUE)
    private String account;
    /**
     * 姓名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30, comment = "姓名", notNull = BoolDefault.TRUE)
    private String name;
    /**
     * 性别（0男 1女 2未知）
     */
    @ExcelColumn(value = "性别", converter = ExcelEnumConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "性别（0男 1女 2未知）", notNull = BoolDefault.TRUE)
    private Gender gender;
    /**
     * 邮箱
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "邮箱")
    private String email;
    /**
     * 手机号
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 11, comment = "手机号", notNull = BoolDefault.FALSE)
    private String phone;
    /**
     * 头像（关联文件表）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "头像（关联文件表）")
    private Long avatar;
    /**
     * 是否域用户
     */
    @Column("aduser")
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否域用户", notNull = BoolDefault.TRUE)
    private Boolean adUser;
    /**
     * 用户描述
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "用户描述")
    private String describe;
    /**
     * 身份证号
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "身份证号")
    private String idCard;
    /**
     * 密码（bcrypt哈希，历史数据为sha256hex摘要）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "密码（bcrypt哈希，历史数据为sha256hex摘要）")
    private String password;
    /**
     * 密码盐（bcrypt行为固定标记bcrypt）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "密码盐（bcrypt行为固定标记bcrypt）")
    private String salt;
    /**
     * 过期时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "过期时间")
    private LocalDateTime overdueTime;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用", notNull = BoolDefault.TRUE)
    private Boolean enable;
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
    /**
     * 实现UserEntity必须要有这个字段，实际在当前类下用不上，SysUserEntity肯定不是superAdmin
     */
    @ColumnIgnore
    @JsonField(encode = false)
    private Boolean superAdmin = false;
    /**
     * 是否公司管理员
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否公司管理员", notNull = BoolDefault.TRUE)
    private Boolean compAdmin;
    /**
     * 上级用户ID（可空，无上级表示已到顶，如董事长）
     */
    @UpdateIgnore
    @TableColumn(kind = DynamicColumnKind.ID, comment = "上级用户ID（可空，空表示已到顶）")
    private Long parentUserId;
    /**
     * 审批等级（数值越大级别越高，存量默认 0）
     */
    @UpdateIgnore
    @TableColumn(kind = DynamicColumnKind.INT, notNull = BoolDefault.TRUE, defaultValue = "0",
            comment = "审批等级（数值越大级别越高，0~999）")
    private Integer approvalLevel = 0;
    /**
     * 人员类型（字典 user_person_type：内部员工/外部用户/接口账号/其他，默认内部员工）
     */
    @Column("person_type")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, defaultValue = "'INTERNAL'",
            comment = "人员类型（字典 user_person_type，默认内部员工）")
    private String personType;
    /**
     * 角色
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysUserRoleEntity.class,
            selfMappingProperty = SysUserRoleEntity.Fields.userId,
            targetMappingProperty = SysUserRoleEntity.Fields.roleId)
    private List<SysRoleEntity> roles;
    /**
     * 岗位
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysUserPostEntity.class,
            selfMappingProperty = SysUserPostEntity.Fields.userId,
            targetMappingProperty = SysUserPostEntity.Fields.postId)
    private List<SysPostEntity> posts;
    /**
     * 菜单
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysUserMenuEntity.class,
            selfMappingProperty = SysUserMenuEntity.Fields.userId,
            targetMappingProperty = SysUserMenuEntity.Fields.menuId)
    private List<SysMenuEntity> menus;
    /**
     * 资源
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysUserResEntity.class,
            selfMappingProperty = SysUserResEntity.Fields.userId,
            targetMappingProperty = SysUserResEntity.Fields.resId)
    private List<SysResEntity> res;

    public SysUserDTO toDTO() {
        SysUserDTO dto = new SysUserDTO();
        BeanUtils.copyProperties(this, dto, true);
        dto.setPassword(null);
        return dto;
    }
}
