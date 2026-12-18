package com.openloom.core.service.impl.notice;

import com.openloom.common.constant.ConfigKey;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.notice.NoticeSource;
import com.openloom.core.domain.notice.SysNoticeEntity;
import com.openloom.core.domain.notice.SysNoticeUserEntity;
import com.openloom.core.domain.notice.proxy.SysNoticeUserEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.config.IConfigService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 流程消息已读过期清理器：每日清理工作流自动推送（source=FLOW）且接收人已读超过保留天数的消息。
 * <p>未读消息不触碰（避免丢待办提醒），人工发送的通知不受影响，仍由管理端维护。
 * 逻辑删除与任务撤回同口径，可追溯；定时任务无会话租户，查询与删除统一跳过 CompEntity 的 comp_id 过滤。
 * 两阶段：先删过期已读接收行并回收无有效接收行的流程主表，再兜底扫描孤儿主表（回收阶段中途中断的残留）。</p>
 */
@Component
@XSlf4j
public class NoticeReadCleanupService extends BaseService<SysNoticeUserEntity, SysNoticeUserEntityProxy> {

    /**
     * 每批处理条数：避免积压时一次性加载全量结果导致内存溢出与长事务
     */
    private static final int BATCH = 500;

    @Inject
    private IConfigService configService;

    /**
     * 清理入口：保留天数取配置 {@link ConfigKey#NOTICE_FLOW_READ_EXP}，为0或未配置时不清理。
     */
    public void clearExpiredReadFlowMessages() {
        var deadline = deadlineOf(configService.getInteger(ConfigKey.NOTICE_FLOW_READ_EXP), LocalDateTime.now());
        if (deadline == null) {
            log.info("流程消息已读保留天数为0或未配置，跳过清理");
            return;
        }
        var start = System.currentTimeMillis();
        int receivers = clearExpiredReadReceivers(deadline);
        int orphans = clearOrphanFlowMessages(deadline);
        log.info("流程消息已读清理完成：截止[{}]，删除接收行[{}]条，删除主表[{}]条，耗时[{}]ms",
                deadline, receivers, orphans, System.currentTimeMillis() - start);
    }

    /**
     * 保留天数转截止时间：null 或非正数返回 null（表示不清理）
     *
     * @param days 保留天数
     * @param now  当前时间
     * @return 截止时间；不清理时为 null
     */
    static LocalDateTime deadlineOf(Integer days, LocalDateTime now) {
        return days == null || days <= 0 ? null : now.minusDays(days);
    }

    /**
     * 阶段一：按接收行主键游标分批删除过期已读接收行，并回收无有效接收行的流程主表
     *
     * @param deadline 截止时间（阅读时间在该时间之前视为过期）
     * @return 实际删除的接收行数
     */
    private int clearExpiredReadReceivers(LocalDateTime deadline) {
        int total = 0;
        long lastId = 0;
        while (true) {
            long cursor = lastId;//lambda捕获需effectively final
            try {
                var rows = db.queryable(SysNoticeUserEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                        .innerJoin(SysNoticeEntity.class, (noticeUser, notice) -> notice.id().eq(noticeUser.noticeId()))
                        .where((noticeUser, notice) -> {
                            noticeUser.isRead().eq(true);
                            noticeUser.readTime().le(deadline);
                            noticeUser.id().gt(cursor);
                            notice.source().eq(NoticeSource.FLOW);
                        })
                        .orderBy((noticeUser, _) -> noticeUser.id().asc())
                        .limit(0, BATCH)
                        .toList();
                if (rows.isEmpty()) {
                    return total;
                }
                lastId = rows.getLast().getId();
                var ids = rows.stream().map(SysNoticeUserEntity::getId).toList();
                var noticeIds = rows.stream().map(SysNoticeUserEntity::getNoticeId).distinct().toList();
                //重复已读+超期条件作为并发护栏：选中后用户恰好重读（readTime 刷新）的行不删
                total = (int) (total + db.deletable(SysNoticeUserEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                        .where(noticeUser -> {
                            noticeUser.id().in(ids);
                            noticeUser.isRead().eq(true);
                            noticeUser.readTime().le(deadline);
                        })
                        .executeRows());
                //主表仅在该消息已无任何有效接收行时删除：同一条消息还有未读接收人时保留
                db.deletable(SysNoticeEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                        .where(notice -> {
                            notice.id().in(noticeIds);
                            notice.source().eq(NoticeSource.FLOW);
                            notice.createTime().le(deadline);
                            notice.expression().notExists(db.queryable(SysNoticeUserEntity.class)
                                    .configure(config ->
                                            config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                                    .where(noticeUser -> noticeUser.noticeId().eq(notice.id())));
                        })
                        .executeRows();
                if (rows.size() < BATCH) {
                    return total;
                }
            } catch (Throwable e) {
                //游标未推进，重试同一批会重复失败；记录后结束本轮，下轮继续
                log.error("流程消息已读清理失败（接收行游标={}），本轮结束", cursor, e);
                return total;
            }
        }
    }

    /**
     * 阶段二：兜底回收无有效接收行的过期流程主表（覆盖阶段一删接收行与删主表之间进程中断的残留）
     *
     * @param deadline 截止时间（消息创建时间在该时间之前才纳入）
     * @return 实际删除的主表行数
     */
    private int clearOrphanFlowMessages(LocalDateTime deadline) {
        int total = 0;
        long lastId = 0;
        while (true) {
            long cursor = lastId;//lambda捕获需effectively final
            try {
                List<Long> ids = db.queryable(SysNoticeEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                        .where(notice -> {
                            notice.source().eq(NoticeSource.FLOW);
                            notice.createTime().le(deadline);
                            notice.id().gt(cursor);
                            notice.expression().notExists(db.queryable(SysNoticeUserEntity.class)
                                    .configure(config ->
                                            config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                                    .where(noticeUser -> noticeUser.noticeId().eq(notice.id())));
                        })
                        .orderBy(notice -> notice.id().asc())
                        .limit(0, BATCH)
                        .select(notice -> notice.id())
                        .toList();
                if (ids.isEmpty()) {
                    return total;
                }
                lastId = ids.getLast();
                total = (int) (total + db.deletable(SysNoticeEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                        .where(notice -> notice.id().in(ids))
                        .executeRows());
                if (ids.size() < BATCH) {
                    return total;
                }
            } catch (Throwable e) {
                log.error("流程消息孤儿主表清理失败（主表游标={}），本轮结束", cursor, e);
                return total;
            }
        }
    }
}