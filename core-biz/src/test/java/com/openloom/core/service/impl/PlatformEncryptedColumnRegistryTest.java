package com.openloom.core.service.impl;

import com.easy.query.core.configuration.nameconversion.impl.UnderlinedNameConversion;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.dyapi.SysDynamicApiVersionEntity;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceEntity;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PlatformEncryptedColumn;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.kernel.dynamicTable.TableColumn;

/**
 * 平台加密列白名单注册表的构建与查询口径钉子。
 * <p>本类钉住：编译期加密列描述（{@link PlatformEntityIndex#ENCRYPTED_COLUMNS}）的六实体全集聚合
 * （表名.列名 小写归一 → 加密列条目）、列名随 NameConversion 解析（下划线口径 totp_secret 与驼峰口径
 * totpsecret 不互串）、声明明文长随条目携带（未声明为 null）、显式列名优先、重复描述幂等、
 * 陈旧描述跳过与运行期兜底实体合并、查询 API 的大小写不敏感与 null 安全。单测环境无 Solon 容器，构建入口经
 * {@link PlatformEncryptedColumnRegistry#buildWhitelist}（NameConversion 显式注入）覆盖；
 * 编译期描述与实体注解解析的一致性由 {@link #generatedEncryptedColumnsMatchEntityAnnotations()} 防漂移。</p>
 */
class PlatformEncryptedColumnRegistryTest {

    /**
     * 八个平台加密实体（生产实体全集，与 EncryptedColumnAmplifyTest 的精确输出用例对齐）
     */
    private static final List<Class<?>> ENCRYPTED_ENTITIES = List.of(SysUserEntity.class, SysAdminEntity.class,
            SysCompEntity.class, SysDynamicDataSourceEntity.class, SysAiModelEntity.class, SysDyApiEntity.class,
            SysDynamicApiVersionEntity.class, SysTaskEntity.class);

