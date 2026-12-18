package com.openloom.core.domain.user;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.excel.annotation.ExcelNotation;
import com.openloom.core.annotation.valid.IdCard;
import com.openloom.core.annotation.valid.PhoneNumber;
import com.openloom.core.excel.annotation.ExcelColumn;
import com.openloom.core.excel.annotation.ExcelIgnore;
import com.openloom.core.excel.converter.ExcelListConverter;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.role.SysRoleDTO;
import com.openloom.common.utils.IdUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;
import com.openloom.common.annotation.JsonField;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import com.openloom.core.kernel.base.Entity;

@Data
@EqualsAndHashCode(callSuper = false)
public class SysUserDTO extends SimpleSysUserDTO {
    /**
     * 人员类型（字典 user_person_type：内部员工/外部用户/接口账号/其他，默认内部员工）
     */
    @ExcelColumn(value = "人员类型", index = 4, converter = com.openloom.core.domain.user.converter.UserPersonTypeExcelConverter.class)
    @ExcelNotation(value = "必填项：内部员工/外部用户/接口账号/其他")
    private String personType;
    /**
     * 邮箱
     */
    @ExcelColumn(value = "邮箱", index = 5)
    private String email = "";
    /**
     * 手机号
     */
    @ExcelColumn(value = "手机号", index = 6)
    @ExcelNotation(value = "必填项，用于密码找回")
    @NotBlank(message = "手机号不能为空")
    @PhoneNumber
    private String phone = "";
    /**
     * 头像（关联文件表）
     */
    @ExcelIgnore
    private Long avatar;
    /**
     * 是否当前公司的管理员
     */
    @ExcelColumn(value = "是否管理员", index = 7)
    @ExcelNotation(value = "必填项，TRUE表示是，FALSE表示否")
    @NotNull(message = "是否管理员不能为空")
    private Boolean compAdmin;
    /**
     * 上级用户ID（可空，空表示已到顶）
     */
    @ExcelIgnore
    private Long parentUserId;
    /**
     * 审批等级（数值越大级别越高，0~999）
     */
    @ExcelIgnore
    private Integer approvalLevel;
    /**
     * 是否域用户
     */
    @ExcelColumn(value = "是否域用户", index = 8)
    @ExcelNotation(value = "必填项，TRUE表示是，FALSE表示否")
    @NotNull(message = "是否域用户不能为空")
    private Boolean aduser;
    /**
     * 用户描述
     */
    @ExcelColumn(value = "用户描述", index = 9)
    private String describe;
    /**
     * 身份证号
     */
    @ExcelColumn(value = "身份证号", index = 10)
    @IdCard
    private String idCard;
    /**
     * 密码（bcrypt哈希，历史数据为sha256hex摘要）
     */
    @ExcelColumn(value = "密码", index = 11)
    @ExcelNotation(value = "创建用户时密码不能为空，更新用户时若为空则不更改密码，如果该用户为域用户，则在此设定密码无效")
    @JsonField(encode = false)//不返回给前端
    @ColumnIgnore
    private String password;
    /**
     * 过期时间
     */
    @ExcelColumn(value = "过期时间", index = 12)
    private LocalDateTime overdueTime;
    /**
     * 创建时间
     */
    @ExcelIgnore
    private LocalDateTime createTime;
    /**
     * 状态（0正常1停用）
     */
    @ExcelColumn(value = "用户状态", index = 13)
    @ExcelNotation(value = "true表示启用，false表示停用")
    private Boolean enable;
    /**
     * 是否已绑定登录令牌（TOTP）（手工填充不参与SQL投影，不携带密钥）
     */
    @ExcelIgnore
    @ColumnIgnore
    private Boolean totpBound;
    @ExcelIgnore
    @ColumnIgnore
    private List<Long> roles;
    @ExcelIgnore
    @ColumnIgnore
    private List<Long> posts;
    @ExcelIgnore
    @ColumnIgnore
    private Long mainPost;
    @ExcelIgnore
    @ColumnIgnore
    private List<Long> menus;
    @ExcelIgnore
    @ColumnIgnore
    private List<Long> depts;
    @ExcelIgnore
    @ColumnIgnore
    private List<Long> res;
    @ExcelColumn(value = "岗位", index = 14, converter = ExcelListConverter.class)
    @ExcelNotation(value = "输入岗位编码，以英文分号分隔，若有多个岗位则第一个为主岗位")
    @ColumnIgnore
    private List<String> excelPosts;
    @ExcelColumn(value = "角色", index = 15, converter = ExcelListConverter.class)
    @ExcelNotation(value = "输入角色编码，以英文分号分隔")
    @ColumnIgnore
    private List<String> excelRoles;

