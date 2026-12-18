package com.openloom.core.service.impl.user;

import cn.hutool.core.util.ReUtil;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.constant.ValidMsg;
import com.openloom.common.exception.InsertException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.PasswordUtils;
import com.openloom.common.utils.RsaUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.domain.user.AdminAddDTO;
import com.openloom.core.domain.user.SysAdminDTO;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysAdminListVO;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.proxy.SysAdminEntityProxy;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.impl.perm.PermCacheSupport;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.service.user.IAdminService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.auth.ITotpService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.openloom.core.service.impl.security.RateLimitService;

@Component
@Valid
@XSlf4j
public class AdminService extends BaseService<SysAdminEntity, SysAdminEntityProxy> implements IAdminService, TableSyncProvider, ISeedImportService {
    @Inject
    protected IConfigService configService;
    @Inject
    protected RateLimitService rateLimitService;
    @Inject
    protected ITotpService totpService;
    @Inject
    protected ICacheService cacheService;
    protected final String businessName = "超级管理员";

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysAdminEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) insertSeed(rows);
        afterTranCommit(() -> {
            OpenloomCacheExecutor.remove(cacheService, null, CacheKey.SYSADMIN_TAG);
            PermCacheSupport.bumpPermVersion(cacheService);
        });
        return inserted;
    }
    @Override
    @Cache(key = CacheKey.SYSADMIN_LIST, seconds = 3600, tags = CacheKey.SYSADMIN_TAG)
    public List<SysAdminDTO> getList() {
        return queryList(SysAdminDTO.class);
    }

    @Override
    @Cache(key = CacheKey.SYSADMIN + ":id:${id}", seconds = 3600, tags = CacheKey.SYSADMIN_TAG)
    public SysAdminEntity getById(Long id) {
        if (id == null) {
            return null;
        }
        return queryById(id);
    }

    @Override
    @Cache(key = CacheKey.SYSADMIN + ":account:${account}", seconds = 3600, tags = CacheKey.SYSADMIN_TAG)
    public SysAdminEntity getByAccount(String account) {
        if (StringUtils.isEmpty(account)) {
            return null;
        }
        return query(admin -> admin.account().eq(account)).firstOrNull();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SysAdminEntity getByAccountCrossTenant(String account) {
        if (StringUtils.isEmpty(account)) {
            return null;
        }
        return db.queryable(SysAdminEntity.class)
                .configure(c -> c.setConfigureArgument(
                        Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysAdminEntity.class))))
                .where(admin -> admin.account().eq(account))
                .firstOrNull();
    }

    @Override
    public List<SysAdminEntity> getByAccounts(List<String> accounts) {
        if (accounts == null || accounts.isEmpty()) {
            return new ArrayList<>();
        }
        return query(admin -> admin.account().in(accounts)).toList();
    }

    /**
     * 将历史sha256格式的密码哈希静默升级为bcrypt（登录校验通过后调用）
     * 单条UPDATE自动提交后由@CacheRemove删除超管相关缓存；
     * 以旧哈希为乐观更新条件：并发登录下只有一次真正改写，缓存陈旧场景亦可幂等自愈
     *
     * @param id      超管ID
     * @param rawPwd  密码明文（本次登录校验通过的密码）
     * @param oldHash 数据库中本次校验通过的历史哈希
     * @return 是否实际发生升级
     */
    @Override
    @CacheRemove(tags = CacheKey.SYSADMIN_TAG)
    public boolean upgradePwdToBcrypt(Long id, String rawPwd, String oldHash) {
        if (id == null || StringUtils.isEmpty(rawPwd) || StringUtils.isEmpty(oldHash)) {
            return false;
        }
        return db.updatable(SysAdminEntity.class)
                .setColumns(admin -> {
                    admin.password().set(PasswordUtils.encode(rawPwd));
                    admin.salt().set(PasswordUtils.BCRYPT_SALT);
                })
                .where(admin -> admin.id().eq(id))
                .where(admin -> admin.password().eq(oldHash))
                .executeRows() > 0;
    }

    /**
     * 获取超管账号列表（不含密码/盐/令牌密钥；totpBound按密钥非空派生）
     *
     * @return 超管账号列表
     */
    @Override
    public List<SysAdminListVO> getAdminList() {
        var result = queryList(SysAdminListVO.class);
        if (result.isEmpty()) {
            return result;
        }
        // 查询已绑定登录令牌（TOTP）的超管ID集合（仅取ID列，密钥列仅作非空判定不下发）
        var totpBoundIds = query(admin -> admin.totpSecret().isNotNull()).select(admin -> admin.id()).toList();
        // 设置各超管的登录令牌绑定状态
        result.forEach(o -> o.setTotpBound(totpBoundIds.contains(o.getId())));
        return result;
    }

    /**
     * 新增超管账号：校验操作者本人动态码通过后，生成随机初始密码并以bcrypt落库
     *
     * @param dto 新增参数（账号/姓名/操作者动态码）
     * @return RSA加密后的初始密码（前端解密后仅展示一次）
     */
    @Override
    @SuppressWarnings("deprecation")
    @Transaction
    @Lock(value = LockKey.SYSADMIN_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.SYSADMIN_TAG + "," + CacheKey.USER_TAG)
    public String addAdmin(@Validated @NotNull AdminAddDTO dto) {
        // 模拟登录等只读会话禁止写操作
        AuthSupport.checkReadOnlyLoginType();
        // 账号格式与重名校验（超管表内 + 普通用户全租户：登录时同租户用户账号优先，重名将致新超管无法登录）
        checkAdminAccount(dto.getAccount());
        // 定位操作者（当前登录超管）
        var operator = getById(AuthSupport.getLoginIdNotNull());
        AssertUtils.notNull(operator, ValidMsg.USER_NOT_EXIST);
        // 账号维度限流（拦截器层无法解析账号，故在服务内补查），防动态码暴力尝试
        rateLimitService.checkAccount(RateLimitScene.TOTP_ADMIN_ADD, operator.getAccount());
        // 校验操作者本人的动态码（未绑定令牌或动态码错误均抛604）
        totpService.verifyCurrent(dto.getTotpCode());
        var newPwd = StringUtils.randomPwd(8);
        var entity = new SysAdminEntity();
        // 该表未纳入审计/主键拦截器托管，ID需手动生成
        entity.setId(IdUtils.getId());
        entity.setAccount(dto.getAccount());
        entity.setName(dto.getName());
        entity.setPassword(PasswordUtils.encode(newPwd));
        // bcrypt自带随机盐，盐列写固定标记（盐列NOT NULL，且Oracle中空串等价NULL）
        entity.setSalt(PasswordUtils.BCRYPT_SALT);
        entity.setTotpLoginEnabled(false);
        // 初始密码为系统生成，标记首次登录强制修改
        entity.setMustChangePwd(true);
        if (insert(entity) == 0) {
            throw new InsertException();
        }
        return RsaUtils.isOaepMode() ? RsaUtils.encryptByPublicKeyOaep(newPwd) : RsaUtils.encryptByPublicKey(newPwd);
    }

    /**
     * 检查超管账号（格式与重名；超管表内及全平台普通用户均不可重名）
     *
     * @param account 账号
     */
    protected void checkAdminAccount(String account) {
        var errMsg = configService.getString(ConfigKey.ACCOUNT_FORMAT_PROMPT);
        if (StringUtils.isEmpty(errMsg)) {
            errMsg = ValidMsg.ACCOUNT_FORMAT_ERR;
        }
        AssertUtils.isFalse(!ReUtil.isMatch(configService.getString(ConfigKey.ACCOUNT_FORMAT), account), errMsg);
        // 超管表内重名（大小写不敏感）
        AssertUtils.isFalse(query(admin -> admin.account().toUpper().eq(account.toUpperCase())).any(),
                StringUtils.format(ValidMsg.ACCOUNT_EXIST, account));
        // 普通用户跨租户重名（登录时同租户用户账号优先，重名将致新超管无法登录）
        AssertUtils.isFalse(db.queryable(SysUserEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysUserEntity.class))))
                        .where(user -> user.account().toUpper().eq(account.toUpperCase())).any(),
                StringUtils.format(ValidMsg.ACCOUNT_EXIST, account));
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysAdminEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