    /**
     * 实体聚合：键=表名.列名（驼峰口径小写），值=实体字段的加密列条目（方式 + 声明明文长）；共 13 列
     */
    @Test
    void buildWhitelistAggregatesPlatformEncryptedColumns() {
        var whitelist = PlatformEncryptedColumnRegistry.buildWhitelist(null, PlatformEntityIndex.ENCRYPTED_COLUMNS);
        assertEquals(13, whitelist.size());
        assertEquals(EncryptType.AES, whitelist.get("sys_user.totpsecret").encryptType());
        assertEquals(32, whitelist.get("sys_user.totpsecret").plainLength());
        assertEquals(EncryptType.AES, whitelist.get("sys_admin.totpsecret").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_comp.domainusername").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_comp.domainuserpwd").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_datasource.jdbcurl").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_datasource.username").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_datasource.password").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_ai_model.apikey").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_api.script").encryptType());
        assertNull(whitelist.get("sys_dynamic_api.script").plainLength(), "未声明长度的加密列明文长为 null");
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_api.draftdefinition").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_api.flowdefinition").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_api_version.definition").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_task.flowdefinition").encryptType());
    }

    /**
     * 列名随 NameConversion 解析：下划线口径（生产）键为 totp_secret 等物理列名，驼峰键不互串
     */
    @Test
    void buildWhitelistFollowsNameConversion() {
        var whitelist = PlatformEncryptedColumnRegistry.buildWhitelist(
                new UnderlinedNameConversion(), PlatformEntityIndex.ENCRYPTED_COLUMNS);
        assertEquals(13, whitelist.size());
        assertEquals(EncryptType.AES, whitelist.get("sys_user.totp_secret").encryptType());
        assertEquals(32, whitelist.get("sys_user.totp_secret").plainLength(), "声明明文长不随列名转换口径变化");
        assertEquals(EncryptType.AES, whitelist.get("sys_comp.domain_user_name").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_datasource.jdbc_url").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_ai_model.api_key").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_api.draft_definition").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_api.flow_definition").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_dynamic_api_version.definition").encryptType());
        assertEquals(EncryptType.AES, whitelist.get("sys_task.flow_definition").encryptType());
        assertNull(whitelist.get("sys_user.totpsecret"), "下划线口径下驼峰键不应命中");
    }

    /**
     * 显式列名优先于 NameConversion：@TableColumn.name / @Column.value 解析出的列名原样入键
     */
    @Test
    void buildWhitelistUsesExplicitColumnName() {
        var columns = List.of(new PlatformEntityIndex.EncryptedColumn(
                SysUserEntity.class.getName(), "sys_user", "totpSecret", "secret_col", EncryptType.AES, 16));
        var whitelist = PlatformEncryptedColumnRegistry.buildWhitelist(new UnderlinedNameConversion(), columns);
        assertEquals(Map.of("sys_user.secret_col", new PlatformEncryptedColumn("secret_col", EncryptType.AES, 16)),
                whitelist);
    }

    /**
     * 重复描述幂等：同一「表+列」多次出现不产生重复键，保留首个条目
     */
    @Test
    void buildWhitelistKeepsFirstOfDuplicatedColumns() {
        var column = new PlatformEntityIndex.EncryptedColumn(
                SysUserEntity.class.getName(), "sys_user", "totpSecret", "", EncryptType.AES, 32);
        var whitelist = PlatformEncryptedColumnRegistry.buildWhitelist(null, List.of(column, column));
        assertEquals(Map.of("sys_user.totpsecret", new PlatformEncryptedColumn("totpSecret", EncryptType.AES, 32)),
                whitelist);
    }

    /**
     * 陈旧描述跳过与运行期兜底：描述引用的实体类不可加载时忽略该描述；easy-query 已加载实体
     * （以兜底类集合模拟）补充编译期未覆盖的实体
     */
    @Test
    void buildWhitelistSkipsDeadDescriptorsAndMergesFallbackEntities() {
        var dead = new PlatformEntityIndex.EncryptedColumn(
                "com.example.MissingEntity", "demo_table", "secretField", "", EncryptType.AES, 16);
        var whitelist = PlatformEncryptedColumnRegistry.buildWhitelist(new UnderlinedNameConversion(),
                List.of(dead), List.of(SysUserEntity.class));
        assertEquals(Map.of("sys_user.totp_secret", new PlatformEncryptedColumn("totp_secret", EncryptType.AES, 32)),
                whitelist);
    }

    /**
     * 查询 API：大小写不敏感、命中携带声明明文长、未命中与空参返回 null（反射注入快照，绕过启动构建依赖）
     *
     * @throws Exception 反射注入快照失败
     */
    @Test
    void platformEncryptedColumnQueryIsCaseInsensitiveAndNullSafe() throws Exception {
        var registry = new PlatformEncryptedColumnRegistry();
        var field = PlatformEncryptedColumnRegistry.class.getDeclaredField("whitelist");
        field.setAccessible(true);
        field.set(registry, Map.of("sys_user.totp_secret", new PlatformEncryptedColumn("totp_secret", EncryptType.AES, 32)));
        assertEquals(EncryptType.AES, registry.platformEncryptType("SYS_USER", "TOTP_SECRET"));
        assertEquals(EncryptType.AES, registry.platformEncryptType("sys_user", "totp_secret"));
        assertEquals(32, registry.platformEncryptedColumn("sys_user", "TOTP_SECRET").plainLength());
        assertEquals("totp_secret", registry.platformEncryptedColumn("SYS_USER", "TOTP_SECRET").column());
        assertNull(registry.platformEncryptedColumn("sys_user", "name"));
        assertNull(registry.platformEncryptedColumn(null, "totp_secret"));
        assertNull(registry.platformEncryptedColumn("sys_user", null));
        assertNull(registry.platformEncryptedColumn("", ""));
    }

    /**
     * 生成类产物钉子：编译期实体索引含全部平台加密实体，且为全量 @Table 实体（非仅加密列实体）
     */
    @Test
    void platformEntityIndexCoversAllTableEntities() {
        assertTrue(PlatformEntityIndex.ENTITY_NAMES.containsAll(List.of(
                        SysUserEntity.class.getName(), SysAdminEntity.class.getName(), SysCompEntity.class.getName(),
                        SysDynamicDataSourceEntity.class.getName(), SysAiModelEntity.class.getName(), SysDyApiEntity.class.getName())),
                "实体索引应含全部平台加密实体");
        assertTrue(PlatformEntityIndex.ENTITY_NAMES.contains(SysDeptEntity.class.getName()),
                "实体索引应为全部 @Table 实体而非仅加密列实体（部门表无加密列）");
        assertTrue(PlatformEntityIndex.ENCRYPTED_COLUMNS_COMPLETE,
                "全量构建产物的加密列描述应标记为覆盖全部实体");
    }

    /**
     * 编译期加密列描述与实体注解解析的一致性钉子：防止 APT 扫描口径（继承链覆盖、显式列名、策略映射、
     * 明文长回落）与实体声明漂移。
     */
    @Test
    void generatedEncryptedColumnsMatchEntityAnnotations() {
        var nameConversion = new UnderlinedNameConversion();
        for (var entity : ENCRYPTED_ENTITIES) {
            var expected = DynamicTableFacade.platformEncryptedColumns(nameConversion, entity);
            var actual = new ArrayList<PlatformEncryptedColumn>();
            var seen = new HashSet<String>();
            for (var column : PlatformEntityIndex.ENCRYPTED_COLUMNS) {
                if (!entity.getName().equals(column.entityName())) {
                    continue;
                }
                var columnName = column.explicitColumnName().isEmpty()
                        ? nameConversion.convert(column.fieldName())
                        : column.explicitColumnName();
                if (seen.add(columnName.toLowerCase(Locale.ROOT))) {
                    actual.add(new PlatformEncryptedColumn(columnName, column.encryptType(), column.plainLength()));
                }
            }
            assertEquals(expected, actual, "实体[" + entity.getSimpleName() + "]编译期加密列描述与注解解析不一致");
        }
    }
}
