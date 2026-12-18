package com.openloom.core.service;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.delete.EntityDeletable;
import com.easy.query.api.proxy.entity.delete.ExpressionDeletable;
import com.easy.query.api.proxy.entity.insert.EntityInsertable;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.easy.query.api.proxy.entity.update.EntityUpdatable;
import com.easy.query.api.proxy.entity.update.ExpressionUpdatable;
import com.easy.query.core.expression.lambda.SQLActionExpression1;
import com.easy.query.core.proxy.ProxyEntity;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.domain.ITreeEntity;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.lambda.Property;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.TreeUtils;
import com.openloom.core.kernel.base.TreeEntity;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.data.tran.TranListener;
import org.noear.solon.data.tran.TranUtils;

import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;

@XSlf4j
public abstract class BaseService<T extends ProxyEntityAvailable<T, TProxy>, TProxy extends ProxyEntity<TProxy, T>> {
    protected Class<T> type;
    protected EasyEntityQuery db;
    // 树结构最大深度
    protected int MAX_TREE_LEVEL = 10;

    @SuppressWarnings("unchecked")
    protected BaseService() {
        //获取泛型的类型,getClass()获取的是BaseService的子类
        var clazz1 = (Class<?>) getClass();
        Class<?> clazz2 = null;//循环结束后储存的是BaseService的直接子类
        //循环遍历BaseService子类的父类直至该父类为BaseService
        while (!clazz1.isAssignableFrom(BaseService.class)) {
            clazz2 = clazz1;
            clazz1 = clazz1.getSuperclass();
        }
        AssertUtils.notNull(clazz2, "无法获取泛型参数");
        type = (Class<T>) ((ParameterizedType) clazz2.getGenericSuperclass()).getActualTypeArguments()[0];
        //获取默认数据源（以DataSource.class类型注册的Bean）对应的EasyEntityQuery对象
        DbUtils.getEasyEntityQueryAsync(db -> this.db = db);
    }

    protected EntityQueryable<TProxy, T> query() {
        return db.queryable(type);
    }

    protected EntityQueryable<TProxy, T> query(SQLActionExpression1<TProxy> whereExpression) {
        return query().where(whereExpression);
    }

    @Nullable
    protected T queryById(Object id) {
        // id为null时，直接返回null，如果不返回交给ORM的话生成的SQL是 "id" = ?，而不是"id" is null，所以肯定查不到数据，不如直接返回null，减少一次查询
        if (id == null) {
            return null;
        }
        return query().whereById(id).firstOrNull();
    }

    @Nullable
    protected <T2> T2 queryById(Object id, Class<T2> clazz) {
        // id为null时，直接返回null，减少一次查询
        return id == null ? null : query().whereById(id).select(clazz).firstOrNull();
    }

    @NonNull
    protected List<T> queryByIds(Collection<?> ids) {
        return ListUtils.isEmpty(ids) ? List.of() : query().whereByIds(ids).toList();
    }

    @NonNull
    protected <T2> List<T2> queryByIds(Collection<?> ids, Class<T2> clazz) {
        return ListUtils.isEmpty(ids) ? List.of() : query().whereByIds(ids).select(clazz).toList();
    }

    @NonNull
    protected List<T> queryList() {
        return query().toList();
    }

    @NonNull
    protected <T2> List<T2> queryList(Class<T2> clazz) {
        return query().select(clazz).toList();
    }

    @NonNull
    protected ExpressionUpdatable<TProxy, T> updatable() {
        return db.updatable(type);
    }

    @NonNull
    protected ExpressionUpdatable<TProxy, T> updatable(SQLActionExpression1<TProxy> whereExpression) {
        return db.updatable(type).where(whereExpression);
    }

    @NonNull
    protected EntityUpdatable<TProxy, T> updatable(T t) {
        AssertUtils.notNull(t, "要更新的实体对象不能为null");
        return db.updatable(t);
    }

    @NonNull
    protected EntityUpdatable<TProxy, T> updatable(Collection<T> list) {
        AssertUtils.notNull(list, "要更新的实体对象集合不能为空");
        return db.updatable(list);
    }

