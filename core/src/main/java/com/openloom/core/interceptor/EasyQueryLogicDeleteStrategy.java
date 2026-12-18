package com.openloom.core.interceptor;

import com.easy.query.core.basic.extension.logicdel.LogicDeleteBuilder;
import com.easy.query.core.basic.extension.logicdel.abstraction.AbstractLogicDeleteStrategy;
import com.easy.query.core.expression.lambda.SQLActionExpression1;
import com.easy.query.core.expression.parser.core.base.ColumnSetter;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 因为启用了逻辑删除，所以删除其实就是更新deleted字段，但是EasyQuery默认的是没有同步修改update_time、update_by、update_ip这几个字段
 * 所以需要自定义逻辑删除的处理类来进行处理
 */
@XSlf4j
public class EasyQueryLogicDeleteStrategy extends AbstractLogicDeleteStrategy {
    @Getter
    //使用单例模式，避免创建多个对象实例，耗费内存
    private static final EasyQueryLogicDeleteStrategy instance = new EasyQueryLogicDeleteStrategy();

    private EasyQueryLogicDeleteStrategy() {
        //私有化构造函数，避免创建多个对象实例，耗费内存
    }

    /**
     * 用来区分不同的类，对应LogicDelete注解中strategyName字段的值
     *
     * @return 名称
     */
    @Override
    public String getStrategy() {
        return this.getClass().getSimpleName();
    }

    /**
     * 在where条件中增加@LogicDelete注解的字段的值为false的过滤条件
     */
    @Override
    @SuppressWarnings("unchecked")
    protected SQLActionExpression1<WherePredicate<Object>> getPredicateFilterExpression(LogicDeleteBuilder builder, String propertyName) {
        return o -> {
            //是否忽略逻辑删除字段
            boolean ignore = false;
            //获取参数
            var arg = o.getEntityExpressionBuilder().getExpressionContext().getConfigureArgument().getArg();
            //只处理参数是Map的情况，严格来说应该是Map<EasyQueryConfigType, Object>
            if (arg != null && Map.class.isAssignableFrom(arg.getClass())) {
                var map = (Map<EasyQueryConfigType, Object>) arg;
                //读取忽略逻辑删除相关的配置值
                Object config = map.get(EasyQueryConfigType.IGNORE_DELETED);
                if (config instanceof List) {
                    ignore = ((List<Class<?>>) config).contains(o.getEntityMetadata().getEntityClass());
                } else if (config instanceof Boolean) {
                    ignore = (Boolean) config;
                } else {
                    if (config != null) {
                        throw new IllegalArgumentException("EasyQueryConfigType.IGNORE_DELETED配置的值类型必须是Boolean或List<Class<?>>");
                    }
                }
            }
            if (!ignore) {
                o.eq(propertyName, false);
            }
        };
    }

    /**
     * 删除数据时执行逻辑删除，将逻辑删除字段设置为true，同时更新更新时间、更新人、更新IP字段
     */
    @Override
    protected SQLActionExpression1<ColumnSetter<Object>> getDeletedSQLExpression(LogicDeleteBuilder builder, String propertyName) {
        return o -> o.set(propertyName, true)
                .set(Entity.Fields.updateBy, AuthSupport.getLoginId())
                .set(Entity.Fields.updateTime, LocalDateTime.now())
                .set(Entity.Fields.updateIp, ContextUtils.getIp());
    }
}
