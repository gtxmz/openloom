package com.openloom.core.excel.converter;

import com.openloom.common.exception.UnknownEnumValueException;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.excel.model.ExcelCell;
import com.openloom.core.excel.ExcelUtils;
import lombok.extern.slf4j.XSlf4j;

import java.lang.reflect.Field;

/**
 * 枚举与字符串互转。
 * <p>读入按 {@link Enum#valueOf} 严格区分大小写，失败抛 {@link UnknownEnumValueException}；
 * 处于流式（SSE）导入上下文时额外推送一条错误消息，便于用户定位非法值。</p>
 */
@XSlf4j
public class ExcelEnumConverter implements ExcelConverter<Enum<?>> {
    /**
     * 单元格文本转枚举。
     *
     * @param cell  单元格
     * @param field 目标字段
     * @return 枚举值（空单元格返回 null）
     */
    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Enum<?> read(ExcelCell cell, Field field) {
        var text = cell.getStringValue();
        if (StringUtils.isEmpty(text)) {
            return null;
        }
        try {
            return Enum.valueOf((Class<? extends Enum>) field.getType().asSubclass(Enum.class), text);
        } catch (Throwable e) {
            var exception = new UnknownEnumValueException(text);
            if (ExcelUtils.getSseEmitter().isBound()) {
                ExcelUtils.sendSseMsg(StringUtils.format("将字符串[{}]转换为枚举类型[{}]失败", text,
                        field.getType().getSimpleName()), ExcelUtils.SseMsgType.ERROR);
            }
            log.error("枚举转换异常", exception);
            throw exception;
        }
    }

    /**
     * 枚举转单元格文本。
     *
     * @param value 枚举值（可能为 null）
     * @param field 源字段
     * @return 文本
     */
    @Override
    public Object write(Enum<?> value, Field field) {
        return value == null ? "" : value.toString();
    }
}
