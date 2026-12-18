package com.openloom.common.domain;

import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import lombok.Data;
import com.openloom.common.annotation.JsonField;

import java.util.List;

/**
 * 前端需要的通用树形结构
 */
@Data
public class Tree {
    @TreeId //数据的ID字段
    private Long id;
    private String name;
    /**
     * 业务编码（部门、岗位等有编码的树使用；无编码的树为null）
     */
    private String code;
    private Boolean disabled;
    @TreeChildrenList //子对象列表，必须是List，List中的类型应该与当前类型一致
    private List<Tree> children;
    @JsonField(encode = false)//该字段不给前端
    @TreeParentId //父对象的ID
    private Long parent;
}
