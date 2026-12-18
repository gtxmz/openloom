package com.openloom.core.domain.dict;

import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * 字典项只读查询：供 domain 层在不依赖 service 的前提下获取字典数据。
 */
public interface DictItemLookup {
    /**
     * 根据字典编码查询字典项列表。
     *
     * @param code 字典编码（精确匹配）
     * @return 字典项列表
     */
    @NonNull
    List<SysDictItemDTO> getItemList(String code);
}
