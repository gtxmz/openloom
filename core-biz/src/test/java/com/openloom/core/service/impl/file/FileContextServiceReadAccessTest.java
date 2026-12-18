package com.openloom.core.service.impl.file;

import com.openloom.common.exception.ArgumentException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件读取兜底判定的纯逻辑测试（按业务列表权限放行）。
 *
 * <p>业务列表单元格展示附件时，请求上下文与上传时的登记可能不一致；
 * 是否放行完全取决于文件自身登记的模型能否映射到用户有列表查询权限的业务。
 * 这里钉住三条语义：历史失效模型不得拖垮其他登记、任一命中即放行、无权限一律拒绝。</p>
 */
class FileContextServiceReadAccessTest {

    private static final Long MODEL_A = 3001L;
    private static final Long MODEL_B = 3002L;
    private static final Long BUSINESS_A = 4001L;

    /** 模型→业务映射；未登记的模型抛 ArgumentException（模拟模型已删除） */
    private static Function<Long, Long> resolver(Map<Long, Long> mapping) {
        return modelId -> {
            var businessId = mapping.get(modelId);
            if (businessId == null) {
                throw new ArgumentException("数据模型ID[" + modelId + "]不存在");
            }
            return businessId;
        };
    }

    private static Predicate<Long> onlyBusiness(Long allowed) {
        return businessId -> allowed.equals(businessId);
    }

    @Test
    void emptyCandidatesAreRejected() {
        assertFalse(FileContextService.hasAnyBusinessPagePerm(
                List.of(), resolver(Map.of()), businessId -> true));
    }

    @Test
    void nullCandidatesAreSkipped() {
        assertFalse(FileContextService.hasAnyBusinessPagePerm(
                Arrays.asList(null, null), resolver(Map.of()), businessId -> true));
    }

    @Test
    void staleModelDoesNotBlockOtherRecords() {
        //MODEL_A 已失效（解析抛异常），MODEL_B 命中且用户有权限 → 仍应放行
        assertTrue(FileContextService.hasAnyBusinessPagePerm(
                List.of(MODEL_A, MODEL_B),
                resolver(Map.of(MODEL_B, BUSINESS_A)),
                onlyBusiness(BUSINESS_A)));
    }

    @Test
    void anyMatchingBusinessGrantsAccess() {
        //同一文件被多个业务登记，任一业务有列表权限即可读
        assertTrue(FileContextService.hasAnyBusinessPagePerm(
                List.of(MODEL_B, MODEL_A),
                resolver(Map.of(MODEL_A, BUSINESS_A)),
                onlyBusiness(BUSINESS_A)));
    }

    @Test
    void missingPagePermissionIsRejected() {
        assertFalse(FileContextService.hasAnyBusinessPagePerm(
                List.of(MODEL_B),
                resolver(Map.of(MODEL_B, BUSINESS_A)),
                onlyBusiness(9999L)));
    }

    @Test
    void unresolvedBusinessIdIsRejected() {
        //解析器返回 null（模型未绑定业务）时不得放行
        assertFalse(FileContextService.hasAnyBusinessPagePerm(
                List.of(MODEL_B), modelId -> null, businessId -> true));
    }
}
