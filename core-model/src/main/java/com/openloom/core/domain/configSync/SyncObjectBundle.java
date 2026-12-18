package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单一对象类型的同步数据：主表行 + 该类型全部版本行（版本行随主对象整体搬运，保持版本链与源侧一致）。
 * <p>
 * 行内容为「属性名 → 属性值」的完整快照，含 id、审计字段、逻辑删除标记，
 * 落库时原样写入，不做任何引用改写。
 */
@Data
public class SyncObjectBundle {
    /**
     * 对象类型
     */
    private SyncObjectKind kind;
    /**
     * 主表行（属性名 → 属性值）
     */
    private List<Map<String, Object>> rows;
    /**
     * 版本表行（属性名 → 属性值），无版本管理的对象为空
     */
    private List<Map<String, Object>> versionRows;
    /**
     * 从属对象的对齐范围：本次同步涉及的父对象 ID。
     * <p>
     * 父对象在源侧零从属行时包里不会有任何从属行，靠本集合驱动目标侧清空残余；
     * 独立对象为空集合。
     */
    private Set<Long> ownerIds = new LinkedHashSet<>();
}
