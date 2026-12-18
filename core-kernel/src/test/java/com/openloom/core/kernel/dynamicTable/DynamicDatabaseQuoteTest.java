package com.openloom.core.kernel.dynamicTable;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 标识符引用：按方言选择定界符，并把标识符内部的定界符加倍转义
 */
class DynamicDatabaseQuoteTest {

    /**
     * 各方言的定界符与内部定界符转义
     */
    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void quoteUsesDialectDelimiterAndEscapesItself(DynamicDatabase dialect) {
        var expected = switch (dialect) {
            case MYSQL, CLICKHOUSE, TDENGINE -> "`a``b`";
            case SQLSERVER -> "[a]]b]";
            default -> "\"a\"\"b\"";
        };

        assertEquals(expected, dialect.quote("a" + middleChar(dialect) + "b"), dialect + " 的引用转义不一致");
    }

    /**
     * 各方言用于验证转义的内部定界符
     *
     * @param dialect 方言
     * @return 该方言的定界符字符
     */
    private static char middleChar(DynamicDatabase dialect) {
        return switch (dialect) {
            case MYSQL, CLICKHOUSE, TDENGINE -> '`';
            case SQLSERVER -> ']';
            default -> '"';
        };
    }
}
