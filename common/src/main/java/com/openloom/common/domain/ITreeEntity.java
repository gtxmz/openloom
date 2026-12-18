package com.openloom.common.domain;

public interface ITreeEntity {
    Long getId();

    void setId(Long id);

    /**
     * 名称
     */
    String getName();

    void setName(String name);

    /**
     * 上级ID
     */
    Long getParentId();

    void setParentId(Long parentId);

    /**
     * 排序
     */
    Integer getSort();

    void setSort(Integer sort);

    /**
     * 祖级列表
     */
    String getAncestors();

    void setAncestors(String ancestors);

    Boolean getEnable();

    void setEnable(Boolean enable);

    /**
     * 业务编码（部门、岗位等有编码的树实体覆盖该默认实现；无编码的树实体返回null）
     *
     * @return 业务编码
     */
    default String getCode() {
        return null;
    }
}
