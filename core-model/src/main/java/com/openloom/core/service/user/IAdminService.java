package com.openloom.core.service.user;

import com.openloom.core.domain.user.AdminAddDTO;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysAdminDTO;
import com.openloom.core.domain.user.SysAdminListVO;

import java.util.List;

public interface IAdminService {
    List<SysAdminDTO> getList();
    SysAdminEntity getById(Long id);
    SysAdminEntity getByAccount(String account);

    /**
     * 按账号跨租户查询超管：配置同步接收端是免登录的外部请求，没有租户上下文，
     * 而超管账号在一个部署内唯一，故不做租户过滤直接按账号查
     *
     * @param account 超管账号
     * @return 超管实体，不存在返回 null
     */
    SysAdminEntity getByAccountCrossTenant(String account);

    List<SysAdminEntity> getByAccounts(List<String> accounts);

    /**
     * 超管账号列表（不含密码/盐/令牌密钥；totpBound按密钥非空派生）
     *
     * @return 超管账号列表
     */
    List<SysAdminListVO> getAdminList();

    /**
     * 新增超管账号：校验操作者本人动态码通过后，生成随机初始密码并以bcrypt落库
     *
     * @param dto 新增参数（账号/姓名/操作者动态码）
     * @return RSA加密后的初始密码（前端解密后仅展示一次）
     */
    String addAdmin(AdminAddDTO dto);

    /**
     * 将历史sha256格式的密码哈希静默升级为bcrypt（登录校验通过后调用）
     *
     * @param id      超管ID
     * @param rawPwd  密码明文（本次登录校验通过的密码）
     * @param oldHash 数据库中本次校验通过的历史哈希（作为乐观更新条件，防止并发重复改写）
     * @return 是否实际发生升级（false=已被并发升级或哈希已不是该值）
     */
    boolean upgradePwdToBcrypt(Long id, String rawPwd, String oldHash);
}
