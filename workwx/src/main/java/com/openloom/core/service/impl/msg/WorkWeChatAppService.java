package com.openloom.core.service.impl.msg;

import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.domain.msg.workwechat.appinfo.SysWorkWechatAppInfoDTO;
import com.openloom.core.domain.msg.workwechat.appinfo.SysWorkWechatAppInfoEntity;
import com.openloom.core.domain.msg.workwechat.appinfo.proxy.SysWorkWechatAppInfoEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.msg.IWorkWeChatAppService;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import org.noear.solon.annotation.Component;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * 企业微信应用配置服务实现。
 *
 * @since 0.0.1
 */
@Component
public class WorkWeChatAppService extends BaseService<SysWorkWechatAppInfoEntity, SysWorkWechatAppInfoEntityProxy>
        implements IWorkWeChatAppService, TableSyncProvider {
    protected final String businessName = "企业微信应用";

    /**
     * 应用列表（管理端）：排除应用密钥与推送 token，避免敏感凭据回传前端
     */
    @Override
    @Cache(key = CacheKey.WORKWX_APPINFO + "all", seconds = 28800, tags = CacheKey.WORKWX_APPINFO_TAG)
    public List<SysWorkWechatAppInfoDTO> getList() {
        return query()
                .orderBy(appinfo -> appinfo.sort().asc())
                .select(appinfo -> Select.of(SysWorkWechatAppInfoDTO.class,
                        appinfo.FETCHER.allFieldsExclude(appinfo.corpSecret(), appinfo.token(), appinfo.expireTime())))
                .toList();
    }

    @Cache(key = CacheKey.WORKWX_APPINFO + "${name}", seconds = 28800, tags = CacheKey.WORKWX_APPINFO_TAG)
    public SysWorkWechatAppInfoDTO getByName(String name) {
        if (StringUtils.isEmpty(name)) {
            return query()
                    .orderBy(appinfo -> appinfo.sort().asc())
                    .select(SysWorkWechatAppInfoDTO.class)
                    .firstOrNull();
        }
        return query(appinfo -> appinfo.name().like(name))
                .orderBy(appinfo -> appinfo.sort().asc())
                .select(SysWorkWechatAppInfoDTO.class)
                .firstOrNull();
    }

    @Cache(key = CacheKey.WORKWX_APPINFO + "default", seconds = 28800, tags = CacheKey.WORKWX_APPINFO_TAG)
    public SysWorkWechatAppInfoDTO getDefault() {
        return query(appinfo -> appinfo.fallback().eq(true))
                .orderBy(appinfo -> appinfo.sort().asc())
                .select(SysWorkWechatAppInfoDTO.class)
                .firstOrNull();
    }

    @Override
    @CacheRemove(tags = CacheKey.WORKWX_APPINFO_TAG)
    @Lock(value = LockKey.WORKWX_APPINFO_EDIT, name = businessName)
    @Transaction
    public Long add(@Validated @NotNull(message = "参数不能为null") SysWorkWechatAppInfoDTO dto) {
        AssertUtils.isTrue(StringUtils.isNotEmpty(dto.getCorpSecret()), "应用密钥不能为空");
        AssertUtils.isFalse(query(appinfo -> appinfo.name().eq(dto.getName())).any(), "应用名称：" + dto.getName() + "已存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(dto.getFallback()) && query(appinfo -> appinfo.fallback().eq(true)).any(), "系统已存在默认应用");
        SysWorkWechatAppInfoEntity entity = dto.toEntity();
        insert(entity);
        return entity.getId();
    }

    @Override
    @CacheRemove(tags = CacheKey.WORKWX_APPINFO_TAG)
    @Lock(value = LockKey.WORKWX_APPINFO_EDIT, name = businessName)
    @Transaction
    public void update(@Validated @NotNull(message = "参数不能为null") SysWorkWechatAppInfoDTO dto) {
        AssertUtils.notNull(dto.getId(), "id不能为空");
        AssertUtils.isTrue(query(appinfo -> appinfo.id().eq(dto.getId())).any(), "id:" + dto.getId() + "不存在");
        AssertUtils.isFalse(query(appinfo -> {
            appinfo.id().ne(dto.getId());
            appinfo.name().eq(dto.getName());
        }).any(), "应用名称：" + dto.getName() + "已存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(dto.getFallback()) && query(appinfo -> {
            appinfo.id().ne(dto.getId());
            appinfo.fallback().eq(true);
        }).any(), "系统已存在默认应用");
        update(dto.toEntity());
    }

    @Override
    @CacheRemove(tags = CacheKey.WORKWX_APPINFO_TAG)
    @Lock(value = LockKey.WORKWX_APPINFO_EDIT, name = businessName)
    @Transaction
    public void delete(@NotNull(message = "id不能为空") Long id) {
        AssertUtils.isTrue(query(appinfo -> appinfo.id().eq(id)).any(), "id:" + id + "不存在");
        deleteById(id);
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysWorkWechatAppInfoEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
