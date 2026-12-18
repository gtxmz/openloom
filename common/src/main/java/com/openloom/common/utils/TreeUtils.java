package com.openloom.common.utils;

import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import com.openloom.common.domain.ITreeEntity;
import com.openloom.common.domain.Tree;
import com.openloom.common.exception.ArgumentException;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;

/**
 * 建立树形结构工具类
 */
@XSlf4j
public class TreeUtils {
    /**
     * 获取所有父元素的ID
     *
     * @param all  所有的树形结构元素
     * @param item 要获取父元素ID列表的元素
     * @return 父元素ID组成的列表
     */
    @NonNull
    public static <T extends ITreeEntity> List<Long> getParentIds(@NonNull List<? extends ITreeEntity> all,@NonNull T item) {
        //带已访问id集合的重载，防止数据存在环时无限递归
        return getParentIds(all, item, new HashSet<>());
    }

    @NonNull
    private static <T extends ITreeEntity> List<Long> getParentIds(@NonNull List<? extends ITreeEntity> all, @NonNull T item, @NonNull Collection<Long> visited) {
        var parentIds = new ArrayList<Long>();
        if (item.getParentId() != null) {
            //遇到已访问过的id说明存在环，立即终止递归
            if (visited.contains(item.getParentId())) {
                return parentIds;
            }
            visited.add(item.getParentId());
            var parent = all.stream().filter(i -> Objects.equals(i.getId(), item.getParentId())).findFirst().orElse(null);
            if (parent != null) {
                parentIds.add(parent.getId());
                parentIds.addAll(0, getParentIds(all, parent, visited));
            }
        }
        return parentIds;
    }

    /**
     * 将ITreeEntity类型的数组构建成Tree数组
     */
    @NonNull
    public static List<Tree> buildToTree(@Nullable List<? extends ITreeEntity> list) {
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        var result = new ArrayList<Tree>();
        list.forEach(i -> {
            Tree tree = new Tree();
            tree.setId(i.getId());
            tree.setName(i.getName());
            tree.setCode(i.getCode());
            tree.setParent(i.getParentId());
            tree.setDisabled(!Boolean.TRUE.equals(i.getEnable()));
            result.add(tree);
        });
        build(result);
        return result;
    }

    /**
     * 将一维的Tree数组构建成树形结构
     * 需要在数据结构字段中分别对应添加TreeId，TreeParentId，TreeChildrenList三个注解，若同一个注解标记了多个字段，则只有一个会生效
     * 其中TreeChildrenList注解要求必须是集合
     *
     * @param trees 一维的Tree数组
     */
    @SuppressWarnings("unchecked")
    public static <T> void build(@Nullable List<T> trees) {
        if (trees == null || trees.isEmpty()) {
            return;
        }
        var fields = BeanUtils.getAllFields(trees.getFirst());
        Field idField = filterByAnno(TreeId.class, fields);
        Field parentIdField = filterByAnno(TreeParentId.class, fields);
        Field childrenField = filterByAnno(TreeChildrenList.class, fields);
        if (!Collection.class.isAssignableFrom(childrenField.getType())) {
            throw new ArgumentException("TreeChildrenList注解的字段不是Collection");
        }
        //已挂载到父节点children中的子节点实例（按对象引用记录，避免重复id误删）
        var mountedChildren = Collections.newSetFromMap(new IdentityHashMap<T, Boolean>());
        trees.forEach(i -> {
            if (i != null) {
                try {
                    //当前tree节点的父对象id
                    var parentId = parentIdField.get(i);
                    if (parentId != null) {
                        //当前tree节点的父对象id不为空则遍历trees查找到父对象并将当前的tree添加到父对象的children字段数组中
                        trees.stream().filter(t -> {
                            try {
                                return Objects.equals(idField.get(t), parentId);
                            } catch (IllegalAccessException e) {
                                log.warn("读取TreeId字段失败：{}", e.getMessage());
                            }
                            return false;
                        }).findFirst().ifPresent(parent -> {
                            try {
                                //children字段如果是null要设置为空数组
                                if (childrenField.get(parent) == null) {
                                    childrenField.set(parent, new ArrayList<>());
                                }
                                //前面已经校验过类型了，此处直接类型转换
                                ((Collection<T>) childrenField.get(parent)).add(i);
                                //已被添加到父对象的字段中，后续要从当前数组删除（按对象引用记录）
                                mountedChildren.add(i);
                            } catch (Throwable e) {
                                log.warn("挂载子节点到父节点children失败：{}", e.getMessage());
                            }
                        });
                    }
                } catch (Throwable e) {
                    log.warn("构建树形结构时处理节点失败：{}", e.getMessage());
                }
            }
        });
        //倒序遍历删除（按对象引用匹配，避免重复id导致误删）
        for (int i = trees.size() - 1; i >= 0; i--) {
            if (mountedChildren.contains(trees.get(i))) {
                trees.remove(i);
            }
        }
    }

    private static Field filterByAnno(@NonNull Class<? extends Annotation> annoClass,@NonNull List<Field> fields) {
        Field field = fields.stream().filter(f -> f.isAnnotationPresent(annoClass)).findFirst().orElse(null);
        if (field == null) {
            throw new ArgumentException("树列表中的对象未找到含" + annoClass.getSimpleName() + "注解的字段");
        }
        //设置成可访问（可能是private字段）
        field.setAccessible(true);
        return field;
    }
}
