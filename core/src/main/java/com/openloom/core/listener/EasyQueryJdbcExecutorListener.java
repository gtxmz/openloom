package com.openloom.core.listener;

import com.easy.query.core.basic.extension.formater.DefaultSQLParameterPrintFormat;
import com.easy.query.core.basic.extension.formater.SQLParameterPrintFormat;
import com.easy.query.core.basic.extension.listener.JdbcExecuteAfterArg;
import com.easy.query.core.basic.extension.listener.JdbcExecuteBeforeArg;
import com.easy.query.core.basic.extension.listener.JdbcExecutorListener;
import com.easy.query.core.inject.ServiceProvider;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.db.DataSourceName;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.service.event.IEventBusService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;

/**
 * EasyQuery的JDBC执行监听器，用于记录sql执行时长，对于执行超过指定时长的SQL做记录。
 */
@XSlf4j
public class EasyQueryJdbcExecutorListener implements JdbcExecutorListener {
    private final ServiceProvider serviceProvider;
    private Integer slowSqlSeconds;
    private boolean recordSlowSql = true;
    private final SQLParameterPrintFormat parameterPrintFormat = new DefaultSQLParameterPrintFormat();

    public EasyQueryJdbcExecutorListener(ServiceProvider serviceProvider) {
        this.serviceProvider = serviceProvider;
        // 默认慢SQL时间是2秒，后续会监听配置变更，系统启动完成后会将所有配置的值分发一遍
        slowSqlSeconds = 2;
        BeanUtils.getBeanAsync(IEventBusService.class, eventBusService -> {
            eventBusService.subscribe(ConfigEvent.class, message -> {
                var e = message.data();
                if (e.key().equals(ConfigKey.RECORD_SLOW_SQL)) {
                    if (StringUtils.isEmpty(e.value())) {
                        throw new ArgumentException("配置项[" + e.key() + "]不能为空");
                    }
                    recordSlowSql = Boolean.parseBoolean(e.value());
                }
                if (e.key().equals(ConfigKey.SLOW_SQL)) {
                    if (StringUtils.isEmpty(e.value())) {
                        throw new ArgumentException("配置项[" + e.key() + "]不能为空");
                    }
                    slowSqlSeconds = Integer.parseInt(e.value());
                }
            });
        });
    }

    /**
     * 是否需要开启监听
     *
     * @return true表示开启
     */
    @Override
    public boolean enable() {
        return recordSlowSql;
    }

    @Override
    public void onExecuteBefore(JdbcExecuteBeforeArg arg) {
    }

    @Override
    public void onExecuteAfter(JdbcExecuteAfterArg afterArg) {
        var beforeArg = afterArg.getBeforeArg();
        //SQL执行耗时（毫秒）
        long elapsed = afterArg.getEnd() - beforeArg.getStart();
        var sql = beforeArg.getSql();
        DataSourceName dsn = serviceProvider.getService(DataSourceName.class);
        String name = dsn == null ? "" : dsn.name().replace("ds-", "");
        var params = beforeArg.getSqlParameters();
        //耗时达到条件并且不是批处理（params数量大于1表示批处理）
        if (recordSlowSql && elapsed >= slowSqlSeconds * 1000L && params.size() <= 1) {
            //输出慢SQL几个字，便于在日志文件中定位
            log.warn("==> 慢SQL,数据源:{},耗时:{}", name, elapsed);
            log.warn("==> 慢SQL:{}", sql);
            if (ListUtils.isNotEmpty(params)) {
                log.warn("==> 慢SQL参数:{}", parameterPrintFormat.format(params.getFirst()));
            }
        }
    }
}