    /**
     * VO转Entity
     *
     * @return Entity
     */
    public SysUserEntity toEntity() {
        SysUserEntity entity = new SysUserEntity();
        if (id == null) {
            //如果id为null时不指定一个值，在insert进数据库的时候框架会自动指定，但是就没法知道指定的值是什么了
            //所以要在这指定一个，然后用户岗位关联时才知道要新增的用户的ID是什么
            id = IdUtils.getId();
        }
        BeanUtils.copyProperties(this, entity, true);
        entity.setPassword(null);
        return entity;
    }

    /**
     * 根据岗位列表及excelPosts计算出用户与岗位关联列表（用于excel导入的用户批量新增或更新）
     *
     * @param postList 岗位列表
     * @return 用户与岗位关联列表
     */
    public List<SysUserPostEntity> toUserPostEntityByExcel(List<SysPostEntity> postList) {
        var entityList = new ArrayList<SysUserPostEntity>();
        if (excelPosts != null) {
            for (int i = 0; i < excelPosts.size(); i++) {
                var postCode = excelPosts.get(i);
                var userPostEntity = new SysUserPostEntity();
                if (id == null) {
                    id = IdUtils.getId();
                }
                Long postId = postList.stream().filter(p -> p.getCode().equals(postCode)).map(post -> post.getId()).findFirst().orElse(null);
                if (postId == null) {
                    throw new ArgumentException("岗位编码：" + postCode + "不存在");
                }
                //第一个岗位默认为主岗位
                userPostEntity.setMainPost(i == 0);
                userPostEntity.setUserId(id);
                userPostEntity.setPostId(postId);
                entityList.add(userPostEntity);
            }
        }
        return entityList;
    }

    /**
     * 根据岗位列表及指定的用户的岗位ID列表计算出用户与岗位关联列表（用于单个用户的信息更新）
     *
     * @param postList 岗位列表
     * @return 用户与岗位关联列表
     */
    public List<SysUserPostEntity> toUserPostEntity(List<SysPostEntity> postList, Long mainPost) {
        var entityList = new ArrayList<SysUserPostEntity>();
        if (posts != null) {
            for (int i = 0; i < posts.size(); i++) {
                var userPostEntity = new SysUserPostEntity();
                var postId = posts.get(i);
                if (id == null) {
                    id = IdUtils.getId();
                }
                Long dbPostId = postList.stream().map(post -> post.getId()).filter(pId -> pId.equals(postId)).findFirst().orElse(null);
                if (dbPostId == null) {
                    throw new ArgumentException("岗位id：" + i + "不存在");
                }
                if (mainPost == null) {
                    userPostEntity.setMainPost(i == 0);
                } else {
                    userPostEntity.setMainPost(mainPost.equals(postId));
                }
                userPostEntity.setUserId(id);
                userPostEntity.setPostId(dbPostId);
                entityList.add(userPostEntity);
            }
        }
        return entityList;
    }

    /**
     * 根据角色列表及excelRoles计算出用户与角色关联列表（用于excel导入的用户批量新增或更新）
     *
     * @param roleList 角色列表
     * @return 用户与角色关联列表
     */
    public List<SysUserRoleEntity> toUserRoleEntityByExcel(List<SysRoleDTO> roleList) {
        var entityList = new ArrayList<SysUserRoleEntity>();
        if (excelRoles != null) {
            excelRoles.forEach(i -> {
                var roleEntity = new SysUserRoleEntity();
                if (id == null) {
                    id = IdUtils.getId();
                }
                Long roleId = roleList.stream().filter(p -> p.getCode().equals(i)).map(role -> role.getId()).findFirst().orElse(null);
                if (roleId == null) {
                    throw new ArgumentException("角色编码：" + i + "不存在");
                }
                roleEntity.setUserId(id);
                roleEntity.setRoleId(roleId);
                entityList.add(roleEntity);
            });
        }
        return entityList;
    }

    /**
     * 根据角色列表及指定的用户的角色ID列表计算出用户与角色关联列表（用于单个用户的信息更新）
     *
     * @param roleList 角色列表
     * @return 用户与角色关联列表
     */
    public List<SysUserRoleEntity> toUserRoleEntity(List<SysRoleDTO> roleList) {
        var entityList = new ArrayList<SysUserRoleEntity>();
        if (roles != null) {
            roles.forEach(i -> {
                var roleEntity = new SysUserRoleEntity();
                if (id == null) {
                    id = IdUtils.getId();
                }
                var role = roleList.stream().filter(r -> r.getId().equals(i)).findFirst().orElse(null);
                if (role == null) {
                    throw new ArgumentException("角色id：" + i + "不存在");
                }
                if (!role.getGlobal()) {
                    roleEntity.setUserId(id);
                    roleEntity.setRoleId(role.getId());
                    entityList.add(roleEntity);
                }
            });
        }
        return entityList;
    }
}
