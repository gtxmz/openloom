package com.openloom.core.startup;

import com.openloom.common.constant.ConfigKey;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.utils.IpUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

/**
 * 向 {@link IpUtils} 注入「追加内网网段」读取能力：
 * 内置保留段之外的部署自有网段（如 100.64/10 之外的私有互联段）由配置 {@link ConfigKey#SECURITY_INTERNAL_CIDRS}
 * 按 CIDR 追加。
 * <p>与可信代理列表同模式：工具类只保留纯计算，配置来源留在服务层。</p>
 */
@Component
public class InternalIpInitializer {

    @Inject
    private IConfigService configService;

    /**
     * 注册网段供应器：每次判定按配置读取（IpUtils 内部另有30秒快照，避免逐请求解析）
     */
    @Init
    public void init() {
        IpUtils.setInternalCidrSupplier(() -> configService.getStringList(ConfigKey.SECURITY_INTERNAL_CIDRS));
    }
}
