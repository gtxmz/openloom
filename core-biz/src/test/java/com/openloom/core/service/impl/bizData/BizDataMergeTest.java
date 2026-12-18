package com.openloom.core.service.impl.bizData;

import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.flow.BizDataChangeDiff;
import com.openloom.core.domain.flow.SysBizDataChangeLogEntity;
import com.openloom.core.service.impl.bizData.BizDataTypes.ConflictField;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Level 2 不相交自动合并的判定测试。
 *
 * <p>判成「不相交」后端就会用当前版本重放本次写入，漏判一个字段等于把别人刚改的值静默覆盖掉——
 * 这正是整个乐观锁方案要消灭的问题，所以判定逻辑必须在不连库的情况下被钉死。
 * 数据库那一侧（按 dataId + version 检索日志）只是取数，语义全在 {@link BizDataRowSupport#intersect}。</p>
 */
class BizDataMergeTest {
    private static final Map<Long, String> NAMES = Map.of(1L, "张三", 2L, "李四");
    private static final Map<String, String> FIELD_NAMES = Map.of(
            "amount", "金额", "discount", "折扣", "remark", "备注", "total", "合计", "detail", "采购明细");
    private static final LocalDateTime T1 = LocalDateTime.of(2026, 9, 5, 10, 32);
    private static final LocalDateTime T2 = LocalDateTime.of(2026, 9, 5, 11, 5);

    @Test
    void disjointChangesAreReplayed() {
        //张三改了金额，本次只想改备注：重放到当前版本即可，用户不必重填整单
        var conflicts = BizDataRowSupport.intersect(List.of(fieldLog(2, 1L, T1, "amount")), NAMES, Set.of("remark"), Set.of());
        assertTrue(conflicts.isEmpty());
    }

    @Test
    void sameFieldCollisionIsReported() {
        var conflicts = BizDataRowSupport.intersect(List.of(fieldLog(2, 1L, T1, "amount")), NAMES,
                Set.of("amount", "remark"), Set.of());
        assertEquals(List.of("amount"), conflicts.stream().map(ConflictField::fieldKey).toList());
        assertEquals("金额", conflicts.get(0).name());
        assertEquals("张三", conflicts.get(0).operator());
    }

    @Test
    void versionBumpWithoutAnyLoggedChangeIsReplayed() {
        //版本推进但变更日志为空：说明期间每次写入都无实质变更（归一化后等值），重放是安全的
        assertTrue(BizDataRowSupport.intersect(List.of(), NAMES, Set.of("amount"), Set.of()).isEmpty());
    }

    @Test
    void derivedFieldCollisionIsNotAConflict() {
        //合计由前端联动脚本算出，两人各自算出的值本应一致；真不一致说明输入字段撞了，而输入字段会被正常检出
        var conflicts = BizDataRowSupport.intersect(List.of(fieldLog(2, 1L, T1, "total")), NAMES,
                Set.of("total"), Set.of("total"));
        assertTrue(conflicts.isEmpty());
    }

    @Test
    void nonDerivedCollisionIsStillReportedAlongsideDerived() {
        var conflicts = BizDataRowSupport.intersect(List.of(fieldLog(2, 1L, T1, "total", "amount")), NAMES,
                Set.of("total", "amount"), Set.of("total"));
        assertEquals(List.of("amount"), conflicts.stream().map(ConflictField::fieldKey).toList());
    }

    @Test
    void subTableCollidesAsAWhole() {
        //明细行每次保存都整表重排并生成新ID，做不到行级/列级合并，只能整表判冲突
        var conflicts = BizDataRowSupport.intersect(List.of(subLog(2, 2L, T1, "detail")), NAMES, Set.of("detail"), Set.of());
        assertEquals(List.of("detail"), conflicts.stream().map(ConflictField::fieldKey).toList());
        assertEquals("采购明细", conflicts.get(0).name());
    }

    @Test
    void subTableAndMainTableAreDisjoint() {
        assertTrue(BizDataRowSupport.intersect(List.of(fieldLog(2, 1L, T1, "amount")), NAMES, Set.of("detail"), Set.of()).isEmpty());
        assertTrue(BizDataRowSupport.intersect(List.of(subLog(2, 1L, T1, "detail")), NAMES, Set.of("amount"), Set.of()).isEmpty());
    }

    @Test
    void latestTouchWinsWhenAFieldChangedTwice() {
        var logs = List.of(fieldLog(2, 1L, T1, "amount"), fieldLog(3, 2L, T2, "amount"));
        var conflicts = BizDataRowSupport.intersect(logs, NAMES, Set.of("amount"), Set.of());
        assertEquals(1, conflicts.size());
        assertEquals("李四", conflicts.get(0).operator());
        assertEquals(T2, conflicts.get(0).time());
    }

    @Test
    void scriptNodeWithoutLoginShowsSystemAsOperator() {
        var conflicts = BizDataRowSupport.intersect(List.of(fieldLog(2, null, T1, "amount")), NAMES, Set.of("amount"), Set.of());
        assertEquals("系统", conflicts.get(0).operator());
    }

    @Test
    void unknownOperatorFallsBackInsteadOfThrowing() {
        var conflicts = BizDataRowSupport.intersect(List.of(fieldLog(2, 99L, T1, "amount")), NAMES, Set.of("amount"), Set.of());
        assertEquals("他人", conflicts.get(0).operator());
    }

    @Test
    void unparsableLogIsTreatedAsConflict() {
        //无法证明不相交就不能重放，否则等于闭着眼睛覆盖别人的改动
        var broken = new SysBizDataChangeLogEntity();
        broken.setId(2L);
        broken.setVersion(2L);
        broken.setCreateBy(1L);
        broken.setCreateTime(T1);
        broken.setDiff("{坏掉的JSON");
        var conflicts = BizDataRowSupport.intersect(List.of(broken), NAMES, Set.of("amount", "remark"), Set.of());
        assertEquals(Set.of("amount", "remark"),
                conflicts.stream().map(ConflictField::fieldKey).collect(Collectors.toSet()));
    }

    @Test
    void conflictMessageNamesFieldsAndLatestOperator() {
        var logs = List.of(fieldLog(2, 1L, T1, "amount"), fieldLog(3, 2L, T2, "discount"));
        var conflicts = BizDataRowSupport.intersect(logs, NAMES, Set.of("amount", "discount"), Set.of());
        assertEquals("字段[金额、折扣]已被 李四 于 2026-09-05 11:05 修改，请刷新后重新提交",
                BizDataRowSupport.conflictMessage(conflicts));
    }

    @Test
    void conflictMessageOmitsMissingTime() {
        var conflicts = BizDataRowSupport.intersect(List.of(fieldLog(2, null, null, "amount")), NAMES, Set.of("amount"), Set.of());
        assertEquals("字段[金额]已被 系统 修改，请刷新后重新提交", BizDataRowSupport.conflictMessage(conflicts));
    }

    /**
     * 造一条只改主表字段的变更日志
     *
     * @param version  变更后数据行版本
     * @param createBy 变更人（null=脚本节点无登录态）
     * @param time     变更时间
     * @param keys     改动的主表列名
     * @return 日志实体
     */
    private static SysBizDataChangeLogEntity fieldLog(long version, Long createBy, LocalDateTime time, String... keys) {
        var diff = new BizDataChangeDiff();
        diff.setFields(Arrays.stream(keys).map(k -> {
            var item = new BizDataChangeDiff.FieldDiff();
            item.setFieldKey(k);
            item.setFieldName(FIELD_NAMES.get(k));
            item.setOldValue("旧值");
            item.setNewValue("新值");
            return item;
        }).toList());
        return entity(version, createBy, time, diff);
    }

    /**
     * 造一条只改子表明细的变更日志
     *
     * @param version  变更后数据行版本
     * @param createBy 变更人
     * @param time     变更时间
     * @param codes    改动的子表模型code
     * @return 日志实体
     */
    private static SysBizDataChangeLogEntity subLog(long version, Long createBy, LocalDateTime time, String... codes) {
        var diff = new BizDataChangeDiff();
        diff.setSubs(Arrays.stream(codes).map(code -> {
            var item = new BizDataChangeDiff.SubDiff();
            item.setSubModelCode(code);
            item.setSubModelName(FIELD_NAMES.get(code));
            item.setOldValue(List.of());
            item.setNewValue(List.of(Map.of("qty", 1)));
            return item;
        }).toList());
        return entity(version, createBy, time, diff);
    }

    /**
     * 组装日志实体（diff 走与生产同一条序列化路径，避免测试里手写 JSON 与真实结构漂移）
     *
     * @param version  变更后数据行版本
     * @param createBy 变更人
     * @param time     变更时间
     * @param diff     变更明细
     * @return 日志实体
     */
    private static SysBizDataChangeLogEntity entity(long version, Long createBy, LocalDateTime time, BizDataChangeDiff diff) {
        var entity = new SysBizDataChangeLogEntity();
        entity.setId(version);
        entity.setVersion(version);
        entity.setCreateBy(createBy);
        entity.setCreateTime(time);
        entity.setDiff(JsonUtils.serialize(diff));
        return entity;
    }
}
