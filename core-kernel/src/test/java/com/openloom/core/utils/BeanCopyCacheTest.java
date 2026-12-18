package com.openloom.core.utils;

import com.openloom.common.annotation.BeanCopyIgnore;
import com.openloom.common.utils.BeanUtils;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@link BeanUtils#copyProperties} 精确名称缓存路径与忽略大小写原路径的语义钉子：
 * 继承字段、null 跳过、@BeanCopyIgnore、类型转换、同类型克隆、忽略字段集合与首个同名字段口径。
 * <p>缓存只改变字段查找方式，不改变复制结果；本测试按改造前的可观察行为断言。</p>
 */
class BeanCopyCacheTest {

    /**
     * 源类父级：验证继承链字段参与复制
     */
    static class BaseSource {
        private String inherited = "base";
    }

    /**
     * 源类：覆盖类型转换、忽略标记与 null 字段
     */
    static class Source extends BaseSource {
        private String name = "openloom";
        private Integer number = 7;
        private String decimal = "12.5";
        private String flag = "1";
        private String level = "HIGH";
        private String bigInteger = "123";
        private String skipped = "skip-me";
        @BeanCopyIgnore
        private String hidden = "hidden";
        private String empty = null;
        private List<String> items = new ArrayList<>(List.of("a"));
        private String userName = "caseSensitive";
    }

    /**
     * 目标类：字段名与源类一致，类型按可转换口径声明
     */
    static class Target {
        private String name;
        private String number;
        private BigDecimal decimal;
        private Boolean flag;
        private Level level;
        private BigInteger bigInteger;
        private String skipped;
        private String hidden;
        private String empty = "keep";
        private String inherited;
        private List<String> items;
        private String username;
    }

    /**
     * 枚举目标类型
     */
    enum Level {
        LOW, HIGH
    }

    /**
     * 精确名称路径：继承字段、类型转换、null 跳过、@BeanCopyIgnore 与同类型克隆均保持原口径
     */
    @Test
    void copyPropertiesKeepsConversionAndIgnoreSemantics() {
        var source = new Source();
        var target = new Target();
        BeanUtils.copyProperties(source, target);
        assertEquals("openloom", target.name);
        assertEquals("7", target.number);
        assertEquals(new BigDecimal("12.5"), target.decimal);
        assertEquals(Boolean.TRUE, target.flag);
        assertEquals(Level.HIGH, target.level);
        assertEquals(new BigInteger("123"), target.bigInteger);
        assertEquals("skip-me", target.skipped);
        assertNull(target.hidden, "源字段标注 @BeanCopyIgnore 时不复制");
        assertEquals("keep", target.empty, "源字段为 null 时保留目标原值");
        assertEquals("base", target.inherited, "继承链字段应参与复制");
        assertEquals(List.of("a"), target.items);
        assertNotSame(source.items, target.items, "同类型集合应克隆后赋值");
        assertNull(target.username, "精确名称路径不忽略大小写");
    }

    /**
     * 忽略字段集合按名称精确排除
     */
    @Test
    void copyPropertiesSkipsConfiguredNames() {
        var target = new Target();
        BeanUtils.copyProperties(new Source(), target, "name", "skipped", "");
        assertNull(target.name);
        assertNull(target.skipped);
        assertEquals("7", target.number);
    }

    /**
     * ignoreCase 路径保持原线性扫描：忽略大小写匹配首个字段
     */
    @Test
    void copyPropertiesIgnoreCaseMatchesByName() {
        var target = new Target();
        BeanUtils.copyProperties(new Source(), target, true);
        assertEquals("caseSensitive", target.username);
    }

    /**
     * 无同名字段时不复制且不抛异常
     */
    @Test
    void copyPropertiesToleratesDisjointFields() {
        var source = new Source();
        var target = new Object();
        BeanUtils.copyProperties(source, target);
        assertSame(target.getClass(), Object.class);
    }
}
