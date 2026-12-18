package com.openloom.core.utils;

import com.openloom.common.domain.CodeEnum;
import com.openloom.common.utils.EnumTools;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link EnumTools} 枚举常量缓存的语义钉子：忽略大小写按声明顺序取首个匹配，
 * 编码匹配跳过无编码常量，空值与无匹配返回 null。
 */
class EnumToolsCacheTest {

    /**
     * 测试枚举：LOW 与 HIGH 有编码，NO_CODE 无编码（验证编码遍历跳过）
     */
    enum Level implements CodeEnum<Integer> {
        LOW(1),
        HIGH(2),
        NO_CODE(null);

        private final Integer code;

        Level(Integer code) {
            this.code = code;
        }

        @Override
        public Integer getCode() {
            return code;
        }
    }

    /**
     * 忽略大小写匹配并去除首尾空白
     */
    @Test
    void valueOfIgnoreCaseMatchesTrimmedName() {
        assertEquals(Level.HIGH, EnumTools.valueOfIgnoreCase(Level.class, " high "));
        assertEquals(Level.LOW, EnumTools.valueOfIgnoreCase(Level.class, "low"));
    }

    /**
     * 空值与无匹配返回 null
     */
    @Test
    void valueOfIgnoreCaseReturnsNullForBlankOrUnknown() {
        assertNull(EnumTools.valueOfIgnoreCase(Level.class, null));
        assertNull(EnumTools.valueOfIgnoreCase(Level.class, "  "));
        assertNull(EnumTools.valueOfIgnoreCase(Level.class, "missing"));
    }

    /**
     * 编码匹配：按声明顺序命中，无编码常量被跳过，无匹配返回 null
     */
    @Test
    void codeToEnumMatchesCode() {
        assertEquals(Level.LOW, EnumTools.codeToEnum(1, Level.class));
        assertEquals(Level.HIGH, EnumTools.codeToEnum(2, Level.class));
        assertNull(EnumTools.codeToEnum(3, Level.class));
        assertNull(EnumTools.codeToEnum(null, Level.class));
        assertNull(EnumTools.codeToEnum(1, null));
    }
}
