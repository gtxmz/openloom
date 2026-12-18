package com.openloom.core.service.impl;

import com.easy.query.core.logging.Log;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.service.event.IEventBusService;
import org.noear.solon.Solon;
import org.slf4j.Logger;

/**
 * EasyQuery打印SQL的配置是静态的，无法动态修改，本类则通过自定义打印实现能动态修改是否打印SQL
 * 在配置文件app.yml中的easy-query.log-class指定了本类为自定义实现类，EasyQuery会自动实例化本类（会有多个实例）
 * 所有日志级别全都打印，由日志框架过滤日志级别
 * error级别的日志会始终打印，不受配置项[是否打印SQL日志]的影响
 */
public class EasyQueryLog implements Log {
    private static volatile boolean printSql = !isPrdEnv();
    private final Logger log;

    private static boolean isPrdEnv() {
        var cfg = Solon.cfg();
        return cfg != null && "prd".equals(cfg.getProperty(ConfigKey.SOLON_ENV));
    }

    static {
        // 监听配置改变事件
        BeanUtils.getBeanAsync(IEventBusService.class, eventBusService -> eventBusService.subscribe(ConfigEvent.class, message -> {
            var e = message.data();
            if (e.key().equals(ConfigKey.PRINT_SQL)) {
                AssertUtils.notEmpty(e.value(), "配置项[" + e.key() + "]不能为空");
                printSql = Boolean.parseBoolean(e.value());
            }
        }));
    }

    public EasyQueryLog(String clazz) {
        //  将log里的class改为原始打印的类
        log = org.slf4j.LoggerFactory.getLogger(clazz);
    }

    @Override
    public boolean isDebugEnabled() {
        return true;
    }

    @Override
    public boolean isTraceEnabled() {
        return true;
    }

    @Override
    public boolean isInfoEnabled() {
        return true;
    }

    @Override
    public void error(String s, Throwable e) {
        log.error(s, e);
    }

    @Override
    public void error(String s) {
        log.error(s);
    }

    @Override
    public void debug(String s) {
        if (printSql) {
            log.debug(s);
        }
    }

    @Override
    public void trace(String s) {
        if (printSql) {
            log.trace(s);
        }
    }

    @Override
    public void info(String s) {
        if (printSql) {
            log.info(s);
        }
    }

    @Override
    public void warn(String s) {
        if (printSql) {
            log.warn(s);
        }
    }
}
