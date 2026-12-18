package com.openloom.core.service.impl.dyapi;

import com.easy.query.core.configuration.nameconversion.impl.UnderlinedNameConversion;
import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.dyapi.DyApiField;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.dyapi.DyApiTableExecutor;

/**
 * 表绑定接口的纯逻辑测试：请求值按列语义类型的转换（{@link DyApiTableExecutor#convertValue}）、
 * 请求参数合并（{@link DyApiTableExecutor#mergeData}）、列白名单索引（{@link DyApiTableExecutor.ColumnIndex}）、
 * 逻辑删除值与租户比较值（{@link DyApiTableExecutor#logicAliveValue} / {@link DyApiTableExecutor#logicDeletedValue} /
 * {@link DyApiTableExecutor#toTenantValue}）、分页与排序参数解析（{@link DyApiTableExecutor#parsePositiveInt} /
 * {@link DyApiTableExecutor#isAscending}）。
 *
 * <p>这些逻辑决定「用户提交的字符串值会以什么类型落库、哪些键被受理」：类型转换错了会把金额截断或把日期写乱，
 * 白名单放错了会把请求键直接当列名发语句。它们都不需要数据库，语义必须在不连库的情况下钉死；
 * 数据库那一侧只是按白名单与转换结果发 mapInsertable/mapUpdatable 语句。</p>
 *
 * <p>勾选清单纯逻辑（{@link DyApiTableExecutor#checkedLowerNames} / {@link DyApiTableExecutor#resolveSelectColumns} /
 * {@link DyApiTableExecutor#isWriteAllowed} / {@link DyApiTableExecutor#filterCheckedFields}）决定「哪些勾选被受理、
 * 返回列与可写列如何裁剪」——空清单=不裁剪的全列语义、表有 id 列强制包含、系统列恒可写三条口径在此钉死。</p>
 *
 * <p>写入侧系统维护列（{@link DyApiTableExecutor#isManagedColumn} / {@link DyApiTableExecutor#managedLowerNames} /
 * {@link DyApiTableExecutor#dropWriteFixedFields}）决定「新增/修改接口哪些列不可勾选、保存清单如何自动清洗」——
 * id/deleted/审计列的 managed 标记与 deleted/审计/租户列的清单剔除在此钉死。</p>
*/
class DyApiTableExecutorTest {

    /**
     * 构造列信息（物理元数据无关项留空，测试只关心列名与语义类型）
     */
    private static DyApiTableExecutor.ColumnInfo column(String name, String typeName, DynamicColumnKind kind) {
        return new DyApiTableExecutor.ColumnInfo(
                new PhysicalTableColumn(name, typeName, null, null, true, null, 1), kind);
    }

    // ===================== 值转换 =====================

    @Test
    void stringValueConvertedByColumnKind() {
        assertEquals(42L, DyApiTableExecutor.convertValue(column("qty", "int", DynamicColumnKind.INT), " 42 "));
        assertEquals(100L, DyApiTableExecutor.convertValue(column("id", "bigint", DynamicColumnKind.ID), "100"));
        assertEquals(new BigDecimal("9.90"), DyApiTableExecutor.convertValue(column("price", "decimal", DynamicColumnKind.DECIMAL), "9.90"));
        assertEquals(LocalDate.of(2026, 9, 5), DyApiTableExecutor.convertValue(column("d", "date", DynamicColumnKind.DATE), "2026-09-05"));
        assertEquals(LocalTime.of(10, 32), DyApiTableExecutor.convertValue(column("t", "time", DynamicColumnKind.TIME), "10:32"));
    }

    @Test
    void datetimeAcceptsThreeFormats() {
        var info = column("arrived", "datetime", DynamicColumnKind.DATETIME);
        assertEquals(LocalDateTime.of(2026, 9, 5, 10, 32), DyApiTableExecutor.convertValue(info, "2026-09-05T10:32"));
        assertEquals(LocalDateTime.of(2026, 9, 5, 10, 32), DyApiTableExecutor.convertValue(info, "2026-09-05 10:32"));
        //纯日期按当日零点
        assertEquals(LocalDateTime.of(2026, 9, 5, 0, 0), DyApiTableExecutor.convertValue(info, "2026-09-05"));
    }

