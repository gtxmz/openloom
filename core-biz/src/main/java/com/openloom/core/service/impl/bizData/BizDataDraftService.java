package com.openloom.core.service.impl.bizData;

import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.LockType;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.bizData.SysBizDataDraftEntity;
import com.openloom.core.domain.bizData.proxy.SysBizDataDraftEntityProxy;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.file.IFileContextService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import com.openloom.core.kernel.base.CompEntity;

/**
 * 业务数据草稿服务实现
 */
@Component
@Valid
@XSlf4j
public class BizDataDraftService extends BaseService<SysBizDataDraftEntity, SysBizDataDraftEntityProxy>
        implements IBizDataDraftService {

    /**
     * 草稿默认有效时长（小时）
     */
    private static final int DRAFT_EXPIRE_HOURS = 24;
    /**
     * 每次清理的最大记录数
     */
    private static final int CLEAN_BATCH = 500;

    @Inject
    private IFileContextService fileContextService;
    @Inject
    private ILockService lockService;

    @Override
    public Long prepareDraft(Long businessId, Long modelId) {
        AssertUtils.notNull(businessId, "业务ID不能为空");
        AssertUtils.notNull(modelId, "模型ID不能为空");
        var entity = new SysBizDataDraftEntity();
        entity.setId(IdUtils.getId());
        entity.setBusinessId(businessId);
        entity.setModelId(modelId);
        entity.setUserId(AuthSupport.getLoginIdNotNull());
        entity.setCompId(AuthSupport.getCompIdNotNull());
        entity.setExpireTime(LocalDateTime.now().plusHours(DRAFT_EXPIRE_HOURS));
        insert(entity);
        return entity.getId();
    }

    @Override
    public void migrateToData(Long draftId, Long modelId, Long dataId) {
        if (draftId == null) {
            return;
        }
        AssertUtils.notNull(modelId, "模型ID不能为空");
        AssertUtils.notNull(dataId, "数据ID不能为空");
        fileContextService.migrateContext(FileContextType.BIZ_DATA_DRAFT, draftId,
                new FileContext(FileContextType.BIZ_DATA, dataId, modelId));
        db.deletable(SysBizDataDraftEntity.class)
                .where(d -> d.id().eq(draftId))
                .executeRows();
    }

    @Override
    public SysBizDataDraftEntity getById(Long draftId) {
        return queryById(draftId);
    }

    @Override
    public void cleanExpiredDrafts() {
        lockService.tryLock(LockKey.BIZ_DATA_DRAFT_CLEAN, "清理过期业务数据草稿", LockType.NORMAL,
                30, TimeUnit.SECONDS, () -> {
                    var now = LocalDateTime.now();
                    long lastId = 0;
                    while (true) {
                        Long cursor = lastId;
                        //定时清理无会话租户，需跳过CompEntity自动追加的comp_id过滤，覆盖全部租户
                        var list = query()
                                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                                .where(d -> d.expireTime().le(now))
                                .where(d -> d.id().gt(cursor))
                                .orderBy(d -> d.id().asc())
                                .limit(0, CLEAN_BATCH)
                                .toList();
                        if (ListUtils.isEmpty(list)) {
                            return;
                        }
                        lastId = list.getLast().getId();
                        var ids = list.stream().map(SysBizDataDraftEntity::getId).toList();
                        db.deletable(SysBizDataDraftEntity.class)
                                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                                .where(d -> d.id().in(ids))
                                .executeRows();
                        log.info("清理过期业务数据草稿 {} 条", ids.size());
                    }
                });
    }
}
