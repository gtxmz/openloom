package com.openloom.core.kernel.common;

import lombok.Data;

import java.util.List;

/**
 * 版本列表返回结构，T 为版本行类型
 */
@Data
public class VersionListDTO<T> {
    /**
     * 当前生效版本号（0=从未发布/无版本）
     */
    private Integer currentVersion;
    /**
     * 最新版本号（展示口径：max(当前生效版本, 版本表现存最大版本)）
     */
    private Integer latestVersion;
    /**
     * 版本行列表
     */
    private List<T> list;
    /**
     * 总行数
     */
    private Long total;
    /**
     * 页码
     */
    private Long pageNum;
    /**
     * 每页条数
     */
    private Long pageSize;
}