    @Test
    void booleanTextParsing() {
        var info = column("done", "boolean", DynamicColumnKind.BOOLEAN);
        assertEquals(true, DyApiTableExecutor.convertValue(info, "true"));
        assertEquals(true, DyApiTableExecutor.convertValue(info, "1"));
        assertEquals(true, DyApiTableExecutor.convertValue(info, "yes"));
        assertEquals(true, DyApiTableExecutor.convertValue(info, "Y"));
        assertEquals(false, DyApiTableExecutor.convertValue(info, "false"));
        assertEquals(false, DyApiTableExecutor.convertValue(info, "0"));
        assertEquals(false, DyApiTableExecutor.convertValue(info, "no"));
        assertEquals(false, DyApiTableExecutor.convertValue(info, "N"));
        var e = assertThrows(ArgumentException.class, () -> DyApiTableExecutor.convertValue(info, "maybe"));
        assertTrue(e.getMessage().contains("不是有效的布尔值"));
    }

    @Test
    void nativeValueAndUnknownKindPassThrough() {
        //JSON 原生值与无法映射语义类型的列：原样保留，不做猜测性转换
        assertEquals(42, DyApiTableExecutor.convertValue(column("qty", "int", DynamicColumnKind.INT), 42));
        assertNull(DyApiTableExecutor.convertValue(column("qty", "int", DynamicColumnKind.INT), null));
        assertEquals("abc", DyApiTableExecutor.convertValue(column("x", "varchar", null), "abc"));
        var list = List.of(1);
        assertSame(list, DyApiTableExecutor.convertValue(column("x", "varchar", null), list));
        assertEquals("abc", DyApiTableExecutor.convertValue(column("name", "varchar", DynamicColumnKind.STRING), "abc"));
    }

    @Test
    void invalidNumberRejected() {
        var e = assertThrows(ArgumentException.class,
                () -> DyApiTableExecutor.convertValue(column("qty", "int", DynamicColumnKind.INT), "abc"));
        assertTrue(e.getMessage().contains("不是有效的数字"));
    }

    @Test
    void invalidDateTimeRejected() {
        var e = assertThrows(ArgumentException.class,
                () -> DyApiTableExecutor.convertValue(column("arrived", "datetime", DynamicColumnKind.DATETIME), "not-a-date"));
        assertTrue(e.getMessage().contains("不是有效的日期时间格式"));
    }

    // ===================== 逻辑删除值与租户比较值 =====================

    @Test
    void logicDeleteValueDependsOnColumnKind() {
        assertEquals(false, DyApiTableExecutor.logicAliveValue(column("deleted", "boolean", DynamicColumnKind.BOOLEAN)));
        assertEquals(0, DyApiTableExecutor.logicAliveValue(column("deleted", "int", DynamicColumnKind.INT)));
        assertEquals(true, DyApiTableExecutor.logicDeletedValue(column("deleted", "boolean", DynamicColumnKind.BOOLEAN)));
        assertEquals(1, DyApiTableExecutor.logicDeletedValue(column("deleted", "int", DynamicColumnKind.INT)));
    }

    @Test
    void tenantValueMatchesColumnKind() {
        //字符串体系列转字符串：防 PG/达梦 varchar 列绑 Long 报错
        assertEquals("100", DyApiTableExecutor.toTenantValue(column("comp_id", "varchar", DynamicColumnKind.STRING), 100L));
        assertEquals("100", DyApiTableExecutor.toTenantValue(column("comp_id", "text", DynamicColumnKind.LONG_TEXT), 100L));
        assertEquals(100L, DyApiTableExecutor.toTenantValue(column("comp_id", "bigint", DynamicColumnKind.ID), 100L));
        assertEquals(100L, DyApiTableExecutor.toTenantValue(column("comp_id", "int", DynamicColumnKind.INT), 100L));
    }

    // ===================== 请求参数合并 =====================

    @Test
    void bodyJsonObjectOverridesQueryKeys() {
        var query = Map.of("id", "1", "name", "a");
        var merged = DyApiTableExecutor.mergeData(query, "{\"name\":\"b\",\"qty\":2}");
        assertEquals("b", merged.get("name"));
        assertEquals("1", merged.get("id"));
        assertTrue(merged.containsKey("qty"));
    }

