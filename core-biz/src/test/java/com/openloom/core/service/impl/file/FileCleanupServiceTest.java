package com.openloom.core.service.impl.file;

import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.service.impl.file.FileCleanupService.CleanupAction;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;
import com.openloom.core.service.impl.file.FileCleanupService;

/**
 * 附件清理的纯逻辑测试：归属判定、共享保护与数据行内 fileId 收集。
 *
 * <p>这三处决定「保存后到底删不删」：归属判定漏放会让跨流程的附件被误删；
 * 共享保护失效会让存量共享 fileId 一删全删；行内收集漏掉明细/JSON 文本会让已移除的附件
 * 永远清不掉（也影响删除前复核的准确性）。语义必须在不连库的情况下钉死。</p>
 */
class FileCleanupServiceTest {
    private static final Long FILE_A = 1900000000000000001L;
    private static final Long FILE_B = 1900000000000000002L;
    private static final Long DATA_ID = 1001L;
    private static final FileContext OWN = new FileContext(FileContextType.BIZ_DATA, DATA_ID, 99L);

    /** 构造上下文登记（contextType 存枚举名，FLOW 上传时已归一化为 BIZ_DATA） */
    private static SysFileContextEntity context(FileContextType type, Long contextId) {
        var record = new SysFileContextEntity();
        record.setContextType(type.name());
        record.setContextId(contextId);
        return record;
    }

    // ===================== 归属判定 =====================

    @Test
    void ownContextIsAlwaysAccepted() {
        assertTrue(FileCleanupService.owned(true, false));
    }

    @Test
    void oldRowReferenceProvesOwnership() {
        //旧数据行引用过它：动态页面（PAGE 上下文）/历史数据上下文缺失时的归属证据
        assertTrue(FileCleanupService.owned(false, true));
    }

    @Test
    void noEvidenceIsRejected() {
        assertFalse(FileCleanupService.owned(false, false));
    }

    // ===================== 清理动作（共享保护） =====================

    @Test
    void sharedFileIdOnlyUnbindsCurrentContext() {
        //存量共享 fileId（旧版秒传复用）：只解绑当前数据那条登记，文件本体留给其他流程
        var contexts = List.of(context(FileContextType.BIZ_DATA, DATA_ID), context(FileContextType.BIZ_DATA, 2002L));
        assertEquals(CleanupAction.UNBIND, FileCleanupService.decide(contexts, true, false, OWN));
    }

    @Test
    void singleContextBelongingToCurrentDataDeletesFile() {
        var contexts = List.of(context(FileContextType.BIZ_DATA, DATA_ID));
        assertEquals(CleanupAction.DELETE_FILE, FileCleanupService.decide(contexts, true, false, OWN));
    }

    @Test
    void contextOfAnotherDataIsSkipped() {
        //上下文属于另一条业务数据：旧行引用过也不能删，否则会连带删掉别人的附件
        var contexts = List.of(context(FileContextType.BIZ_DATA, 2002L));
        assertEquals(CleanupAction.SKIP, FileCleanupService.decide(contexts, false, true, OWN));
    }

    @Test
    void pageContextWithOldRowReferenceDeletesFile() {
        //动态页面：附件登记在页面上下文，旧数据行引用是唯一归属证据
        var contexts = List.of(context(FileContextType.PAGE, 3003L));
        assertEquals(CleanupAction.DELETE_FILE, FileCleanupService.decide(contexts, false, true, OWN));
    }

    @Test
    void pageContextWithoutOldRowReferenceIsSkipped() {
        var contexts = List.of(context(FileContextType.PAGE, 3003L));
        assertEquals(CleanupAction.SKIP, FileCleanupService.decide(contexts, false, false, OWN));
    }

    @Test
    void multipleNonDataContextsAreSkipped() {
        //多条页面/草稿上下文：无法定位哪条属于当前数据，保守跳过
        var contexts = List.of(context(FileContextType.PAGE, 3003L), context(FileContextType.PAGE, 3004L));
        assertEquals(CleanupAction.SKIP, FileCleanupService.decide(contexts, false, true, OWN));
    }

    @Test
    void noContextDeletesFileWhenOwnershipAlreadyVerified() {
        assertEquals(CleanupAction.DELETE_FILE, FileCleanupService.decide(List.of(), false, true, OWN));
    }

    @Test
    void contextMatchingIgnoresModelIdButRequiresTypeAndId() {
        var record = new SysFileContextEntity();
        record.setFileId(FILE_A);
        record.setContextType(FileContextType.BIZ_DATA.name());
        record.setContextId(1001L);
        assertTrue(FileCleanupService.matchContext(record, new FileContext(FileContextType.BIZ_DATA, 1001L, 99L)));
        assertFalse(FileCleanupService.matchContext(record, new FileContext(FileContextType.BIZ_DATA, 1002L, null)));
        assertFalse(FileCleanupService.matchContext(record, new FileContext(FileContextType.PAGE, 1001L, null)));
    }

