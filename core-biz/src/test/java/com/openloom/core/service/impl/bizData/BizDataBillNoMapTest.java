package com.openloom.core.service.impl.bizData;

import com.openloom.core.domain.bizDesign.ModelMeta;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;

/**
 * billNoMap「模型缺失宽容化」钉子：模型已删除（元数据缺失）时返回空 Map，
 * 不再触发"数据模型不存在"硬断言——一行悬挂待办不再让整个待办列表接口 500。
 *
 * <p>无容器测试：被测实现位于包内协作类 {@link BizDataQueryService}（{@code BizDataService} 只做门面委派）；
 * {@link UnsafeAllocator} 免容器实例化，元数据服务注入「getMeta 恒返回 null」的匿名子类桩
 * （BizModelMetaService 非 final，getMeta 覆盖为返回 null）；
 * db 字段刻意不注入——宽容分支缺失而误入查询路径时 db 为 null 必然 NPE，测试自证不触库。</p>
 */
class BizDataBillNoMapTest {

    @Test
    void returnsEmptyMapWhenModelMissing() throws Exception {
        //模型已被删除（getMeta 返回 null）：宽容返回空 Map，坏行保留显示但单据号留空
        var service = fixtureReturningNullMeta();
        assertTrue(service.billNoMap(601L, List.of(1L, 2L, 3L)).isEmpty(), "模型缺失时返回空 Map");
    }

    @Test
    void returnsEmptyMapForEmptyInput() throws Exception {
        //既有边界：模型ID或数据ID列表为空时直接返回空 Map，不触达元数据服务
        var service = fixtureReturningNullMeta();
        assertTrue(service.billNoMap(null, List.of(1L)).isEmpty(), "modelId 为空时返回空 Map");
        assertTrue(service.billNoMap(601L, List.of()).isEmpty(), "dataIds 为空时返回空 Map");
    }

    /**
     * 装配被测实例：{@link UnsafeAllocator} 绕过构造器，元数据服务注入「getMeta 恒返回 null」的匿名子类桩
     *
     * @return 被测实例（db 未注入：宽容路径不应触达查询）
     * @throws Exception 反射注入失败
     */
    private static BizDataQueryService fixtureReturningNullMeta() throws Exception {
        var service = UnsafeAllocator.allocate(BizDataQueryService.class);
        setField(service, "modelMetaService", new BizModelMetaService() {
            @Override
            public ModelMeta getMeta(Long modelId) {
                return null;
            }
        });
        return service;
    }

    /**
     * 反射注入私有字段（沿父类链查找，db 在 BaseService 上）
     *
     * @param target 目标实例
     * @param name   字段名
     * @param value  字段值
     * @throws Exception 字段不存在或注入失败
     */
    private static void setField(Object target, String name, Object value) throws Exception {
        for (var clazz = target.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            try {
                var field = clazz.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }
}