    @Test
    void queryUsedAsIsWithoutJsonBody() {
        var query = Map.of("id", "1");
        assertEquals(Map.of("id", "1"), DyApiTableExecutor.mergeData(query, null));
        assertEquals(Map.of("id", "1"), DyApiTableExecutor.mergeData(query, ""));
        //非 JSON 对象形态的请求体忽略（表绑定接口只认 JSON 对象）
        assertEquals(Map.of("id", "1"), DyApiTableExecutor.mergeData(query, "raw text"));
        assertEquals(Map.of("id", "1"), DyApiTableExecutor.mergeData(query, "[1,2]"));
    }

    @Test
    void brokenJsonBodyRejected() {
        var e = assertThrows(ArgumentException.class,
                () -> DyApiTableExecutor.mergeData(Map.of(), "{\"a\":"));
        assertTrue(e.getMessage().contains("请求体JSON解析失败"));
    }

    // ===================== 分页与排序参数 =====================

    @Test
    void pageParamsParsedWithBounds() {
        assertEquals(3, DyApiTableExecutor.parsePositiveInt("pageSize", "3", 20));
        assertEquals(20, DyApiTableExecutor.parsePositiveInt("pageSize", null, 20));
        assertEquals(20, DyApiTableExecutor.parsePositiveInt("pageSize", "", 20));
        //非正数归为下限1：pageNum=0 或负数不能变成越界查询
        assertEquals(1, DyApiTableExecutor.parsePositiveInt("pageNum", "0", 1));
        assertEquals(1, DyApiTableExecutor.parsePositiveInt("pageNum", "-5", 1));
        var e = assertThrows(ArgumentException.class,
                () -> DyApiTableExecutor.parsePositiveInt("pageSize", "abc", 20));
        assertTrue(e.getMessage().contains("不是有效的整数"));
    }

    @Test
    void sortOrderAcceptsOnlyAscDesc() {
        assertTrue(DyApiTableExecutor.isAscending(null));
        assertTrue(DyApiTableExecutor.isAscending("asc"));
        assertTrue(DyApiTableExecutor.isAscending("ASC"));
        assertFalse(DyApiTableExecutor.isAscending("desc"));
        assertFalse(DyApiTableExecutor.isAscending("Desc"));
        var e = assertThrows(ArgumentException.class, () -> DyApiTableExecutor.isAscending("random"));
        assertTrue(e.getMessage().contains("排序方向"));
    }

    // ===================== 列白名单索引 =====================

    private static DyApiTableExecutor.ColumnIndex indexOf(DyApiTableExecutor.ColumnInfo... infos) {
        var byLowerName = new LinkedHashMap<String, DyApiTableExecutor.ColumnInfo>();
        for (var info : infos) {
            byLowerName.put(info.column().name().toLowerCase(Locale.ROOT), info);
        }
        return new DyApiTableExecutor.ColumnIndex(byLowerName, Map.of(),
                byLowerName.get("id"), byLowerName.get("deleted"), byLowerName.get("comp_id"));
    }

    @Test
    void whitelistLookupIgnoresCase() {
        var index = indexOf(column("ID", "bigint", DynamicColumnKind.ID), column("name", "varchar", DynamicColumnKind.STRING));
        assertSame(index.id(), index.find("id"));
        assertSame(index.find("name"), index.require("NAME"));
        assertNull(index.find(null));
        assertNull(index.find(""));
    }

    @Test
    void unknownColumnRejectedByWhitelist() {
        var index = indexOf(column("id", "bigint", DynamicColumnKind.ID));
        assertNull(index.find("qty"));
        var e = assertThrows(ArgumentException.class, () -> index.require("qty"));
        assertTrue(e.getMessage().contains("非法字段[qty]"));
    }

    @Test
    void builtinColumnsResolvedFromWhitelist() {
        var index = indexOf(column("id", "bigint", DynamicColumnKind.ID),
                column("deleted", "boolean", DynamicColumnKind.BOOLEAN),
                column("comp_id", "varchar", DynamicColumnKind.STRING));
        assertEquals("comp_id", index.tenant().column().name());
        assertEquals("deleted", index.deleted().column().name());
    }

