package com.openloom.core.interceptor;

import com.easy.query.core.basic.jdbc.executor.DefaultEntityExpressionExecutor;
import com.easy.query.core.basic.jdbc.executor.ExecutorContext;
import com.easy.query.core.basic.jdbc.parameter.SQLParameter;
import com.easy.query.core.enums.ExecuteMethodEnum;
import com.easy.query.core.expression.executor.query.ExecutionContextFactory;
import com.easy.query.core.expression.sql.builder.EntityExpressionBuilder;
import com.easy.query.core.expression.sql.builder.EntityInsertExpressionBuilder;
import com.easy.query.core.expression.sql.builder.EntityPredicateExpressionBuilder;
import com.easy.query.core.expression.sql.expression.EntityPredicateSQLExpression;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.core.domain.configSync.ConfigFreezeGuard;
import com.openloom.core.domain.log.*;
import com.openloom.core.domain.log.SysTaskLogEntity;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.perm.PermCacheSupport;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 本类通过拦截主要实现模拟登录用户的权限控制（不允许增、删、改）
 * 同时在权限相关数据写入成功后触发权限缓存的失效，确保用户的权限变更立即生效
 */
@XSlf4j
public class EasyQueryEntityExpressionExecutor extends DefaultEntityExpressionExecutor {
    @Getter
    //登录类型为只读时允许增/改操作的实体对象，主要是日志相关实体
    private static final Set<Class<?>> allowedEntitySet = new CopyOnWriteArraySet<>(List.of(SysAccessLogEntity.class,
            SysErrorLogEntity.class, SysOpLogEntity.class, SysReqLogEntity.class, SysReqLogRetryEntity.class,
            SysTaskLogEntity.class, SysLoginLogEntity.class));

    public EasyQueryEntityExpressionExecutor(ExecutionContextFactory executionContextFactory) {
        super(executionContextFactory);
    }

    /**
     * 执行sql语句（非查询类）
     */
    @Override
    public long executeSQLRows(ExecutorContext executorContext, String sql, List<SQLParameter> sqlParameters) {
        checkLoginType(null, ExecuteMethodEnum.UNKNOWN);
        var rows = super.executeSQLRows(executorContext, sql, sqlParameters);
        //原生SQL无法得知操作的实体，不作权限缓存失效处理（框架内对权限表的写入均通过实体方式进行）
        return rows;
    }

    /**
     * 对象插入
     */
    @Override
    public <T> long insert(ExecutorContext executorContext, List<T> entities, EntityInsertExpressionBuilder entityInsertExpressionBuilder, boolean fillAutoIncrement) {
        checkLoginType(entities, executorContext.getExecuteMethod());
        ConfigFreezeGuard.check(entityInsertExpressionBuilder.getQueryClass());
        var rows = super.insert(executorContext, entities, entityInsertExpressionBuilder, fillAutoIncrement);
        notifyPermCache(entities);
        return rows;
    }

    /**
     * update或者delete对象
     */
    @Override
    public <T> long executeRows(ExecutorContext executorContext, EntityExpressionBuilder entityExpressionBuilder, List<T> entities) {
        checkLoginType(entities, entityExpressionBuilder.getExpressionContext().getExecuteMethod());
        ConfigFreezeGuard.check(entityExpressionBuilder.getQueryClass());
        var rows = super.executeRows(executorContext, entityExpressionBuilder, entities);
        notifyPermCache(entities);
        return rows;
    }

    /**
     * update或者delete表达式（没有实体对象，无法得知具体影响了哪些数据，命中权限实体时只能整体清空权限缓存）
     */
    @Override
    public long executeRows(ExecutorContext executorContext, EntityPredicateExpressionBuilder entityPredicateExpressionBuilder, EntityPredicateSQLExpression entityPredicateSQLExpression) {
        checkLoginType(null, entityPredicateExpressionBuilder.getExpressionContext().getExecuteMethod());
        ConfigFreezeGuard.check(entityPredicateExpressionBuilder.getQueryClass());
        var rows = super.executeRows(executorContext, entityPredicateExpressionBuilder, entityPredicateSQLExpression);
        notifyPermCache(entityPredicateExpressionBuilder.getQueryClass(), null);
        return rows;
    }

    /**
     * 写入成功后，若实体是权限相关的则触发权限缓存失效（内部已处理异常，不影响业务写入）
     *
     * @param entities 被写入的实体对象列表
     */
    protected <T> void notifyPermCache(List<T> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        var first = entities.stream().filter(Objects::nonNull).findFirst().orElse(null);
        if (first == null) {
            return;
        }
        notifyPermCache(first.getClass(), entities);
    }

    /**
     * 写入成功后，若实体类是权限相关的则触发权限缓存失效（内部已处理异常，不影响业务写入）
     *
     * @param entityClass 实体类，可能为null（非实体操作）
     * @param entities    被写入的实体对象列表，表达式方式的更新/删除时为null
     */
    protected void notifyPermCache(Class<?> entityClass, List<?> entities) {
        if (PermCacheSupport.isPermEntity(entityClass)) {
            PermCacheSupport.notifyPermEntityChanged(entityClass, entities);
        }
    }

    /**
     * 检查当前登录用户是否是只读的登录类型，如果是则不允许白名单实体类之外的增、删、改操作
     * 即便是白名单类，也仅允许更新与写入，不允许删除操作
     *
     * @param entities      操作的实体类列表
     * @param executeMethod 执行的方法
     */
    protected <T> void checkLoginType(List<T> entities, ExecuteMethodEnum executeMethod) {
        var tokenInfo = AuthSupport.getTokenInfo();
        if (tokenInfo != null && AuthSupport.getReadOnlyLoginTypeSet().contains(tokenInfo.getLoginType())) {
            //当前登录类型为只读，判断是否允许增、删、改
            boolean allowed = true;
            if (entities != null && !entities.isEmpty()) {
                for (T entity : entities) {
                    if (entity != null) {
                        if (ExecuteMethodEnum.UNKNOWN.equals(executeMethod) || ExecuteMethodEnum.DELETE.equals(executeMethod) ||
                                ExecuteMethodEnum.INSERT.equals(executeMethod) || ExecuteMethodEnum.UPDATE.equals(executeMethod)) {
                            //如果是增、删、改、未知的操作则判断是否是允许的实体类
                            boolean isAllowedEntity = allowedEntitySet.stream()
                                    .filter(clazz -> clazz.isAssignableFrom(entity.getClass()))
                                    .findFirst().orElse(null) != null;
                            allowed = isAllowedEntity && (ExecuteMethodEnum.INSERT.equals(executeMethod) || ExecuteMethodEnum.UPDATE.equals(executeMethod));
                            if (!allowed) {
                                //如果不允许，则中断对于实体类列表的遍历，即：只要有一个实体类型不允许增删改则报错
                                break;
                            }
                        }
                    } else {
                        //实体类型为空，则直接不允许增删改
                        allowed = false;
                        break;
                    }
                }
            } else {
                //没有实体类型，则根据执行的操作类型判断是否允许
                allowed = !ExecuteMethodEnum.UNKNOWN.equals(executeMethod)
                        && !ExecuteMethodEnum.DELETE.equals(executeMethod)
                        && !ExecuteMethodEnum.INSERT.equals(executeMethod)
                        && !ExecuteMethodEnum.UPDATE.equals(executeMethod);
            }
            if (!allowed) {
                throw new NotAllowedException("登录类型[" + tokenInfo.getLoginType().getName() + "]只允许读取数据，不能增删改");
            }
        }
    }
}
