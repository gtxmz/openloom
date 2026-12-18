package com.openloom.core.domain.flow;

import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.domain.bizData.SysBizDataDraftEntity;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 流程域租户表「自动租户」改造的防漂移钉子。
 * <p>承载租户语义的四张表（流程实例、编辑暂存、发起草稿、业务草稿）统一由 {@link CompEntity}
 * 提供 {@code compId}，使 easy-query 拦截器能自动追加租户过滤与插入填充。四条断言：</p>
 * <ol>
 * <li>四个实体均继承 {@link CompEntity}（自身不再声明 {@code compId}）；</li>
 * <li>四个实体的 Proxy 同时具备 {@code compId()} 与 {@code company()}（租户列 + 租户关联）；</li>
 * <li>四个实体的 {@code Fields} 常量类不再含 {@code compId}（防止有人把字段写回实体）；</li>
 * <li>{@code CompEntity.compId} 标注 {@code @TableColumn}（codefirst 建表才会生成租户列）。</li>
 * </ol>
 */
class FlowCompTenantTest {

    /**
     * 纳入自动租户口径的四张流程域表实体
     */
    private static final List<Class<?>> TENANT_ENTITIES = List.of(
            SysFlowInstanceEntity.class,
            SysBizDataPendingEntity.class,
            SysBizFlowDraftEntity.class,
            SysBizDataDraftEntity.class);

    /**
     * 断言四个实体均继承 {@link CompEntity}
     */
    @Test
    void entitiesExtendCompEntity() {
        List<String> violations = new ArrayList<>();
        for (Class<?> entity : TENANT_ENTITIES) {
            if (!CompEntity.class.isAssignableFrom(entity)) {
                violations.add(entity.getSimpleName() + " 未继承 CompEntity，拦截器不会自动追加租户过滤");
            }
        }
        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }

    /**
     * 断言四个实体的 Proxy 同时提供 {@code compId()} 与 {@code company()} 列方法
     */
    @Test
    void proxiesExposeCompIdAndCompany() {
        List<String> violations = new ArrayList<>();
        for (Class<?> entity : TENANT_ENTITIES) {
            Class<?> proxy;
            try {
                proxy = Class.forName(entity.getPackageName() + ".proxy." + entity.getSimpleName() + "Proxy");
            } catch (ClassNotFoundException e) {
                violations.add(entity.getSimpleName() + " 未找到 Proxy 类，请先编译触发注解处理器生成");
                continue;
            }
            for (String methodName : List.of("compId", "company")) {
                Method method = Arrays.stream(proxy.getMethods())
                        .filter(m -> m.getName().equals(methodName) && m.getParameterCount() == 0)
                        .findFirst().orElse(null);
                if (method == null) {
                    violations.add(proxy.getSimpleName() + " 缺少 " + methodName + "()，租户列/关联未同步生成");
                }
            }
        }
        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }

    /**
     * 断言四个实体自己的 {@code Fields} 常量类不含 {@code compId}（该字段已上移到 CompEntity）
     */
    @Test
    void entityFieldsNoLongerDeclareCompId() {
        List<String> violations = new ArrayList<>();
        for (Class<?> entity : TENANT_ENTITIES) {
            Class<?> fields = Arrays.stream(entity.getDeclaredClasses())
                    .filter(c -> c.getSimpleName().equals("Fields"))
                    .findFirst().orElse(null);
            if (fields == null) {
                fail(entity.getSimpleName() + " 未生成 Fields 常量类（缺少 @FieldNameConstants）");
            }
            boolean declaresCompId = Arrays.stream(fields.getDeclaredFields())
                    .anyMatch(f -> f.getName().equals("compId"));
            if (declaresCompId) {
                violations.add(entity.getSimpleName() + ".Fields 仍含 compId，实体应删除该字段改用 CompEntity 继承");
            }
        }
        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }

    /**
     * 断言 {@code CompEntity.compId} 标注 {@code @TableColumn}，否则 codefirst 建表会静默缺租户列
     *
     * @throws NoSuchFieldException CompEntity 缺少 compId 字段
     */
    @Test
    void compIdIsBuildTableColumn() throws NoSuchFieldException {
        Field compId = CompEntity.class.getDeclaredField("compId");
        assertTrue(compId.isAnnotationPresent(TableColumn.class),
                "CompEntity.compId 缺少 @TableColumn，codefirst 建表不会生成租户列");
    }
}
