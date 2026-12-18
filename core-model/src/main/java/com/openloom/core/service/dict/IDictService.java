package com.openloom.core.service.dict;

import com.openloom.core.domain.dict.DictItemLookup;
import com.openloom.core.domain.dict.SysDictDTO;
import com.openloom.core.domain.dict.SysDictItemDTO;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 数据字典服务
 */
public interface IDictService extends DictItemLookup {
    void addOrUpdate(SysDictDTO dto);

    void delete(Long id);

    @Nullable
    SysDictDTO getById(Long id);

    /**
     * 根据编码查询数据字典
     *
     * @param code 编码（精确匹配）
     * @return 数据字典
     */
    @Nullable
    SysDictDTO getByCode(String code);

    @NonNull
    List<SysDictDTO> getAll();

    @NonNull
    List<SysDictDTO> getList(SysDictDTO dto);

    void addOrUpdateItem(SysDictItemDTO dto);

    void deleteItem(Long itemId);

    @Nullable
    SysDictItemDTO getItemById(Long itemId);

    @NonNull
    List<SysDictItemDTO> getItemList(Long dictId);

    /**
     * 根据编码查询数据字典的枚举值列表
     * @param code 编码（精确匹配）
     * @return 数据字典的枚举值列表
     */
    @NonNull
    List<SysDictItemDTO> getItemList(String code);
}
