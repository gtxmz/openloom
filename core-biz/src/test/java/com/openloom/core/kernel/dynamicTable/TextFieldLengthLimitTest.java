package com.openloom.core.kernel.dynamicTable;

import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.service.impl.bizData.FieldEncryptor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文本列声明长度上限（{@link DynamicDatabase#varcharLimit()}）与 DDL 降级口径的一致性钉子
 *
 * <p>上限既是配置期校验依据，也是 {@code columnType} 超长降级的阈值，两者必须同源：
 * 等于上限仍生成本方言 varchar，上限+1 必须降级为长文本；字符语义方言（Oracle/SQLServer 的 nvarchar2/nvarchar）
 * 按字符判定，不得因中文 UTF-8 字节数被误报。</p>
 */
class TextFieldLengthLimitTest {

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void overLimitDropsToLongText(DynamicDatabase dialect) {
        var limit = dialect.varcharLimit();
        if (limit.maxLength() == null) {
            return;
        }
        var atLimit = dialect.columnType(DynamicColumn.of("f", DynamicColumnKind.STRING).length(limit.maxLength()));
        var overLimit = dialect.columnType(
                DynamicColumn.of("f", DynamicColumnKind.STRING).length(limit.maxLength() + 1));
        var longText = dialect.columnType(DynamicColumn.of("f", DynamicColumnKind.LONG_TEXT));

        assertFalse(limit.exceeds(limit.maxLength()), "等于上限不应判超长");
        assertTrue(limit.exceeds(limit.maxLength() + 1), "上限+1 应判超长");
        assertEquals(longText, overLimit, "超长后物理类型应等于长文本类型");
        assertFalse(atLimit.isEmpty(), "上限内的列类型不应为空");
    }

    @Test
    void charSemanticsDialectsJudgeByCharacters() {
        //Oracle/SQLServer 物理列是 nvarchar2/nvarchar（字符语义）：4000 个汉字合法，4001 才超
        for (var dialect : new DynamicDatabase[]{DynamicDatabase.ORACLE, DynamicDatabase.SQLSERVER}) {
            var limit = dialect.varcharLimit();
            assertEquals(LengthUnit.CHAR, limit.unit(), dialect + " 按字符判定");
            assertEquals(4000, limit.maxLength());
            assertFalse(limit.exceeds(4000));
            assertTrue(limit.exceeds(4001));
        }
    }

    @Test
    void byteSemanticsDialectsExposeByteUnit() {
        for (var dialect : new DynamicDatabase[]{DynamicDatabase.DAMENG, DynamicDatabase.DB2, DynamicDatabase.TDENGINE}) {
            assertEquals(LengthUnit.BYTE, dialect.varcharLimit().unit(), dialect + " 按字节判定");
        }
    }

    @Test
    void encryptAmplifiedLengthIsJudgedAgainstLimit() {
        //H2 上限 2048：明文 300 的 AES 密文 1640 合法；明文 500 的密文 2704 超长；TOKEN 342×6=2052 超长
        var h2 = DynamicDatabase.H2.varcharLimit();
        assertFalse(h2.exceeds(FieldEncryptor.columnLength(300, EncryptType.AES)));
        assertTrue(h2.exceeds(FieldEncryptor.columnLength(500, EncryptType.AES)));
        assertTrue(h2.exceeds(FieldEncryptor.columnLength(342, EncryptType.TOKEN)));
        assertFalse(h2.exceeds(FieldEncryptor.columnLength(341, EncryptType.TOKEN)));
    }
}
