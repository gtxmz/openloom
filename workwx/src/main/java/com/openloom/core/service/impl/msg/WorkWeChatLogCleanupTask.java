package com.openloom.core.service.impl.msg;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.core.domain.log.SysWorkWechatSendLogEntity;
import com.openloom.core.service.ILogCleanupTask;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 企业微信发送日志过期清理：按 {@link ConfigKey#WORKWX_LOG_EXP} 保留天数分批删除。
 */
@Component
@XSlf4j
public class WorkWeChatLogCleanupTask implements ILogCleanupTask {
    private static final int BATCH_ROWS = 1000;
    @Inject("${open-loom.log.useMasterInLog}")
    protected Boolean useMaster;
    @Inject
    protected EasyEntityQuery masterDb;
    @Inject
    protected IConfigService configService;
    @Inject
    protected ILogService logService;
    private EasyEntityQuery logDb;

    @Init
    public void init() {
        logDb = Boolean.TRUE.equals(useMaster) ? masterDb : DbUtils.getEasyEntityQueryNotNull("log");
    }

    @Override
    public String name() {
        return "清理过期企业微信发送日志";
    }

    @Override
    public void cleanup() {
        var days = configService.getInteger(ConfigKey.WORKWX_LOG_EXP);
        if (days == null || days <= 0) {
            return;
        }
        logService.awaitLogTables();
        var deadline = LocalDateTime.now().minusDays(days);
        int total = 0;
        long cursor = 0;
        while (true) {
            long lastCursor = cursor;
            List<Long> ids = logDb.queryable(SysWorkWechatSendLogEntity.class)
                    .where(l -> {
                        l.id().gt(lastCursor);
                        l.time().le(deadline);
                    })
                    .orderBy(l -> l.id().asc())
                    .limit(0, BATCH_ROWS)
                    .select(l -> l.id())
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            cursor = ids.getLast();
            total += logDb.deletable(SysWorkWechatSendLogEntity.class)
                    .where(l -> l.id().in(ids))
                    .allowDeleteStatement(true)
                    .executeRows();
            if (ids.size() < BATCH_ROWS) {
                break;
            }
        }
        log.info("企业微信发送日志清理完成：删除[{}]条", total);
    }
}