    // ===================== 忽略大小写取值 =====================

    @Test
    void extractIgnoreCaseMatchesAnyCase() {
        var data = new LinkedHashMap<String, Object>();
        data.put("ID", 1L);
        assertEquals(1L, DyApiTableExecutor.extractIgnoreCase(data, "id"));
        assertNull(DyApiTableExecutor.extractIgnoreCase(data, "name"));
    }

    // ===================== 勾选清单 =====================

    /**
     * 构造响应字段（测试只关心字段名）
     */
    private static DyApiField field(String name) {
        var field = new DyApiField();
        field.setName(name);
        return field;
    }

    @Test
    void checkedLowerNamesSkipsEmptyAndLowercases() {
        var names = DyApiTableExecutor.checkedLowerNames(List.of(field("ID"), field("naMe"), field("")));
        assertEquals(Set.of("id", "name"), names);
    }

    @Test
    void checkedLowerNamesEmptyInputsYieldEmptySet() {
        assertTrue(DyApiTableExecutor.checkedLowerNames(null).isEmpty());
        assertTrue(DyApiTableExecutor.checkedLowerNames(List.of()).isEmpty());
    }

    @Test
    void resolveSelectColumnsKeepsTableOrderAndIntersects() {
        var index = indexOf(column("ID", "bigint", DynamicColumnKind.ID),
                column("name", "varchar", DynamicColumnKind.STRING),
                column("qty", "int", DynamicColumnKind.INT));
        //勾选顺序与大小写写法不影响结果：结果保持表列序、用物理列名
        assertEquals(List.of("ID", "name"), DyApiTableExecutor.resolveSelectColumns(Set.of("name", "id"), index));
    }

    @Test
    void resolveSelectColumnsAddsIdWhenMissing() {
        var index = indexOf(column("ID", "bigint", DynamicColumnKind.ID), column("name", "varchar", DynamicColumnKind.STRING));
        //表有 id 列而清单未含：按列序补入（执行侧兜底，保存侧已强制校验）
        assertEquals(List.of("ID", "name"), DyApiTableExecutor.resolveSelectColumns(Set.of("name"), index));
        //表无 id 列：不做补列
        var noId = indexOf(column("name", "varchar", DynamicColumnKind.STRING));
        assertEquals(List.of("name"), DyApiTableExecutor.resolveSelectColumns(Set.of("name"), noId));
    }

    @Test
    void resolveSelectColumnsDropsStaleAndEmptyMeansNoTrim() {
        var index = indexOf(column("id", "bigint", DynamicColumnKind.ID), column("name", "varchar", DynamicColumnKind.STRING));
        //表已删除的勾选列静默剔除，不报错（fail-safe：读降级）
        assertEquals(List.of("id", "name"), DyApiTableExecutor.resolveSelectColumns(Set.of("name", "ghost"), index));
        //空清单=不裁剪返回列
        assertTrue(DyApiTableExecutor.resolveSelectColumns(Set.of(), index).isEmpty());
    }

    @Test
    void isWriteAllowedSystemColumnsAlwaysPass() {
        var createTime = column("create_time", "datetime", DynamicColumnKind.DATETIME);
        var byLower = new LinkedHashMap<String, DyApiTableExecutor.ColumnInfo>();
        var idInfo = column("id", "bigint", DynamicColumnKind.ID);
        byLower.put("id", idInfo);
        byLower.put("create_time", createTime);
        var index = new DyApiTableExecutor.ColumnIndex(byLower, Map.of("createTime", createTime), idInfo, null, null);
        var checked = Set.of("name");
        //系统列（id/审计列）不受勾选限制
        assertTrue(DyApiTableExecutor.isWriteAllowed(idInfo, index, checked));
        assertTrue(DyApiTableExecutor.isWriteAllowed(createTime, index, checked));
    }