    protected long update(T t) {
        AssertUtils.notNull(t, "要更新的实体对象不能为空");
        return db.updatable(t).executeRows();
    }

    protected long batchUpdate(Collection<T> list) {
        AssertUtils.notNull(list, "要更新的实体对象集合不能为null");
        return list.isEmpty() ? 0 : db.updatable(list).batch().executeRows();
    }

    @NonNull
    protected EntityInsertable<TProxy, T> insertable(T t) {
        AssertUtils.notNull(t, "要新增的实体对象不能为null");
        return db.insertable(t);
    }

    @NonNull
    protected EntityInsertable<TProxy, T> insertable(Collection<T> list) {
        AssertUtils.notNull(list, "要新增的实体对象集合不能为null");
        return db.insertable(list);
    }

    protected long insert(T t) {
        AssertUtils.notNull(t, "要新增的实体对象不能为空");
        return db.insertable(t).executeRows();
    }

    /**
     * 种子专用批量插入：保留种子行自带审计字段（IGNORE_AUDIT），按 500 条分批；仅插入不做业务校验
     *
     * @param rows 待插入的实体行
     * @return 插入影响行数
     */
    protected long insertSeed(Collection<?> rows) {
        return SeedImportSupport.insertBatch(db, rows);
    }

    protected long batchInsert(Collection<T> list) {
        return db.insertable(list).batch().executeRows();
    }

    @NonNull
    protected ExpressionDeletable<TProxy, T> deletable() {
        return db.deletable(type);
    }

    @NonNull
    protected EntityDeletable<TProxy, T> deletable(T t) {
        return db.deletable(t);
    }

    @NonNull
    protected EntityDeletable<TProxy, T> deletable(Collection<T> list) {
        return db.deletable(list);
    }

    protected long delete(T t) {
        return db.deletable(t).executeRows();
    }

    protected long delete(SQLActionExpression1<TProxy> whereExpression) {
        return db.deletable(type).where(whereExpression).executeRows();
    }

    protected long batchDelete(Collection<T> list) {
        return db.deletable(list).batch().executeRows();
    }

    protected long deleteById(Object id) {
        return db.deletable(type).whereById(id).executeRows();
    }

    protected long deleteByIds(Collection<?> ids) {
        return db.deletable(type).whereByIds(ids).executeRows();
    }

    /**
     * 在事务提交后执行action（Solon的TranListener钩子：TranUtils.listen注册的监听器在物理提交后同步回调，
     * 仍在原线程、上下文仍在；回滚不触发；不在事务中则立即执行）
     * 用于"必须等数据落库后才能做"的后续动作（如触发异步编码任务）：事务内触发会让异步线程读不到未提交数据
     *
     * @param action 提交后执行的动作
     */
    protected void afterTranCommit(Runnable action) {
        if (inTransaction()) {
            registerCommitListener(() -> runQuietly(action));
        } else {
            runQuietly(action);
        }
    }

    /**
     * 当前是否处于事务中（抽成方法便于单测覆盖提交后发布的两种分支）
     *
     * @return 在事务中返回 true
     */
    protected boolean inTransaction() {
        return TranUtils.inTrans();
    }

