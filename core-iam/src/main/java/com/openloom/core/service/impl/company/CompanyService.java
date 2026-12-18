package com.openloom.core.service.impl.company;

import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.constant.ValidMsg;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.domain.company.SysCompDTO;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.domain.company.proxy.SysCompEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.company.ICompanyService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.ValidUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.validation.annotation.NotNull;

import java.util.Collection;
import java.util.List;
import java.util.Set;

@Component
@XSlf4j
public class CompanyService extends BaseService<SysCompEntity, SysCompEntityProxy> implements ICompanyService, TableSyncProvider, ISeedImportService {
    @Inject
    protected IConfigService configService;
    @Inject
    protected ICacheService cacheService;
    protected final String businessName = "公司/租户";

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysCompEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) insertSeed(rows);
        afterTranCommit(() -> OpenloomCacheExecutor.remove(cacheService, null, CacheKey.COMPANY_TAG));
        return inserted;
    }

    @Override
    @Cache(key = CacheKey.COMPANY + ":${code}", seconds = 3600, tags = CacheKey.COMPANY_TAG)
    public SysCompEntity getByCode(String code) {
        if (StringUtils.isEmpty(code)) {
            return null;
        }
        return query(comp -> comp.code().eq(code)).firstOrNull();
    }

    @Override
    @Cache(key = CacheKey.COMPANY + ":${id}", seconds = 3600, tags = CacheKey.COMPANY_TAG)
    public SysCompEntity getById(Long id) {
        if (id == null) {
            return null;
        }
        return queryById(id);
    }

    @Override
    @Cache(key = CacheKey.COMPANY_DOMAIN + ":${domainName}", seconds = 3600, tags = CacheKey.COMPANY_TAG)
    public SysCompEntity getByDomainServer(String domainServer) {
        if (StringUtils.isEmpty(domainServer)) {
            return null;
        }
        return query(comp -> {
            comp.domainServer().eq(domainServer);
            comp.enable().eq(true);
        }).orderBy(comp -> comp.sort().asc()).firstOrNull();
    }

    @Override
    @Cache(key = CacheKey.COMPANY_DEFAULT, seconds = 3600, tags = CacheKey.COMPANY_TAG)
    public SysCompEntity getDefaultCompany() {
        return query(comp -> {
            comp.enable().eq(true);
        }).orderBy(comp -> comp.sort().asc()).firstOrNull();
    }

    @Override
    @Cache(key = CacheKey.COMPANY_DEFAULT + ":domain", seconds = 3600, tags = CacheKey.COMPANY_TAG)
    public SysCompEntity getDefaultCompWithDomain() {
        return query(comp -> {
            comp.domainServer().isNotNull();
            comp.enable().eq(true);
        }).orderBy(comp -> comp.sort().asc()).firstOrNull();
    }

    @Override
    @Lock(value = LockKey.COMPANY_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.COMPANY_TAG)
    public void add(SysCompDTO dto) {
        ValidUtils.checkNotNull(dto);
        AssertUtils.isFalse(Boolean.TRUE.equals(configService.getBoolean(ConfigKey.SINGLE_COMPANY)),
                "当前为单公司/租户模式，不允许新增公司/租户");
        checkDTO(dto);
        if (query(comp -> comp.code().eq(dto.getCode())).any()) {
            throw new ArgumentException("公司/租户编码[" + dto.getCode() + "]已存在");
        }
        if (query(comp -> comp.name().eq(dto.getName())).any()) {
            throw new ArgumentException("公司/租户名称[" + dto.getName() + "]已存在");
        }
        if (insert(dto.toEntity()) == 0) {
            throw new RuntimeException("新增公司失败");
        }
    }

    @Override
    @CacheRemove(tags = CacheKey.COMPANY_TAG)
    @Lock(value = LockKey.COMPANY_EDIT, name = businessName)
    public void changeStatus(@NotNull(message = "公司/租户id不能为空") Long id,
                             @NotNull(message = "是否启用不能为空") Boolean enable) {
        AssertUtils.isTrue(query(comp -> comp.id().eq(id)).any(), "公司/租户ID[" + id + "]不存在");
        updatable().setColumns(comp -> comp.enable().set(enable))
                .whereById(id).executeRows();
    }

    @Override
    @CacheRemove(tags = CacheKey.COMPANY_TAG)
    @Lock(value = LockKey.COMPANY_EDIT, name = businessName)
    public void update(SysCompDTO dto) {
        ValidUtils.checkNotNull(dto);
        var userEntity = queryById(dto.getId());
        if (userEntity == null) {
            throw new ArgumentException("公司ID：" + dto.getId() + "不存在");
        }
        //更新时密码允许留空（沿用原密码），需在查询出原记录后再校验
        checkDTO(dto, userEntity);
        if (StringUtils.isNotEmpty(dto.getDomainServer()) && !dto.getDomainServer().equals(userEntity.getDomainServer())) {
            long count = query(comp -> comp.domainServer().eq(dto.getDomainServer())).count();
            if (count > 0) {
                throw new ArgumentException("域控根域名：" + dto.getDomainServer() + "已存在");
            }
        }
        db.updatable(dto.toEntity())
                .setIgnoreColumns(StringUtils.isEmpty(dto.getDomainUserPwd()), comp -> comp.domainUserPwd())
                .executeRows();
    }

    @Override
    @Cache(key = CacheKey.COMPANY_LIST, seconds = 3600, tags = CacheKey.COMPANY_TAG)
    public List<SysCompDTO> getList() {
        return query()
                .orderBy(comp -> comp.sort().asc())
                .select(comp -> Select.of(SysCompDTO.class, comp.FETCHER.allFieldsExclude(comp.domainUserPwd())))
                .toList();
    }

    @Override
    public List<SysCompDTO> getList(Collection<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return List.of();
        }
        return queryByIds(ids, SysCompDTO.class);
    }

    @Override
    public SysCompEntity getByCurrentUser() {
        var userInfo = AuthSupport.getUserInfoNotNull();
        return queryById(userInfo.getCompId());
    }

    protected void checkDTO(SysCompDTO dto) {
        checkDTO(dto, null);
    }

    /**
     * 校验租户信息
     *
     * @param dto      租户信息
     * @param existing 更新时的原记录，新增传 null
     */
    protected void checkDTO(SysCompDTO dto, SysCompEntity existing) {
        AssertUtils.notNull(dto, ValidMsg.OBJECT_CANT_NULL);
        //新增与更新均需校验：填了域控地址必须填域账号密码
        if (StringUtils.isNotEmpty(dto.getDomainServer())) {
            AssertUtils.notEmpty(dto.getDomainUserName(), "域控地址填写后域账号必填");
            //更新时密码留空表示沿用原密码，仅当原记录也没有密码时才要求填写
            boolean pwdMissing = StringUtils.isEmpty(dto.getDomainUserPwd())
                    && (existing == null || StringUtils.isEmpty(existing.getDomainUserPwd()));
            AssertUtils.isFalse(pwdMissing, "域控地址填写后域账号密码必填");
        }
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysCompEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