    @Test
    void isWriteAllowedRespectsCheckedSet() {
        var index = indexOf(column("id", "bigint", DynamicColumnKind.ID), column("comp_id", "varchar", DynamicColumnKind.STRING));
        var name = column("name", "varchar", DynamicColumnKind.STRING);
        //空集=不限制写入列
        assertTrue(DyApiTableExecutor.isWriteAllowed(name, index, Set.of()));
        //普通列须在勾选清单中
        assertTrue(DyApiTableExecutor.isWriteAllowed(name, index, Set.of("name")));
        assertFalse(DyApiTableExecutor.isWriteAllowed(column("qty", "int", DynamicColumnKind.INT), index, Set.of("name")));
        //租户列恒放行
        assertTrue(DyApiTableExecutor.isWriteAllowed(index.tenant(), index, Set.of("name")));
    }

    @Test
    void filterCheckedFieldsEmptyPickedKeepsAll() {
        var all = List.of(field("id"), field("name"), field("qty"));
        //null/空清单=保持全列语义（旧前端保存与调试草稿兜底）
        assertSame(all, DyApiTableExecutor.filterCheckedFields(all, null, "id", "t_demo"));
        assertSame(all, DyApiTableExecutor.filterCheckedFields(all, List.of(), "id", "t_demo"));
    }

    @Test
    void filterCheckedFieldsValidatesAndNormalizes() {
        var all = List.of(field("id"), field("name"), field("qty"));
        //大小写混合、乱序、重复：按表列序去重返回，元素取实时列元数据
        var picked = DyApiTableExecutor.filterCheckedFields(all,
                List.of(field("QTY"), field("id"), field("qty"), field("ID")), "id", "t_demo");
        assertEquals(2, picked.size());
        assertSame(all.get(0), picked.get(0));
        assertSame(all.get(2), picked.get(1));
        //未知列报错
        var unknown = assertThrows(ArgumentException.class,
                () -> DyApiTableExecutor.filterCheckedFields(all, List.of(field("id"), field("ghost")), "id", "t_demo"));
        assertTrue(unknown.getMessage().contains("不在表[t_demo]的列中"));
        //表有 id 列而清单缺 id 报错
        var missingId = assertThrows(ArgumentException.class,
                () -> DyApiTableExecutor.filterCheckedFields(all, List.of(field("name")), "id", "t_demo"));
        assertTrue(missingId.getMessage().contains("必须包含id"));
        //无 id 表不要求 id
        assertEquals(1, DyApiTableExecutor.filterCheckedFields(all, List.of(field("name")), null, "t_demo").size());
        //空名报错
        var emptyName = assertThrows(ArgumentException.class,
                () -> DyApiTableExecutor.filterCheckedFields(all, List.of(field(""), field("id")), "id", "t_demo"));
        assertTrue(emptyName.getMessage().contains("响应字段名不能为空"));
    }

    // ===================== 写入侧系统维护列 =====================

    /**
     * 提取响应字段名的清单（断言用）
     */
    private static List<String> names(List<DyApiField> fields) {
        return fields.stream().map(DyApiField::getName).toList();
    }

    /**
     * 构造列索引（审计列映射与内置列显式传入，联动断言用）
     *
     * @param infos   列信息（按列序）
     * @param audit   审计属性名 → 列信息
     * @param id      id 列信息，可为 null
     * @param deleted deleted 列信息，可为 null
     * @param tenant  租户列信息，可为 null
     * @return 列索引
     */
    private static DyApiTableExecutor.ColumnIndex columnIndex(List<DyApiTableExecutor.ColumnInfo> infos,
                                                              Map<String, DyApiTableExecutor.ColumnInfo> audit,
                                                              DyApiTableExecutor.ColumnInfo id,
                                                              DyApiTableExecutor.ColumnInfo deleted,
                                                              DyApiTableExecutor.ColumnInfo tenant) {
        var byLowerName = new LinkedHashMap<String, DyApiTableExecutor.ColumnInfo>();
        for (var info : infos) {
            byLowerName.put(info.column().name().toLowerCase(Locale.ROOT), info);
        }
        return new DyApiTableExecutor.ColumnIndex(byLowerName, audit, id, deleted, tenant);
    }

    @Test
    void managedLowerNamesCoverIdDeletedAndAudits() {
        //NameConversion 未配置（null）：审计属性按原名折算
        assertEquals(Set.of("id", "deleted", "createtime", "createby", "createip", "updatetime", "updateby", "updateip"),
                DyApiTableExecutor.managedLowerNames(null));
        //下划线口径（生产默认）：审计属性折算为物理列名
        assertEquals(Set.of("id", "deleted", "create_time", "create_by", "create_ip", "update_time", "update_by", "update_ip"),
                DyApiTableExecutor.managedLowerNames(new UnderlinedNameConversion()));
    }

