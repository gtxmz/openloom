package com.openloom.core.strategy;

import com.openloom.common.utils.AesUtils;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.StringUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.vault.VaultCoder;
import oshi.ffm.SystemInfo;

/**
 * 配置文件中的数据（如数据库账号密码等配置信息）自动加解密<br/>
 * 例如数据库密码在配置文件中用ENC(xxxx)包裹密文，则会自动解密<br/>
 * 密文请使用<a href="https://git.sp.com/Spchemicals-Information-Department/EncryptString">EncryptString</a>工具在目标平台上运行得到
 */
@Component
public class VaultCoderImpl implements VaultCoder {
    private final String password;

    public VaultCoderImpl() {
        var si = new SystemInfo();
        this.password = HashUtils.md5(si.getHardware().getComputerSystem().getHardwareUUID());
    }

    @Override
    public String encrypt(String str) throws Exception {
        return StringUtils.isEmpty(password) ? str : AesUtils.encryptToHexGcm(str, password);
    }

    @Override
    public String decrypt(String str) throws Exception {
        return StringUtils.isEmpty(password) ? str : AesUtils.decryptFormHexGcm(str, password);
    }
}