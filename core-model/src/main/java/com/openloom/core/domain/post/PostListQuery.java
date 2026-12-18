package com.openloom.core.domain.post;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 岗位管理页面前端提交的查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class PostListQuery extends SortPageInfo {
    private Long postId;
    private String code;
    private String name;
    private PostType type;
    private Boolean enable;
}
