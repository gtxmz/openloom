package com.openloom.core.service.impl;

import com.easy.query.core.configuration.nameconversion.impl.UnderlinedNameConversion;
import com.openloom.common.index.EncryptedColumnSpec;
import com.openloom.common.index.EntityIndexProvider;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.user.SysUserEntity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 多模块索引聚合与完整性短路（C6）的钉子：以显式 provider 注入覆盖
 * 「多 provider 加密列并集」「任一不完整即回退实体名反射加载」「全部完整时跳过实体存在性校验」
 * 「未知加密方式忽略」「无 provider 回退 openloom-core 旧常量」「easy-query 已加载实体补充」。
 * <p>本测试不启动 Solon 容器，直接调用包级聚合入口 {@link PlatformEncryptedColumnRegistry#build}。</p>
 */
class PlatformEncryptedColumnProviderTest {

    /**
     * 生产口径的下划线命名转换
     */
    private static final UnderlinedNameConversion NAME_CONVERSION = new UnderlinedNameConversion();

    /**
     * 多 provider 的加密列按顺序聚合，显式列名与声明明文长原样保留
     */
    @Test
    void aggregatesColumnsFromAllProviders() {
        var first = provider("module-a", true, List.of(
                new EncryptedColumnSpec("com.example.A", "demo_a", "secret", "", "AES", 16)), List.of());
        var second = provider("module-b", true, List.of(
                new EncryptedColumnSpec("com.example.B", "demo_b", "token", "token_col", "TOKEN", null)), List.of());
        var whitelist = PlatformEncryptedColumnRegistry.build(NAME_CONVERSION, List.of(first, second), List.of());
        assertEquals(2, whitelist.size());
        assertEquals(EncryptType.AES, whitelist.get("demo_a.secret").encryptType());
        assertEquals(16, whitelist.get("demo_a.secret").plainLength());
        assertEquals("token_col", whitelist.get("demo_b.token_col").column());
        assertEquals(EncryptType.TOKEN, whitelist.get("demo_b.token_col").encryptType());
        assertNull(whitelist.get("demo_b.token_col").plainLength());
    }

    /**
     * 全部 provider 完整时跳过实体存在性校验：类不可加载的陈旧描述仍按原样生效（C6）
     */
    @Test
    void completeProvidersSkipEntityPresenceCheck() {
        var provider = provider("module-a", true, List.of(
                new EncryptedColumnSpec("com.example.MissingEntity", "dead_table", "secret", "", "AES", 16)), List.of());
        var whitelist = PlatformEncryptedColumnRegistry.build(NAME_CONVERSION, List.of(provider), List.of());
        assertNotNull(whitelist.get("dead_table.secret"), "描述完整时应直接采用编译期描述，不加载实体类校验");
    }

    /**
     * 任一 provider 不完整即回退实体名并集反射加载，同时聚合结果按不完整处理（存在性校验恢复）
     */
    @Test
    void incompleteProviderFallsBackToReflectionAndDisablesPresenceSkip() {
        var complete = provider("module-a", true, List.of(
                new EncryptedColumnSpec("com.example.MissingEntity", "dead_table", "secret", "", "AES", 16)), List.of());
        var incomplete = provider("module-b", false, List.of(), List.of(SysUserEntity.class.getName()));
        var whitelist = PlatformEncryptedColumnRegistry.build(NAME_CONVERSION, List.of(complete, incomplete), List.of());
        assertNull(whitelist.get("dead_table.secret"), "聚合不完整时陈旧描述应被实体存在性校验剔除");
        var totpSecret = whitelist.get("sys_user.totp_secret");
        assertNotNull(totpSecret, "不完整 provider 的实体名应按反射口径补充加密列");
        assertEquals(EncryptType.AES, totpSecret.encryptType());
        assertEquals(32, totpSecret.plainLength());
    }

    /**
     * 未知加密方式（非 AES/TOKEN）忽略，不进入白名单
     */
    @Test
    void unknownEncryptTypeIsIgnored() {
        var provider = provider("module-a", true, List.of(
                new EncryptedColumnSpec("com.example.A", "demo_a", "secret", "", "DES", 16)), List.of());
        var whitelist = PlatformEncryptedColumnRegistry.build(NAME_CONVERSION, List.of(provider), List.of());
        assertEquals(0, whitelist.size());
    }

    /**
     * 无 provider（单测/全部模块未接入）回退 openloom-core 旧常量，白名单与改造前一致
     */
    @Test
    void emptyProvidersFallBackToLegacyConstants() {
        var whitelist = PlatformEncryptedColumnRegistry.build(NAME_CONVERSION, List.of(), List.of());
        assertEquals(13, whitelist.size());
        assertEquals(EncryptType.AES, whitelist.get("sys_user.totp_secret").encryptType());
        assertEquals(32, whitelist.get("sys_user.totp_secret").plainLength());
        assertEquals(EncryptType.AES, whitelist.get("sys_ai_model.api_key").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_api.flow_definition").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_task.flow_definition").encryptType());
    }

    /**
     * easy-query 已加载实体补充编译期未覆盖的实体（合并口径与改造前一致）
     */
    @Test
    void loadedEntitiesFillUncoveredEntities() {
        var provider = provider("module-a", true, List.of(), List.of());
        var whitelist = PlatformEncryptedColumnRegistry.build(NAME_CONVERSION, List.of(provider),
                List.of(SysUserEntity.class));
        var totpSecret = whitelist.get("sys_user.totp_secret");
        assertNotNull(totpSecret);
        assertEquals(32, totpSecret.plainLength());
    }

    /**
     * 构造测试用 provider
     *
     * @param moduleId   模块标识
     * @param complete   加密列描述是否完整
     * @param columns    加密列描述
     * @param entityNames 实体类名清单
     * @return provider
     */
    private static EntityIndexProvider provider(String moduleId, boolean complete,
                                               List<EncryptedColumnSpec> columns, List<String> entityNames) {
        return new EntityIndexProvider() {
            @Override
            public String moduleId() {
                return moduleId;
            }

            @Override
            public List<String> entityNames() {
                return entityNames;
            }

            @Override
            public List<EncryptedColumnSpec> encryptedColumns() {
                return columns;
            }

            @Override
            public boolean encryptedColumnsComplete() {
                return complete;
            }
        };
    }
}
