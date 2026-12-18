package com.openloom.core.domain.user.converter;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dict.DictItemLookup;
import com.openloom.core.domain.dict.SysDictItemDTO;
import com.openloom.core.excel.converter.ExcelConverter;
import com.openloom.core.excel.model.ExcelCell;
import com.openloom.core.excel.ExcelUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;

import java.lang.reflect.Field;
import java.util.List;

/**
 * 人员类型（字典 user_person_type）与单元格文本互转。
 * <p>读入先按字典项中文名匹配、再按字典值匹配，均未命中时抛业务异常并提示可选值；
 * 写出时字典值转中文名，字典缺失时原样输出。字典运行时从容器获取，禁止静态初始化。</p>
 */
@XSlf4j
public class UserPersonTypeExcelConverter implements ExcelConverter<String> {
    /**
     * 人员类型字典编码
     */
    private static final String DICT_CODE = "user_person_type";

    /**
     * 单元格文本转人员类型字典值。
     *
     * @param cell  单元格
     * @param field 目标字段
     * @return 字典值（空单元格返回 null）
     */
    @Override
    public String read(ExcelCell cell, Field field) {
        var text = cell.getStringValue();
        if (StringUtils.isEmpty(text)) {
            return null;
        }
        final var value = text.trim();
        var items = getItemsQuietly();
        if (items.isEmpty()) {
            throw new ArgumentException(StringUtils.format("人员类型字典[{}]不存在或未初始化", DICT_CODE));
        }
        var item = items.stream()
                .filter(i -> value.equals(i.getName()) || value.equals(i.getValue()))
                .findFirst().orElse(null);
        if (item == null) {
            var message = StringUtils.format("人员类型[{}]不存在，可选值：{}", value, optionText(items));
            if (ExcelUtils.getSseEmitter().isBound()) {
                ExcelUtils.sendSseMsg(message, ExcelUtils.SseMsgType.ERROR);
            }
            log.error(message);
            throw new ArgumentException(message);
        }
        return item.getValue();
    }

    /**
     * 人员类型字典值转单元格文本。
     *
     * @param value 字典值（可能为 null）
     * @param field 源字段
     * @return 中文名，字典缺失时原样输出
     */
    @Override
    public Object write(String value, Field field) {
        if (StringUtils.isEmpty(value)) {
            return "";
        }
        return getItemsQuietly().stream()
                .filter(i -> value.equals(i.getValue()))
                .map(SysDictItemDTO::getName)
                .filter(name -> !StringUtils.isEmpty(name))
                .findFirst().orElse(value);
    }

    /**
     * 查询人员类型字典项，字典缺失时返回空列表。
     *
     * @return 字典项列表
     */
    private List<SysDictItemDTO> getItemsQuietly() {
        var items = Solon.context().getBean(DictItemLookup.class).getItemList(DICT_CODE);
        return items == null ? List.of() : items;
    }

    /**
     * 拼接可选值提示。
     *
     * @param items 字典项列表
     * @return 可选值文本
     */
    private String optionText(List<SysDictItemDTO> items) {
        return String.join("、", items.stream()
                .filter(i -> !Boolean.FALSE.equals(i.getEnable()))
                .map(SysDictItemDTO::getName)
                .toList());
    }
}
