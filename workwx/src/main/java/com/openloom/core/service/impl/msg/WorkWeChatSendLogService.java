package com.openloom.core.service.impl.msg;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.domain.log.SysWorkWechatSendLogDTO;
import com.openloom.core.domain.log.SysWorkWechatSendLogEntity;
import com.openloom.core.domain.log.SysWorkWechatSendLogQuery;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.service.msg.IWorkWechatSendLogService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.DbUtils;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;

/**
 * 企业微信主动发送消息日志：落日志数据源（与 open-loom.log.useMasterInLog 同口径）。
 * <p>写入失败只记录告警，不影响消息推送主流程。</p>
 */
@Component
@Valid
@XSlf4j
public class WorkWeChatSendLogService implements IWorkWechatSendLogService {
    @Inject("${open-loom.log.useMasterInLog}")
    protected Boolean useMaster;
    @Inject
    protected EasyEntityQuery masterDb;
    @Inject
    protected ILogService logService;
    /**
     * 日志库数据源
     */
    protected EasyEntityQuery logDb;

    @Init
    public void init() {
        logDb = Boolean.TRUE.equals(useMaster) ? masterDb : DbUtils.getEasyEntityQueryNotNull("log");
    }

    @Override
    public void add(SysWorkWechatSendLogEntity entry) {
        try {
            if (entry.getId() == null) {
                entry.setId(IdUtils.getId());
            }
            if (entry.getTime() == null) {
                entry.setTime(LocalDateTime.now());
            }
            logDb.insertable(entry).configure(config -> config.setPrintSQL(false)).executeRows();
        } catch (Throwable e) {
            log.warn("企业微信消息发送日志写入失败（不影响发送）", e);
        }
    }

    @Override
    public EasyPageResult<SysWorkWechatSendLogDTO> queryByPage(SysWorkWechatSendLogQuery query) {
        logService.awaitLogTables();
        var userInfo = AuthSupport.getUserInfo();
        boolean isSuperAdmin = userInfo != null && userInfo.isSuperAdmin();
        var compId = AuthSupport.getCompIdNotNull();
        return logDb.queryable(SysWorkWechatSendLogEntity.class)
                .whereObject(query)
                .where(sendLog -> {
                    if (!isSuperAdmin) {//非超级管理员则需要限定公司/租户
                        sendLog.compId().eq(compId);
                    }
                })
                .orderBy(sendLog -> sendLog.time().desc())
                //列表不返回请求体与响应体，详情接口按需获取
                .select(sendLog -> Select.of(SysWorkWechatSendLogDTO.class,
                        sendLog.FETCHER.allFieldsExclude(sendLog.body(), sendLog.result())))
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    public SysWorkWechatSendLogDTO getDetail(Long id) {
        logService.awaitLogTables();
        AssertUtils.notNull(id, "id不能为null");
        var userInfo = AuthSupport.getUserInfo();
        boolean isSuperAdmin = userInfo != null && userInfo.isSuperAdmin();
        var compId = AuthSupport.getCompIdNotNull();
        var detail = logDb.queryable(SysWorkWechatSendLogEntity.class)
                .where(sendLog -> {
                    sendLog.id().eq(id);
                    if (!isSuperAdmin) {//非超级管理员则需要限定公司/租户
                        sendLog.compId().eq(compId);
                    }
                })
                .select(sendLog -> Select.of(SysWorkWechatSendLogDTO.class, sendLog.FETCHER.allFields()))
                .firstOrNull();
        AssertUtils.notNull(detail, "ID[" + id + "]对应的日志不存在或无权查看");
        return detail;
    }
}
