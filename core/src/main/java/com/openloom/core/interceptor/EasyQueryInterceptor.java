package com.openloom.core.interceptor;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.basic.extension.interceptor.EntityInterceptor;
import com.easy.query.core.basic.extension.interceptor.PredicateFilterInterceptor;
import com.easy.query.core.basic.extension.interceptor.UpdateSetInterceptor;
import com.easy.query.core.basic.jdbc.parameter.DefaultToSQLContext;
import com.easy.query.core.common.ValueHolder;
import com.easy.query.core.expression.parser.core.base.ColumnSetter;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.easy.query.core.expression.segment.SQLSegment;
import com.easy.query.core.expression.segment.index.EntitySegmentComparer;
import com.easy.query.core.expression.sql.builder.EntityInsertExpressionBuilder;
import com.easy.query.core.expression.sql.builder.EntityUpdateExpressionBuilder;
import com.easy.query.core.expression.sql.builder.LambdaEntityExpressionBuilder;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.PermissionException;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.annotation.CompId;
import com.openloom.core.annotation.ResId;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.base.VerEntity;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.service.impl.res.ResSupport;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * easy-query的拦截器，仅对继承自Entity或者字段上有@compId注解的实体类有效
 * insert时自动填充id、创建者ID、创建时间、创建者IP，自动判断资源权限（若有资源ID字段）
 * update时自动修改修改者ID、修改时间、修改者IP，自动增加资源ID限制（若有资源ID字段）
 * select时自动增加资源ID的where条件（若有资源ID字段）
 * <a href="http://www.easy-query.com/easy-query-doc/adv/interceptor.html">文档链接</a>
 */
@XSlf4j
public class EasyQueryInterceptor implements EntityInterceptor, UpdateSetInterceptor, PredicateFilterInterceptor {
    @Getter
    //使用单例模式，避免创建多个对象实例，耗费内存
    private static final EasyQueryInterceptor instance = new EasyQueryInterceptor();

    /**
     * 实体权限字段元数据缓存：资源/租户字段与解析后的列名（构建一次，拦截时直接取用）
     */
    private static final Map<Class<?>, PermissionMeta> permissionMetas = new ConcurrentHashMap<>();

    private EasyQueryInterceptor() {
        //私有化构造函数，避免创建多个对象实例，耗费内存
    }

    /**
     * 通过实体插入的操作在此拦截处理
     *
     * @param entityClass                   实体类型
     * @param entityInsertExpressionBuilder 实体插入的表达式构建器
     * @param entity                        实体对象
     */
    @Override
    @SuppressWarnings("unchecked")
    public void configureInsert(Class<?> entityClass, EntityInsertExpressionBuilder entityInsertExpressionBuilder
            , Object entity) {
        // 获取配置参数中
        var arg = entityInsertExpressionBuilder.getExpressionContext().getConfigureArgument().getArg();
        if (Entity.class.isAssignableFrom(entityClass)) {
            var baseEntity = (Entity) entity;
            // ID为空则设置默认值
            if (baseEntity.getId() == null) {
                baseEntity.setId(IdUtils.getId());
            }
            // 创建人、创建人IP、创建时间默认强制用当前的用户的信息，IGNORE_AUDIT指定的实体除外（按实际编辑人回填）
            boolean ignoreAudit = false;
            // 只处理参数是Map的情况，严格来说应该是Map<EasyQueryConfigType, Object>
            if (arg != null && Map.class.isAssignableFrom(arg.getClass())) {
                var map = (Map<EasyQueryConfigType, Object>) arg;
                ignoreAudit = isIgnore(map.get(EasyQueryConfigType.IGNORE_AUDIT), entityClass);
            }
            if (!ignoreAudit) {
                baseEntity.setCreateBy(AuthSupport.getLoginId());
                baseEntity.setCreateIp(ContextUtils.getIp());
                baseEntity.setCreateTime(LocalDateTime.now());
            }
            if (baseEntity.getDeleted() == null) {//默认插入的都是有效数据
                baseEntity.setDeleted(false);
            }
            // 如果继承自VerEntity，则设置默认版本号为1
            if (VerEntity.class.isAssignableFrom(entityClass)) {
                var verEntity = (VerEntity) entity;
                if (verEntity.getVersion() == null) {
                    verEntity.setVersion(1L);
                }
            }
        }
        checkResIdByEntity(arg, entityClass, entity);
        setCompId(entityClass, entity);
    }

