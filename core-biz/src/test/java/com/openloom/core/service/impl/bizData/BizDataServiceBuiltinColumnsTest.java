package com.openloom.core.service.impl.bizData;

import com.openloom.core.kernel.base.Entity;
import com.openloom.core.service.impl.bizData.BizDataService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BizDataService 内置列按模型类型收敛口径的防漂移钉子。
 * <p>背景：sort_no 曾是子表专属内置列，却被无条件塞进所有模型的内置列集合：
 * 主表模型建列时跳过该字段行、结构比对又把它当「模型已删除的列」，孤儿列红点刷新也消不掉。
 * 本测试锁定两类口径：主子表共有的服务端管理列两种模型都必须覆盖；
 * sort_no/master_id 仅子表属于内置列，主表必须排除（主表同名物理列按普通业务列参与建列与比对）。</p>
 * <p>集合经 builtinColumnKeys(String, UnaryOperator) 纯函数重载构建（列名推导函数显式注入）：
 * 单测环境无 Solon 容器，走不了生产路径的数据源 NameConversion 现场推导，
 * 故传入「属性名→下划线物理列名」映射模拟 UnderlinedNameConversion 语义，按映射后的物理列名断言。</p>
 */
class BizDataServiceBuiltinColumnsTest {

    /**
     * 主子表共有的服务端管理内置列（审计列全集 + 乐观锁列 + 租户列）
     */
    private static final Set<String> SHARED_BUILTIN_COLUMNS = Set.of(
            "id", "create_time", "create_by", "create_ip", "update_time", "update_by", "update_ip",
            "deleted", "version", "comp_id");

    @Test
    void mainModelBuiltinColumnsCoverSharedColumnsAndExcludeSubOnlyColumns() {
        var columns = builtinColumns("main");
        for (var column : SHARED_BUILTIN_COLUMNS) {
            assertTrue(columns.contains(column), "主表内置列缺少[" + column + "]");
        }
        assertFalse(columns.contains("sort_no"),
                "主表内置列不应包含 sort_no：主表同名物理列按普通业务列建列与比对，否则结构差异恒报孤儿列");
        assertFalse(columns.contains("master_id"), "主表内置列不应包含 master_id（子表专用关联列）");
    }

    @Test
    void subModelBuiltinColumnsIncludeSubOnlyColumns() {
        var columns = builtinColumns("sub");
        for (var column : SHARED_BUILTIN_COLUMNS) {
            assertTrue(columns.contains(column), "子表内置列缺少[" + column + "]");
        }
        assertTrue(columns.contains("sort_no"), "子表内置列必须包含明细行顺序列 sort_no");
        assertTrue(columns.contains("master_id"), "子表内置列必须包含主表关联列 master_id");
    }

    /**
     * 反射调用纯函数重载，构建指定模型类型的内置列集合
     *
     * @param modelType 模型类型（main/sub）
     * @return 内置列物理列名集合
     */
    private static Set<String> builtinColumns(String modelType) {
        try {
            Method method = BizDataSchemaSupport.class.getDeclaredMethod("builtinColumnKeys", String.class, UnaryOperator.class);
            method.setAccessible(true);
            @SuppressWarnings("unchecked")
            var columns = (Set<String>) method.invoke(null, modelType,
                    (UnaryOperator<String>) BizDataServiceBuiltinColumnsTest::toPhysicalColumn);
            return columns;
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new AssertionError("无法调用 bizDataService.builtinColumnKeys", e);
        }
    }

    /**
     * 模拟 UnderlinedNameConversion：id/deleted/version/sort_no 等本就无驼峰（恒等），审计属性名转下划线
     *
     * @param property 实体属性名或内置列名
     * @return 下划线物理列名
     */
    private static String toPhysicalColumn(String property) {
        return switch (property) {
            case Entity.Fields.createTime -> "create_time";
            case Entity.Fields.createBy -> "create_by";
            case Entity.Fields.createIp -> "create_ip";
            case Entity.Fields.updateTime -> "update_time";
            case Entity.Fields.updateBy -> "update_by";
            case Entity.Fields.updateIp -> "update_ip";
            default -> property;
        };
    }
}
