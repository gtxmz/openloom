package com.openloom.core.domain.api;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

@EqualsAndHashCode(callSuper = true)
@Data
public class SysApiClientDTO extends SimpleApiClientDTO{
    private Map<String, List<String>> headerMap;
    /**
     * 代理服务器地址
     */
    @Length(max = 100, message = "参数[代理服务器地址]长度不能大于100")
    private String proxyServer;
    /**
     * 代理服务器端口
     */
    @Max(value = 65535, message = "参数[代理服务器端口]不能大于65535")
    @Min(value = 1, message = "参数[代理服务器端口]不能小于1")
    private Integer proxyPort;
    /**
     * 代理服务器用户名
     */
    @Length(max = 50, message = "参数[代理服务器用户名]长度不能大于50")
    private String proxyUsername;
    /**
     * 代理服务器密码
     */
    @Length(max = 50, message = "参数[代理服务器密码]长度不能大于50")
    private String proxyPassword;
    /**
     * 是否忽略ssl证书的错误
     */
    @NotNull(message = "参数[是否忽略ssl证书错误]不能为null")
    private Boolean ignoreSsl;
    /**
     * 连接超时时间（秒），默认10秒
     */
    @NotNull(message = "参数[连接超时]不能为null")
    @Max(value = 2147483, message = "参数[连接超时]不能大于2147483")
    @Min(value = 0, message = "参数[连接超时]不能小于0")
    private Integer connectTimeout;
    /**
     * 写超时时间（秒），默认10秒
     */
    @NotNull(message = "参数[写超时]不能为null")
    @Max(value = 2147483, message = "参数[连接超时]不能大于2147483")
    @Min(value = 0, message = "参数[连接超时]不能小于0")
    private Integer writeTimeout;
    /**
     * 读超时时间（秒），默认10秒
     */
    @NotNull(message = "参数[读超时]不能为null")
    @Max(value = 2147483, message = "参数[连接超时]不能大于2147483")
    @Min(value = 0, message = "参数[连接超时]不能小于0")
    private Integer readTimeout;
    /**
     * 整个调用的超时时间（秒），默认120秒
     */
    @NotNull(message = "参数[总超时]不能为null")
    @Max(value = 2147483, message = "参数[连接超时]不能大于2147483")
    @Min(value = 0, message = "参数[连接超时]不能小于0")
    private Integer callTimeout;
    public SysApiClientEntity toEntity() {
        return BeanUtils.copyProperties(this, SysApiClientEntity.class);
    }
}
