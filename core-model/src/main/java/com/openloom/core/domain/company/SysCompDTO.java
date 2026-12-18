package com.openloom.core.domain.company;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.easy.query.core.annotation.Encryption;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import static com.easy.query.core.annotation.EasyWhereCondition.Condition.*;

@Data
public class SysCompDTO {
    private Long id;
    @NotBlank(message = "公司编码不能为空")
    @Length(max = 20, message = "公司编码长度不能超过20")
    @EasyWhereCondition(type = LIKE)
    private String code;
    @NotBlank(message = "公司名称不能为空")
    @Length(max = 50, message = "公司名称长度不能超过50")
    @EasyWhereCondition(type = LIKE)
    private String name;
    @NotNull(message = "排序不能为空")
    private Integer sort;
    /**
     * 公司/租户对应的域控根域名
     */
    @Length(max = 50, message = "公司对应的域控根域名长度不能超过50")
    @EasyWhereCondition(type = LIKE)
    private String domainServer;
    /**
     * 域服务器端口
     */
    private Integer domainServerPort;
    /**
     * 公司/租户的域控的DN
     */
    @Length(max = 50, message = "公司对应的域控的DN长度不能超过50")
    private String domainName;
    /**
     * 用于实现域环境免密登录功能的域账户（普通权限即可）
     */
    @Length(max = 50, message = "公司对应的域账户长度不能超过50")
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，不支持Like查询
    private String domainUserName;
    /**
     * 上述域账户对应的密码
     */
    @Length(max = 50, message = "公司对应的域账户密码长度不能超过50")
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，不支持Like查询
    private String domainUserPwd;
    /**
     * adsso中查询用户信息的接口地址的code（用于域环境免密登录）
     */
    @Length(max = 50, message = "公司对应的adsso中查询用户信息的接口地址的code长度不能超过50")
    private String adssoUserInfoCode;
    /**
     * adsso免密登录地址
     */
    @Length(max = 255, message = "公司对应的adsso免密登录地址长度不能超过255")
    private String adssoUrl;
    /**
     * 是否启用
     */
    private Boolean enable;
    public SysCompEntity toEntity(){
        var entity = new SysCompEntity();
        BeanUtils.copyProperties(this,entity);
        return entity;
    }
}
