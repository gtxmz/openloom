package com.openloom.core.domain.bizDesign;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 视图引用信号扫描器测试。
 *
 * <p>本类钉住的是<b>召回边界</b>：扫描器只认 {@code modelId}/{@code modelFieldId}/{@code field} 三个键名，
 * 多认一个键就会把无关配置当成引用（管理员不敢删字段），少认一个就漏报（管理员误删有人在用的字段）。
 * 两个方向都是数据破坏级，故对「无关键名不产生信号」与「非字符串值被忽略」都写了显式断言。</p>
 */
class RefSignalScannerTest {

    @Test
    void collectsThreeKeyNamesFromNestedStructure() {
        //嵌套 Map、List of Map、List of List 三种结构都要走到
        var json = """
                {"components":[
                  {"type":"table","modelId":"1001","props":{"columns":[{"field":"amount"},{"field":"qty"}]}},
                  {"type":"form","items":[[{"modelFieldId":"2001","field":"price"}]]}
                ]}""";
        var signals = RefSignalScanner.scanView(json);
        assertEquals(Set.of("1001"), signals.modelIds());
        assertEquals(Set.of("2001"), signals.fieldIds());
        assertEquals(Set.of("amount", "qty", "price"), signals.fieldKeys());
    }

    @Test
    void ignoresNonStringAndEmptyValues() {
        //模型ID在前端是字符串形态；JSON 里出现数字/布尔/null 说明不是设计器写入的绑定值，记进来会造出永不命中的信号
        var json = """
                {"modelId":1001,"modelFieldId":true,"field":null,"other":"x"}""";
        var signals = RefSignalScanner.scanView(json);
        assertTrue(signals.isEmpty(), "非字符串值必须全部忽略");

        var emptyText = RefSignalScanner.scanView("""
                {"modelId":"","modelFieldId":"","field":""}""");
        assertTrue(emptyText.isEmpty(), "空串必须忽略：它会与「未配置」撞出等值命中");
    }

    @Test
    void sameValueAppearingManyTimesYieldsOneSignal() {
        //反向表的唯一键是 (view_id, ref_kind, ref_value)，Set 语义是它能先删后插的前提
        var json = """
                {"a":{"field":"amount"},"b":{"field":"amount"},"c":[{"field":"amount"},{"field":"amount"},{"field":"amount"}]}""";
        var signals = RefSignalScanner.scanView(json);
        assertEquals(1, signals.fieldKeys().size());
        assertEquals(Set.of("amount"), signals.fieldKeys());
    }

    @Test
    void mergesMultipleJsonArguments() {
        //基础视图只有 schema，普通视图另有 overrides，两者必须合并扫描
        var signals = RefSignalScanner.scanView("""
                {"modelId":"1001","field":"amount"}""", """
                {"modelFieldId":"2001","field":"qty"}""");
        assertEquals(Set.of("1001"), signals.modelIds());
        assertEquals(Set.of("2001"), signals.fieldIds());
        assertEquals(Set.of("amount", "qty"), signals.fieldKeys());
    }

    @Test
    void skipsNullOrEmptyJson() {
        assertTrue(RefSignalScanner.scanView().isEmpty());
        assertTrue(RefSignalScanner.scanView((String[]) null).isEmpty());
        assertTrue(RefSignalScanner.scanView(null, "", "{}").isEmpty());
        assertFalse(RefSignalScanner.scanView(null, """
                {"field":"amount"}""").isEmpty());
    }

    @Test
    void dropsValuesLongerThanColumnWidth() {
        var at64 = "f".repeat(SysBizViewRefEntity.MAX_VALUE_LENGTH);
        var over64 = "f".repeat(SysBizViewRefEntity.MAX_VALUE_LENGTH + 1);
        var signals = RefSignalScanner.scanView("{\"field\":\"" + at64 + "\",\"modelId\":\"" + over64 + "\"}");
        assertEquals(Set.of(at64), signals.fieldKeys(), "64字符是列宽上限，必须保留");
        assertTrue(signals.modelIds().isEmpty(), "65字符超出 ref_value 列宽，写入会报错，必须在扫描期丢弃");
    }

    @Test
    void unrelatedKeyNamesProduceNoSignal() {
        //视图侧刻意不扩大召回：这些键名看着像引用，但没有一个由设计器约定承载模型/字段绑定
        var json = """
                {"fields":["amount"],"fieldKey":"amount","modelIds":["1001"],
                 "modelFieldIds":["2001"],"dataModelId":"1001","column":"amount","name":"amount"}""";
        assertTrue(RefSignalScanner.scanView(json).isEmpty(), "无关键名不得产生信号");
    }

    @Test
    void returnedSetsAreImmutable() {
        //扫描结果会被写入反向表并参与查询比对，调用方能改就等于信号可以被悄悄篡改
        var signals = RefSignalScanner.scanView("""
                {"modelId":"1","modelFieldId":"2","field":"3"}""");
        assertThrows(UnsupportedOperationException.class, () -> signals.modelIds().add("9"));
        assertThrows(UnsupportedOperationException.class, () -> signals.fieldIds().add("9"));
        assertThrows(UnsupportedOperationException.class, () -> signals.fieldKeys().add("9"));
    }

    @Test
    void malformedJsonPropagatesInsteadOfSilentlyReturningEmpty() {
        //脏数据必须炸出来：静默返回空信号等于悄悄漏报该视图的全部引用，而漏报会导致误删字段
        assertThrows(RuntimeException.class, () -> RefSignalScanner.scanView("{\"modelId\":"));
    }
}
