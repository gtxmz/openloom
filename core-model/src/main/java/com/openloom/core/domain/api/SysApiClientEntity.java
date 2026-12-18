package com.openloom.core.domain.api;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.api.proxy.SysApiClientEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;
import java.util.Map;

@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_api_client", comment = "请求外部接口时需要用到的okhttpClient，包含网络代理超时等配置")
@TableIndex(name = "idx_api_client_name", fields = {"name"}, comment = "按名称检索客户端配置")
@EasyAlias("apiClient")
@EntityFileProxy
public class SysApiClientEntity extends CompEntity implements ProxyEntityAvailable<SysApiClientEntity, SysApiClientEntityProxy> {
    /**
     * client的名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "client的名称")
    private String name;
    /**
     * 要额外添加的请求头
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000, comment = "要额外添加的请求头")
    private Map<String, List<String>> headerMap;
    /**
     * 代理服务器地址
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "代理服务器地址")
    private String proxyServer;
    /**
     * 代理服务器端口
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "代理服务器端口")
    private Integer proxyPort;
    /**
     * 代理服务器用户名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "代理服务器用户名")
    private String proxyUsername;
    /**
     * 代理服务器密码
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "代理服务器密码")
    private String proxyPassword;
    /**
     * 是否忽略ssl证书的错误
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否忽略ssl证书的错误")
    private Boolean ignoreSsl;
    /**
     * 连接超时时间（秒），默认10秒
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "连接超时时间（秒），默认10秒")
    private Integer connectTimeout;
    /**
     * 写超时时间（秒），默认10秒
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "写超时时间（秒），默认10秒")
    private Integer writeTimeout;
    /**
     * 读超时时间（秒），默认10秒
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "读超时时间（秒），默认10秒")
    private Integer readTimeout;
    /**
     * 整个调用的超时时间（秒），默认120秒
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "整个调用的超时时间（秒），默认120秒")
    private Integer callTimeout;

    public SysApiClientDTO toVo() {
        return BeanUtils.copyProperties(this, SysApiClientDTO.class);
    }
}