    /**
     * 通过实体更新的操作在此拦截处理
     * 自动更新updateBy、updateTime、updateIp字段内容
     *
     * @param entityClass                   实体类型
     * @param entityUpdateExpressionBuilder 实体更新的表达式构建器
     * @param entity                        实体对象
     */
    @Override
    public void configureUpdate(Class<?> entityClass, EntityUpdateExpressionBuilder entityUpdateExpressionBuilder
            , Object entity) {
        if (Entity.class.isAssignableFrom(entityClass)) {
            var baseEntity = (Entity) entity;
            baseEntity.setUpdateBy(AuthSupport.getLoginId());
            baseEntity.setUpdateTime(LocalDateTime.now());
            baseEntity.setUpdateIp(ContextUtils.getIp());
        }
        // 获取配置参数中
        var arg = entityUpdateExpressionBuilder.getExpressionContext().getConfigureArgument().getArg();
        checkResIdByEntity(arg, entityClass, entity);
        setCompId(entityClass, entity);
    }

    @Override
    public String name() {
        return this.getClass().getSimpleName();
    }

    /**
     * 类型匹配，继承Entity或者字段上有@compId、@ResId注解的实体类才会执行自动处理
     *
     * @param entityClass 实体类型
     * @return 类型是否匹配
     */
    @Override
    public boolean apply(@NonNull Class<?> entityClass) {
        return Entity.class.isAssignableFrom(entityClass) || BeanUtils.getAllFields(entityClass).stream()
                .anyMatch(i -> i.isAnnotationPresent(CompId.class) || i.isAnnotationPresent(ResId.class));
    }