    // ===================== 数据行 fileId 收集 =====================

    @Test
    void collectsIdsFromNestedRowsAndArrays() {
        var detailRows = List.of(
                Map.of("fileId", FILE_A, "name", "附件A"),
                Map.of("fileIds", List.of(FILE_B, "1900000000000000003")));
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1001L);
        row.put("contract", FILE_A);
        row.put("detail", detailRows);
        var ids = FileCleanupService.collectFileIds(row);
        assertTrue(ids.contains(FILE_A));
        assertTrue(ids.contains(FILE_B));
        assertTrue(ids.contains(1900000000000000003L));
    }

    @Test
    void collectsIdsFromJsonTextFields() {
        //数组字段既可能是 List，也可能是序列化后的 JSON 文本
        var row = new LinkedHashMap<String, Object>();
        row.put("files", "[\"1900000000000000001\",1900000000000000002]");
        row.put("single", "1900000000000000003");
        var ids = FileCleanupService.collectFileIds(row);
        assertTrue(ids.contains(FILE_A));
        assertTrue(ids.contains(FILE_B));
        assertTrue(ids.contains(1900000000000000003L));
    }

    @Test
    void ignoresNonIdTextAndOversizedNumbers() {
        var row = new LinkedHashMap<String, Object>();
        row.put("remark", "审批通过");
        row.put("bracket", "[不是JSON]");
        row.put("longNumber", "12345678901234567890");
        assertTrue(FileCleanupService.collectFileIds(row).isEmpty());
    }

    @Test
    void emptyRowCollectsNothing() {
        assertTrue(FileCleanupService.collectFileIds(null).isEmpty());
        assertTrue(FileCleanupService.collectFileIds(Map.of()).isEmpty());
    }

    @Test
    void candidateIdsAreDeduplicatedAndCapped() {
        assertEquals(List.of(FILE_A, FILE_B), FileCleanupService.distinctIds(List.of(FILE_A, FILE_B, FILE_A)));
        assertEquals(List.of(), FileCleanupService.distinctIds(null));
        assertEquals(List.of(FILE_A), FileCleanupService.distinctIds(java.util.Arrays.asList(FILE_A, null)));

        var many = new ArrayList<Long>(Collections.nCopies(201, null));
        for (int i = 0; i < 201; i++) {
            many.set(i, 1900000000000001000L + i);
        }
        assertEquals(200, FileCleanupService.distinctIds(many).size());
    }

    // ===================== 暂存附件清单（编辑流程） =====================

    @Test
    void pendingRemovedIdsAreParsedAndUnioned() {
        var parsed = BizDataService.parseRemovedFileIds("[1900000000000000001,\"1900000000000000002\"]");
        assertEquals(List.of(FILE_A, FILE_B), parsed);

        var accumulated = new ArrayList<>(parsed);
        assertTrue(BizDataService.addAllDistinct(accumulated, List.of(FILE_B, 1900000000000000003L)));
        assertEquals(List.of(FILE_A, FILE_B, 1900000000000000003L), accumulated);
        //重复项不推进版本
        assertFalse(BizDataService.addAllDistinct(accumulated, List.of(FILE_A)));
        //空清单不算变化
        assertFalse(BizDataService.addAllDistinct(accumulated, null));
    }

    @Test
    void malformedPendingRemovedIdsDegradeToEmpty() {
        assertEquals(List.of(), BizDataService.parseRemovedFileIds(null));
        assertEquals(List.of(), BizDataService.parseRemovedFileIds(""));
        assertEquals(List.of(), BizDataService.parseRemovedFileIds("[null,\"abc\"]"));
    }

    @Test
    void submitRemovedIdsAreDeduplicated() {
        assertEquals(List.of(FILE_A, FILE_B),
                BizDataService.distinctFileIds(java.util.Arrays.asList(FILE_A, null, FILE_B, FILE_A)));
        assertEquals(List.of(), BizDataService.distinctFileIds(null));
    }

    @Test
    void collectingIdsDoesNotConfusePlainText() {
        //普通的数字文本（如数量"12"）会进集合，但不会命中任何附件ID：集合只用于成员判断
        var row = new LinkedHashMap<String, Object>();
        row.put("qty", "12");
        Set<Long> ids = FileCleanupService.collectFileIds(row);
        assertFalse(ids.contains(FILE_A));
    }
}