    @Test
    void isManagedColumnDetectsIdDeletedAudit() {
        var id = column("id", "bigint", DynamicColumnKind.ID);
        var deleted = column("deleted", "boolean", DynamicColumnKind.BOOLEAN);
        var createTime = column("create_time", "datetime", DynamicColumnKind.DATETIME);
        var name = column("name", "varchar", DynamicColumnKind.STRING);
        var compId = column("comp_id", "varchar", DynamicColumnKind.STRING);
        var index = columnIndex(List.of(id, deleted, createTime, name, compId),
                Map.of("createTime", createTime), id, deleted, compId);
        assertTrue(DyApiTableExecutor.isManagedColumn(id, index));
        assertTrue(DyApiTableExecutor.isManagedColumn(deleted, index));
        assertTrue(DyApiTableExecutor.isManagedColumn(createTime, index));
        //租户列不属表结构级标记（由接口配置 tenantColumn 判定）；普通列不标记
        assertFalse(DyApiTableExecutor.isManagedColumn(compId, index));
        assertFalse(DyApiTableExecutor.isManagedColumn(name, index));
    }

    @Test
    void dropWriteFixedFieldsRemovesDeletedAuditTenantKeepsId() {
        var id = column("id", "bigint", DynamicColumnKind.ID);
        var deleted = column("deleted", "boolean", DynamicColumnKind.BOOLEAN);
        var createTime = column("create_time", "datetime", DynamicColumnKind.DATETIME);
        var updateBy = column("update_by", "varchar", DynamicColumnKind.STRING);
        var name = column("name", "varchar", DynamicColumnKind.STRING);
        var compId = column("comp_id", "varchar", DynamicColumnKind.STRING);
        var index = columnIndex(List.of(id, deleted, createTime, updateBy, name, compId),
                Map.of("createTime", createTime, "updateBy", updateBy), id, deleted, compId);
        //deleted/审计/租户剔除，id 与普通列保留（保持原序）
        assertEquals(List.of("id", "name"), names(DyApiTableExecutor.dropWriteFixedFields(
                List.of(field("id"), field("deleted"), field("create_time"), field("update_by"), field("name"), field("comp_id")), index)));
        //大小写写法不影响剔除命中
        assertEquals(List.of("ID", "Name"), names(DyApiTableExecutor.dropWriteFixedFields(
                List.of(field("ID"), field("DELETED"), field("Name")), index)));
        //无 deleted/审计/租户列时原样返回
        var plain = List.of(field("id"), field("name"));
        assertSame(plain, DyApiTableExecutor.dropWriteFixedFields(plain, columnIndex(List.of(id, name), Map.of(), id, null, null)));
    }

    @Test
    void toFieldsMarksManagedColumns() {
        var id = column("id", "bigint", DynamicColumnKind.ID);
        var deleted = column("deleted", "boolean", DynamicColumnKind.BOOLEAN);
        var createTime = column("create_time", "datetime", DynamicColumnKind.DATETIME);
        var name = column("name", "varchar", DynamicColumnKind.STRING);
        var compId = column("comp_id", "varchar", DynamicColumnKind.STRING);
        var index = columnIndex(List.of(id, deleted, createTime, name, compId),
                Map.of("createTime", createTime), id, deleted, compId);
        var fields = DyApiTableExecutor.toFields(index);
        //保持表列序
        assertEquals(List.of("id", "deleted", "create_time", "name", "comp_id"), names(fields));
        assertEquals(Boolean.TRUE, fields.get(0).getManaged());
        assertEquals(Boolean.TRUE, fields.get(1).getManaged());
        assertEquals(Boolean.TRUE, fields.get(2).getManaged());
        //普通列与租户列不标记（租户列由接口配置 tenantColumn 判定）
        assertEquals(Boolean.FALSE, fields.get(3).getManaged());
        assertEquals(Boolean.FALSE, fields.get(4).getManaged());
    }
}