    /**
     * 注册事务提交后的同步回调（回滚不触发；抽成方法便于单测验证延迟执行）
     *
     * @param action 提交后执行的动作
     */
    protected void registerCommitListener(Runnable action) {
        TranUtils.listen(new TranListener() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /**
     * 静默执行动作：失败仅记日志，不影响业务主流程
     *
     * @param action 要执行的动作
     */
    private void runQuietly(Runnable action) {
        try {
            action.run();
        } catch (Throwable e) {
            log.warn("事务提交后动作执行失败（不影响业务主流程）", e);
        }
    }

    /**
     * 设置祖籍列表
     * 适用于没有全量数据的情况，会自动从数据库加载全量数据
     * 若全量数据较大，请使用setAncestors(T t, GetChildrenFunc<T> getChildrenFunc)这个重载
     * 使用GetChildrenFunc<T>而不是通过传个useDb这样的bool类型参数是因为查数据库时的where条件不好通过泛型来写，必须明确了具体的类型才能写
     *
     * @param t 要设置的对象
     */
    protected void setAncestors(T t) {
        setAncestors(db.queryable(type).toList(), t, null);
    }

    /**
     * 设置祖籍列表
     * 适用于已有全量数据的情况，避免频繁查询数据库
     *
     * @param all 全量数据
     * @param t   要设置的对象
     */
    protected void setAncestors(List<T> all, T t) {
        setAncestors(all, t, null);
    }

    /**
     * 设置祖籍列表
     * 适用于数据库全量数据较大的情况，不会全量加载数据，但是会产生多次的数据库查询
     *
     * @param t    要设置的对象
     * @param func 获取子级数据的方法（包含子级的子级）
     */
    protected void setAncestors(T t, Function<Long, List<T>> func) {
        setAncestors(null, t, func);
    }

    /**
     * 根据get方法获取其属性名称
     *
     * @param property get方法
     * @return 属性名称
     */
    @Nullable
    protected <K> String getPropName(Property<K, ?> property) {
        return BeanUtils.getPropName(property);
    }

    /**
     * 设置祖籍列表
     * 格式约定：首尾均带英文逗号，如",0,1,5,"，便于通过like(",id,")精确分段匹配；顶级节点（无上级）保持null
     *
     * @param all  全量数据（用于查找上级）
     * @param t    要设置的对象
     * @param func 获取子级数据的方法（包含子级的子级）
     */
    @SuppressWarnings("unchecked")
    private void setAncestors(List<T> all, T t, Function<Long, List<T>> func) {
        AssertUtils.notNull(t, "实体对象不能为null");
        AssertUtils.isTrue(all != null || func != null, "全量数据与获取子级数据的方法不能同时为null");
        ITreeEntity entity;
        if (t instanceof ITreeEntity) {
            entity = (ITreeEntity) t;
        } else {
            throw new ArgumentException("[" + t.getClass().getName() + "]不是ITreeEntity类型");
        }
        AssertUtils.notNull(entity.getId(), "实体对象的id不能为null");
        if (entity.getParentId() != null) {
            var parentIds = all != null ? TreeUtils.getParentIds((List<? extends ITreeEntity>) all, entity) : getParentIds(entity);
            AssertUtils.isTrue(parentIds.size() <= MAX_TREE_LEVEL, "[" + entity.getName() + "]的层级过高，最多" + MAX_TREE_LEVEL + "层");
            if (!parentIds.isEmpty()) {
                var parentIdStrList = parentIds.stream().map(Object::toString).toList();
                //祖籍串首尾均带英文逗号，如",0,1,5,"，便于通过like(",id,")精确分段匹配
                entity.setAncestors("," + String.join(",", parentIdStrList) + ",");
            }
        } else {
            entity.setAncestors(null);
        }
        db.updatable(t).executeRows();
        List<T> list;
        if (all != null) {
            list = getChildren(all, t);
        } else {
            list = func.apply(((ITreeEntity) t).getId());
        }
        if (ListUtils.isNotEmpty(list)) {
            list.forEach(item -> setAncestors(all, item, func));
            batchUpdate(list);
        }
    }

    /**
     * 获取父级id列表
     *
     * @param t 实体对象
     * @return 父级id列表
     */
    @NonNull
    private List<Long> getParentIds(ITreeEntity t) {
        var parentIds = new ArrayList<Long>();
        if (t.getParentId() != null) {
            var parent = query().whereById(t.getParentId()).select(TreeEntity.class).firstOrNull();
            if (parent != null) {
                parentIds.add(parent.getId());
                parentIds.addAll(0, getParentIds(parent));
            }
        }
        return parentIds;
    }

    @NonNull
    private List<T> getChildren(List<T> all, T t) {
        if (!(t instanceof ITreeEntity)) {
            throw new ArgumentException("[" + t.getClass().getName() + "]不是ITreeEntity类型");
        }
        if (all == null) {
            throw new ArgumentException("全量数据不能为null");
        }
        List<T> result = new ArrayList<>();
        result.addAll(all.stream().filter(i -> ((ITreeEntity) t).getId().equals(((ITreeEntity) i).getParentId()))
                .peek(i -> result.addAll(getChildren(all, i))).toList());
        return result;
    }
}