    /**
     * 通过表达式set的更新操作在此拦截处理
     * 自动更新updateBy、updateTime、updateIp字段内容
     *
     * @param entityClass                   实体类型
     * @param entityUpdateExpressionBuilder 实体更新的表达式构建器
     * @param columnSetter                  列设置器
     */
    @Override
    @SuppressWarnings("unchecked")
    public void configure(Class<?> entityClass, EntityUpdateExpressionBuilder entityUpdateExpressionBuilder,
                          ColumnSetter<Object> columnSetter) {
        if (Entity.class.isAssignableFrom(entityClass)) {
            var updateByStr = Entity.Fields.updateBy;
            var updateTimeStr = Entity.Fields.updateTime;
            var updateIpStr = Entity.Fields.updateIp;
            var updateBy = new EntitySegmentComparer(entityClass, updateByStr);
            var updateTime = new EntitySegmentComparer(entityClass, updateTimeStr);
            var updateIp = new EntitySegmentComparer(entityClass, updateIpStr);
            columnSetter.getSQLBuilderSegment().forEach(k -> {
                // 没有这边的visit后面的isInSegment都会是false
                updateTime.visit(k);
                updateBy.visit(k);
                updateIp.visit(k);
                return updateTime.isInSegment() && updateBy.isInSegment() && updateIp.isInSegment();
            });
            // 是否已经set了
            if (!updateBy.isInSegment()) {
                columnSetter.set(updateByStr, AuthSupport.getLoginId());
            }
            if (!updateTime.isInSegment()) {
                columnSetter.set(updateTimeStr, LocalDateTime.now());
            }
            if (!updateIp.isInSegment()) {
                columnSetter.set(updateIpStr, ContextUtils.getIp());
            }
        }
        boolean ignoreResId = false;
        // 获取配置参数中
        var arg = entityUpdateExpressionBuilder.getExpressionContext().getConfigureArgument().getArg();
        // 只处理参数是Map的情况，严格来说应该是Map<EasyQueryConfigType, Object>
        if (arg != null && Map.class.isAssignableFrom(arg.getClass())) {
            var map = (Map<EasyQueryConfigType, Object>) arg;
            ignoreResId = isIgnore(map.get(EasyQueryConfigType.IGNORE_RES), entityClass);
        }
        if (!ignoreResId) {
            // 获取当前账号拥有的资源的列表
            var ids = ResSupport.getResourceIds();
            if (ids != null) {// 等于null表示是管理员或者在定时任务中，不需要进行校验
                // 查找有没有资源ID字段
                Field resField = getResIdField(entityClass);
                if (resField != null) {// 有资源ID字段则进行权限校验
                    // 资源ID字段的列名（@Column 别名优先，构建期已解析缓存）
                    var fieldName = permissionMeta(entityClass).resFieldName();
                    var resId = new EntitySegmentComparer(entityClass, fieldName);
                    var tableContext = entityUpdateExpressionBuilder.getExpressionContext().getTableContext();
                    var sqlSegmentValueHolder = new ValueHolder<SQLSegment>();
                    columnSetter.getSQLBuilderSegment().forEach(k -> {
                        resId.visit(k);
                        if (resId.isInSegment()) {
                            sqlSegmentValueHolder.setValue(k);
                        }
                        return resId.isInSegment();
                    });
                    // 如果设置了resId则获取设置的值，并判断是否有权限设置为该值
                    if (resId.isInSegment()) {
                        var toSQLContext = DefaultToSQLContext.defaultToSQLContext(tableContext);
                        sqlSegmentValueHolder.getValue().toSQL(toSQLContext);
                        var parameters = toSQLContext.getParameters();
                        var sqlParameter = parameters.stream().filter(i -> fieldName.equals(i.getPropertyNameOrNull())).findFirst().orElse(null);
                        if (sqlParameter != null) {
                            var value = sqlParameter.getValue();
                            if (value instanceof Long) {
                                // 资源列表不包含当前的资源ID则抛出权限异常
                                if (!ids.contains((Long) value)) {
                                    throw new PermissionException("当前用户无操作资源ID[" + resId + "]的权限");
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 配置表达式where条件,查询,修改(对象/表达式),删除(对象/表达式)
     * 用户在查询,修改,删除的时候可以动态添加条件，如自动添加资源、公司/租户的筛选条件
     *
     * @param entityClass                   实体类型
     * @param lambdaEntityExpressionBuilder lambda表达式构建器
     * @param wherePredicate                where条件构建器
     */
    @Override
    @SuppressWarnings("unchecked")
    public void configure(Class<?> entityClass, LambdaEntityExpressionBuilder lambdaEntityExpressionBuilder
            , WherePredicate<Object> wherePredicate) {
        boolean ignoreResId = false;
        boolean ignoreCompId = false;
        // 获取配置参数中
        var arg = lambdaEntityExpressionBuilder.getExpressionContext().getConfigureArgument().getArg();
        // 只处理参数是Map的情况，严格来说应该是Map<EasyQueryConfigType, Object>
        if (arg != null && Map.class.isAssignableFrom(arg.getClass())) {
            var map = (Map<EasyQueryConfigType, Object>) arg;
            ignoreResId = isIgnore(map.get(EasyQueryConfigType.IGNORE_RES), entityClass);
            ignoreCompId = isIgnore(map.get(EasyQueryConfigType.IGNORE_COMP), entityClass);
        }
        if (!ignoreResId) {
            Field resField = getResIdField(entityClass);
            if (resField != null) {
                // 查询当前用户的资源权限，null表示有所有权限，空数组表示没有任何权限
                var ids = ResSupport.getResourceIds();
                if (ids != null) {
                    String fieldName = permissionMeta(entityClass).resFieldName();
                    // easyQuery框架做了判断，如果ids为null或空数组，最终生成的sql是and 1=2，所以不需要判断数组是否为空
                    wherePredicate.and().in(fieldName, ids);
                }
            }
        }
        if (!ignoreCompId) {
            // 自动筛选公司/租户ID
            // 继承自CompEntity的
            if (CompEntity.class.isAssignableFrom(entityClass)) {
                wherePredicate.and().eq(CompEntity.Fields.compId, AuthSupport.getCompIdNotNull());
            } else {
                // 没有继承自CompEntity但是字段上有@CompId注解的
                var compIdField = getCompIdField(entityClass);
                if (compIdField != null) {
                    var fieldName = permissionMeta(entityClass).compFieldName();
                    wherePredicate.and().eq(fieldName, AuthSupport.getCompIdNotNull());
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void checkResIdByEntity(Object arg, Class<?> entityClass, Object entity) {
        boolean ignoreResId = false;
        // 只处理参数是Map的情况，严格来说应该是Map<EasyQueryConfigType, Object>
        if (arg != null && Map.class.isAssignableFrom(arg.getClass())) {
            var map = (Map<EasyQueryConfigType, Object>) arg;
            ignoreResId = isIgnore(map.get(EasyQueryConfigType.IGNORE_RES), entityClass);
        }
        if (!ignoreResId) {
            // 获取当前账号拥有的资源的列表
            var ids = ResSupport.getResourceIds();
            if (ids != null) {// 等于null表示是超级管理员或者放开了全部权限，不需要进行校验
                // 查找有没有资源ID字段
                Field resField = getResIdField(entityClass);
                if (resField != null) {// 有资源ID字段则进行权限校验
                    // 读取资源ID的值
                    Long resId = (Long) BeanUtils.getFieldValue(entity, resField.getName());
                    if (resId == null) {
                        throw new ArgumentException("资源ID不能为空");
                    }
                    // 资源列表不包含当前的资源ID则抛出权限异常
                    if (!ids.contains(resId)) {
                        throw new PermissionException("当前用户无操作资源ID[" + resId + "]的权限");
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private boolean isIgnore(Object config, Class<?> entityClass) {
        if (config instanceof List) {
            return ((List<Class<?>>) config).contains(entityClass);
        } else if (config instanceof Boolean) {
            return (Boolean) config;
        } else {
            if (config != null) {
                throw new IllegalArgumentException("EasyQueryConfigType配置的值的类型必须为Boolean或List<Class<?>>");
            }
        }
        return false;
    }

    /**
     * 获取实体权限字段元数据（按类缓存：资源/租户字段与解析后的列名，构建一次后拦截路径无反射扫描）
     *
     * @param entityClass 实体类型
     * @return 权限字段元数据
     */
    private static PermissionMeta permissionMeta(Class<?> entityClass) {
        return permissionMetas.computeIfAbsent(entityClass, k -> {
            var allFields = BeanUtils.getAllFields(k);
            var resField = allFields.stream()
                    .filter(i -> i.isAnnotationPresent(ResId.class))
                    .findFirst().orElse(null);
            var compField = allFields.stream()
                    .filter(i -> i.isAnnotationPresent(CompId.class))
                    .findFirst().orElse(null);
            return new PermissionMeta(resField, columnName(resField), compField, columnName(compField));
        });
    }

    /**
     * 解析字段的列名：@Column 别名优先，否则使用字段名
     *
     * @param field 字段，可为 null
     * @return 列名；字段为 null 时返回 null
     */
    @Nullable
    private static String columnName(@Nullable Field field) {
        if (field == null) {
            return null;
        }
        var anno = field.getAnnotation(Column.class);
        return anno != null && StringUtils.isNotEmpty(anno.value()) ? anno.value() : field.getName();
    }

    /**
     * 根据类型获取其资源ID字段（通过字段名或注解判断）
     *
     * @param entityClass 类型
     * @return 资源ID字段，若没有，则为null
     */
    @Nullable
    private Field getResIdField(Class<?> entityClass) {
        // 获取该类的所有字段
        var field = permissionMeta(entityClass).resField();
        // 资源ID字段必须是Long类型
        if (field != null && !field.getType().equals(Long.class)) {
            throw new IllegalArgumentException("资源ID字段必须是Long类型(包装类)");
        }
        return field;
    }

    @Nullable
    private Field getCompIdField(Class<?> entityClass) {
        // 获取该类的所有字段
        var field = permissionMeta(entityClass).compField();
        // CompId字段必须是Long类型
        if (field != null && !field.getType().equals(Long.class)) {
            throw new IllegalArgumentException("CompId字段必须是Long类型(包装类)");
        }
        return field;
    }

    /**
     * 如果实体继承自CompEntity，则自动赋值线程变量中的公司ID
     *
     * @param entityClass 实体类型
     * @param entity      实体对象
     */
    private void setCompId(Class<?> entityClass, Object entity) {
        // 如果实体类是CompEntity的子类，则给其赋值线程变量中的公司ID
        if (CompEntity.class.isAssignableFrom(entityClass)) {
            var compEntity = (CompEntity) entity;
            if (compEntity.getCompId() == null) {
                compEntity.setCompId(AuthSupport.getCompIdNotNull());
            }
        } else {
            var compIdField = getCompIdField(entityClass);
            if (compIdField != null) {
                BeanUtils.setFiledValue(entity, compIdField.getName(), AuthSupport.getCompIdNotNull());
            }
        }
    }

    /**
     * 实体权限字段元数据
     *
     * @param resField      资源ID字段（@ResId，未标注为 null）
     * @param resFieldName  资源ID字段的列名（@Column 别名优先）
     * @param compField     租户ID字段（@CompId，未标注为 null）
     * @param compFieldName 租户ID字段的列名（@Column 别名优先）
     */
    private record PermissionMeta(@Nullable Field resField, @Nullable String resFieldName,
                                  @Nullable Field compField, @Nullable String compFieldName) {
    }
}
