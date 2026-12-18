package com.openloom.core.domain.company;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.Encryption;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.company.proxy.SysCompEntityProxy;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_comp", comment = "公司/租户表")
@TableIndex(name = "idx_comp_code", fields = {"code"}, comment = "按编码定位公司/租户")
@TableIndex(name = "idx_comp_name", fields = {"name"}, comment = "按名称检索公司/租户")
@TableIndex(name = "idx_comp_domain", fields = {"domainServer"}, comment = "按域控根域名定位公司/租户（免密登录入口）")
@EasyAlias("comp")
@EntityFileProxy
public class SysCompEntity extends Entity implements ProxyEntityAvailable<SysCompEntity, SysCompEntityProxy> {
    /**
     * 公司/租户编码
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "公司/租户编码", notNull = BoolDefault.TRUE)
    private String code;
    /**
     * 公司/租户名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "公司/租户名称", notNull = BoolDefault.TRUE)
    private String name;

    /**
     * 公司/租户排序
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "公司/租户排序", notNull = BoolDefault.TRUE)
    private Integer sort;

    /**
     * 公司/租户对应的域控地址（IP或能解析成IP的域名）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "公司/租户对应的域控地址（IP或能解析成IP的域名）")
    private String domainServer;
    /**
     * 域服务器端口
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "域服务器端口")
    private Integer domainServerPort;
    /**
     * 公司/租户的域控的DN
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "公司/租户的域控的DN")
    private String domainName;
    /**
     * 用户实现域环境免密登录功能的域账户（普通权限即可）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，不支持Like查询
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "用户实现域环境免密登录功能的域账户（普通权限即可）")
    private String domainUserName;
    /**
     * 上述域账户对应的密码
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，不支持Like查询
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "上述域账户对应的密码")
    private String domainUserPwd;
    /**
     * adsso中查询用户信息的接口地址的code（用于域环境免密登录）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "adsso中查询用户信息的接口地址的code（用于域环境免密登录）")
    private String adssoUserInfoCode;
    /**
     * adsso免密登录地址
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "adsso免密登录地址")
    private String adssoUrl;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用", notNull = BoolDefault.TRUE)
    private Boolean enable;

    public SysCompDTO toDTO() {
        return BeanUtils.copyProperties(this, SysCompDTO.class);
    }
}
