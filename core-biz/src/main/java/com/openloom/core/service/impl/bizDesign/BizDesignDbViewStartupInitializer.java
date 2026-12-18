package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.AppContext;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 启动数据库视图补齐器：在种子导入之后（{@code AppBeanLoadEndEvent}、所有 {@code @Init} 之前）
 * 对「曾经同步过（viewSyncedSql 非空）但物理视图缺失」的数据库视图模型自动重建视图，
 * 并按实际视图列对账字段行，保证种子中的视图模型（如 v_all_user）部署后无需手工建视图。
 * <p>只补齐「视图缺失」：viewSql 与 viewSyncedSql 不一致（模型改了定义尚未重新同步）不自动替换，
 * 仍由模型同步入口人工触发；{@code open-loom.db.schema-sync-enabled=false} 时整体跳过；
 * 单个视图失败仅记录错误，不阻断启动。</p>
 */
@XSlf4j
public final class BizDesignDbViewStartupInitializer {

    /**
     * 启动 DDL 串行化锁的等待时长（秒）：与表结构同步共用同一把锁，避免多实例并发建/删视图互相干扰
     */
    private static final long VIEW_LOCK_WAIT_SECONDS = 120L;

    private BizDesignDbViewStartupInitializer() {
    }

    /**
     * 补齐缺失的数据库视图
     *
     * @param context 应用上下文（事件发生时 bean 已构造并完成注入）
     */
    public static void syncMissingViews(AppContext context) {
        if (!context.cfg().getBool(ConfigKey.SCHEMA_SYNC_ENABLED, true)) {
            log.info("启动数据库视图同步已关闭（{}=false），跳过视图补齐", ConfigKey.SCHEMA_SYNC_ENABLED);
            return;
        }
        List<SysBizDataModelEntity> models;
        try {
            models = DbUtils.getEasyEntityQuery().queryable(SysBizDataModelEntity.class)
                    .where(m -> m.sourceType().eq(BizDesignFieldConstants.SOURCE_TYPE_DB_VIEW))
                    .toList();
        } catch (Throwable e) {
            log.error("启动数据库视图同步跳过：查询视图模型失败（不阻断启动）", e);
            return;
        }
        var targets = new ArrayList<SysBizDataModelEntity>();
        for (var model : models) {
            if (StringUtils.isEmpty(model.getCode()) || StringUtils.isEmpty(model.getViewSql())
                    || StringUtils.isEmpty(model.getViewSyncedSql())) {
                continue;
            }
            try {
                if (!DynamicTableFacade.viewExists(model.getCode())) {
                    targets.add(model);
                }
            } catch (Throwable e) {
                log.warn("启动数据库视图同步：检查视图[{}]存在性失败，跳过", model.getCode(), e);
            }
        }
        if (targets.isEmpty()) {
            return;
        }
        var viewService = context.getBean(BizDesignDbViewModelService.class);
        if (viewService == null) {
            log.warn("启动数据库视图同步跳过：未找到视图服务组件");
            return;
        }
        var created = new AtomicInteger();
        var executed = new AtomicBoolean(false);
        Runnable run = () -> {
            for (var model : targets) {
                try {
                    if (DynamicTableFacade.viewExists(model.getCode())) {
                        continue;//其他实例已建好，不重复建/不覆盖
                    }
                    viewService.syncDbView(model);
                    created.incrementAndGet();
                    log.info("启动数据库视图同步：已创建视图[{}]，模型[{}]", model.getCode(), model.getName());
                } catch (Throwable e) {
                    //并发建视图冲突时回查：视图已存在视为成功，否则记录错误不阻断启动
                    if (safeViewExists(model.getCode())) {
                        log.warn("启动数据库视图同步：视图[{}]创建失败但已存在（并发/多实例创建），按幂等成功继续：{}",
                                model.getCode(), e.getMessage());
                    } else {
                        log.error("启动数据库视图同步失败（不阻断启动）：视图[{}]，模型[{}]",
                                model.getCode(), model.getName(), e);
                    }
                }
            }
        };
        var lockService = context.getBean(ILockService.class);
        if (lockService != null) {
            try {
                lockService.tryLock(LockKey.SCHEMA_SYNC_STARTUP, "启动数据库视图同步", VIEW_LOCK_WAIT_SECONDS,
                        TimeUnit.SECONDS, () -> {
                            executed.set(true);
                            run.run();
                        });
            } catch (Throwable e) {
                //锁不可用（无 Redis/锁上下文缺失/等待超时）：按幂等回查降级继续，绝不因锁失败阻断启动
                log.warn("未获取到启动数据库视图同步锁，按幂等回查继续：{}", e.getMessage());
            }
        }
        if (!executed.get()) {
            run.run();
        }
        log.info("启动数据库视图同步完成：缺失视图={}，新建={}", targets.size(), created.get());
    }

    private static boolean safeViewExists(String view) {
        try {
            return DynamicTableFacade.viewExists(view);
        } catch (Throwable e) {
            return false;
        }
    }
}
