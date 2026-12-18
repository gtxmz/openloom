package com.openloom.core.startup;

import com.openloom.core.domain.api.SysApiClientEntity;
import com.openloom.core.domain.api.SysApiConfigEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizModule.SysBizModuleEntity;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.domain.config.ConfigControlType;
import com.openloom.core.domain.config.SysConfigEntity;
import com.openloom.core.domain.dict.SysDictEntity;
import com.openloom.core.domain.dict.SysDictItemEntity;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigEntity;
import com.openloom.core.domain.menu.MenuPlatform;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.domain.user.SysAdminEntity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 种子数据导入器的纯逻辑单测（不连接数据库）：覆盖清单解析、白名单与种子表元数据登记、自然键判存筛选、
 * 结构性引用校验、行转换与安全加固。
 * <p>整表判存（仅空库导入）、按自然键查库补齐、引用目标id查库、失败整表事务回滚等数据库路径仍通过手工 E2E 验证。</p>
 */
class SeedDataInitializerTest {

    /**
     * 清单解析保持声明顺序（顺序即导入顺序）
     */
    @Test
    void manifestKeepsDeclaredOrder() {
        var manifest = SeedDataInitializer.parseManifest("""
                {"description": "d", "files": ["b.json", "a.json"]}
                """);
        assertEquals("d", manifest.description());
        assertEquals(List.of("b.json", "a.json"), manifest.files());
    }

    /**
     * 清单中的文件名含路径穿越时必须拒绝
     */
    @Test
    void manifestRejectsPathTraversal() {
        var json = SeedDataInitializer.readResourceText("seed-test/manifest-invalid-file-name.json");
        var ex = assertThrows(IllegalStateException.class, () -> SeedDataInitializer.parseManifest(json));
        assertTrue(ex.getMessage().contains("../escape.json"));
    }

    /**
     * 清单中的空文件名必须拒绝
     */
    @Test
    void manifestRejectsEmptyFileName() {
        var ex = assertThrows(IllegalStateException.class,
                () -> SeedDataInitializer.parseManifest("{\"files\": [\"\"]}"));
        assertTrue(ex.getMessage().contains("空文件名"));
    }

    /**
     * 清单未声明文件时解析为空列表（主流程据此跳过导入）
     */
    @Test
    void manifestWithEmptyFiles() {
        var manifest = SeedDataInitializer.parseManifest("{\"files\": []}");
        assertTrue(manifest.files().isEmpty());
    }

    /**
     * 清单文件缺失时读取资源直接失败
     */
    @Test
    void missingResourceFails() {
        var ex = assertThrows(IllegalStateException.class,
                () -> SeedDataInitializer.readResourceText("seed-test/not-exists.json"));
        assertTrue(ex.getMessage().contains("种子数据资源不存在"));
    }

    /**
     * 数据文件解析后可正确转换枚举、布尔、嵌套数组，并为审计实体补齐创建时间
     */
    @Test
    void tableFileParsesEnumBooleanAndNestedArray() {
        var json = """
                {"table":"sys_config","entity":"com.openloom.core.domain.config.SysConfigEntity","rows":[
                  {"key":"demo.number","value":"1","name":"数字参数","controlType":"NUMBER","numberStep":1,"required":true},
                  {"key":"demo.select","value":"a","name":"下拉参数","controlType":"SELECT","buildIn":false,
                   "selectOptions":[{"label":"示例A","value":"a"},{"label":"示例B","value":"b"}]}
                ]}
                """;
        var tableFile = SeedDataInitializer.parseTableFile(json, "sys_config.json");
        assertEquals("sys_config", tableFile.table());
        var entityClass = SeedDataInitializer.requireAllowedEntity(tableFile.table(), tableFile.entity(), "sys_config.json");
        assertEquals(SysConfigEntity.class, entityClass);
        var numberRow = (SysConfigEntity) SeedDataInitializer.toEntity(tableFile, entityClass, tableFile.rows().getFirst(), 1);
        assertEquals(ConfigControlType.NUMBER, numberRow.getControlType());
        assertEquals(Short.valueOf((short) 1), numberRow.getNumberStep());
        assertTrue(numberRow.getRequired());
        assertNotNull(numberRow.getCreateTime());
        var selectRow = (SysConfigEntity) SeedDataInitializer.toEntity(tableFile, entityClass, tableFile.rows().get(1), 2);
        assertEquals(ConfigControlType.SELECT, selectRow.getControlType());
        assertFalse(selectRow.getBuildIn());
        assertEquals(2, selectRow.getSelectOptions().size());
        assertEquals("示例A", selectRow.getSelectOptions().getFirst().getLabel());
    }

    /**
     * 白名单外的表必须拒绝
     */
    @Test
    void tableOutsideWhitelistRejected() {
        var json = SeedDataInitializer.readResourceText("seed-test/table-outside-whitelist.json");
        var tableFile = SeedDataInitializer.parseTableFile(json, "table-outside-whitelist.json");
        var ex = assertThrows(IllegalStateException.class, () -> SeedDataInitializer.requireAllowedEntity(
                tableFile.table(), tableFile.entity(), "table-outside-whitelist.json"));
        assertTrue(ex.getMessage().contains("白名单"));
    }

    /**
     * 数据文件声明的实体与表不匹配时必须拒绝
     */
    @Test
    void entityMismatchRejected() {
        var ex = assertThrows(IllegalStateException.class, () -> SeedDataInitializer.requireAllowedEntity(
                "sys_comp", "com.openloom.core.domain.menu.SysMenuEntity", "x.json"));
        assertTrue(ex.getMessage().contains("不一致"));
    }

    /**
     * 单文件行数超过上限时必须拒绝
     */
    @Test
    void rowCountLimitEnforced() {
        var rows = IntStream.rangeClosed(1, 50_001).mapToObj(i -> "{}").collect(Collectors.joining(","));
        var json = "{\"table\":\"sys_comp\",\"rows\":[" + rows + "]}";
        var ex = assertThrows(IllegalStateException.class, () -> SeedDataInitializer.parseTableFile(json, "big.json"));
        assertTrue(ex.getMessage().contains("50000"));
    }

    /**
     * 多租户实体缺少 compId 时必须拒绝（启动期没有登录态可回填）
     */
    @Test
    void compEntityWithoutCompIdFails() {
        var json = SeedDataInitializer.readResourceText("seed-test/table-api-client-missing-compid.json");
        var tableFile = SeedDataInitializer.parseTableFile(json, "table-api-client-missing-compid.json");
        var entityClass = SeedDataInitializer.requireAllowedEntity(
                tableFile.table(), tableFile.entity(), "table-api-client-missing-compid.json");
        assertEquals(SysApiClientEntity.class, entityClass);
        var ex = assertThrows(IllegalArgumentException.class,
                () -> SeedDataInitializer.toEntity(tableFile, entityClass, tableFile.rows().getFirst(), 1));
        assertTrue(ex.getMessage().contains("compId"));
    }

    /**
     * 非审计实体（超管表）不经过主键拦截器托管，未指定 id 时直接报错
     */
    @Test
    void adminWithoutIdFails() {
        var tableFile = SeedDataInitializer.parseTableFile(
                "{\"table\":\"sys_admin\",\"rows\":[{\"account\":\"demo\"}]}", "sys_admin.json");
        var entityClass = SeedDataInitializer.requireAllowedEntity(tableFile.table(), tableFile.entity(), "sys_admin.json");
        assertEquals(SysAdminEntity.class, entityClass);
        var ex = assertThrows(IllegalArgumentException.class,
                () -> SeedDataInitializer.toEntity(tableFile, entityClass, tableFile.rows().getFirst(), 1));
        assertTrue(ex.getMessage().contains("id"));
    }

    /**
     * 显式指定的 id 按指定值保留（字符串形态的 id 转为 Long）
     */
    @Test
    void adminWithExplicitIdConverts() {
        var tableFile = SeedDataInitializer.parseTableFile(
                "{\"table\":\"sys_admin\",\"rows\":[{\"id\":\"9001\",\"account\":\"demo\",\"salt\":\"bcrypt\"}]}", "sys_admin.json");
        var entityClass = SeedDataInitializer.requireAllowedEntity(tableFile.table(), tableFile.entity(), "sys_admin.json");
        var admin = (SysAdminEntity) SeedDataInitializer.toEntity(tableFile, entityClass, tableFile.rows().getFirst(), 1);
        assertEquals(9001L, admin.getId().longValue());
        assertEquals("bcrypt", admin.getSalt());
    }

    /**
     * dev 环境下超管种子的强制改密被取消；非 dev 环境沿用种子文件中的值
     */
    @Test
    void adminMustChangePwdForcedFalseOnlyInDevEnv() {
        var tableFile = SeedDataInitializer.parseTableFile(
                "{\"table\":\"sys_admin\",\"rows\":[{\"id\":\"9002\",\"account\":\"demo\",\"salt\":\"bcrypt\",\"mustChangePwd\":true}]}",
                "sys_admin.json");
        var entityClass = SeedDataInitializer.requireAllowedEntity(tableFile.table(), tableFile.entity(), "sys_admin.json");
        var row = tableFile.rows().getFirst();

        var devAdmin = (SysAdminEntity) SeedDataInitializer.toEntity(tableFile, entityClass, row, 1, true);
        assertFalse(devAdmin.getMustChangePwd());

        var admin = (SysAdminEntity) SeedDataInitializer.toEntity(tableFile, entityClass, row, 1, false);
        assertTrue(admin.getMustChangePwd());
    }

    /**
     * 行内指定的 createBy/createIp 必须被移除，创建时间由导入器补齐
     */
    @Test
    void createByAndCreateIpRemoved() {
        var json = SeedDataInitializer.readResourceText("seed-test/table-comp-with-audit.json");
        var tableFile = SeedDataInitializer.parseTableFile(json, "table-comp-with-audit.json");
        var entityClass = SeedDataInitializer.requireAllowedEntity(
                tableFile.table(), tableFile.entity(), "table-comp-with-audit.json");
        var company = (SysCompEntity) SeedDataInitializer.toEntity(tableFile, entityClass, tableFile.rows().getFirst(), 1);
        assertNull(company.getCreateBy());
        assertNull(company.getCreateIp());
        assertNotNull(company.getCreateTime());
    }

    /**
     * 行转换失败时异常信息必须包含文件、表与行号
     */
    @Test
    void rowErrorMessageContainsRowNumber() {
        var tableFile = SeedDataInitializer.parseTableFile("""
                {"table":"sys_api_client","rows":[
                  {"compId":"1","name":"ok"},
                  {"name":"bad"}
                ]}
                """, "api-client.json");
        var entityClass = SeedDataInitializer.requireAllowedEntity(
                tableFile.table(), tableFile.entity(), "api-client.json");
        var ex = assertThrows(IllegalStateException.class,
                () -> SeedDataInitializer.toEntities(tableFile, entityClass, "api-client.json"));
        assertTrue(ex.getMessage().contains("api-client.json"));
        assertTrue(ex.getMessage().contains("sys_api_client"));
        assertTrue(ex.getMessage().contains("第2行"));
    }

    /**
     * 安全类参数前缀判定
     */
    @Test
    void sensitiveConfigKeyDetected() {
        assertTrue(SeedDataInitializer.isSensitiveConfigKey("open-loom.login.token.timeout"));
        assertTrue(SeedDataInitializer.isSensitiveConfigKey("open-loom.captcha.enabled"));
        assertTrue(SeedDataInitializer.isSensitiveConfigKey("open-loom.ratelimit.login.ip-capacity"));
        assertTrue(SeedDataInitializer.isSensitiveConfigKey("open-loom.risk.enabled"));
        assertTrue(SeedDataInitializer.isSensitiveConfigKey("open-loom.proxy.ip.list"));
        assertFalse(SeedDataInitializer.isSensitiveConfigKey("demo.system.title"));
        assertFalse(SeedDataInitializer.isSensitiveConfigKey(null));
    }

    /**
     * 正式区（配置冻结）下，配置同步清单内的表必须跳过种子导入（只能由测试区同步写入）
     */
    @Test
    void frozenDeploymentSkipsSyncObjectTables() {
        assertTrue(SeedDataInitializer.skipOnFrozen(true, SysDictEntity.class));
        assertTrue(SeedDataInitializer.skipOnFrozen(true, SysDictItemEntity.class));
        assertTrue(SeedDataInitializer.skipOnFrozen(true, SysBizModuleEntity.class));
        assertTrue(SeedDataInitializer.skipOnFrozen(true, SysBusinessEntity.class));
        assertTrue(SeedDataInitializer.skipOnFrozen(true, SysBizDataModelEntity.class));
        assertTrue(SeedDataInitializer.skipOnFrozen(true, SysBizDataModelFieldEntity.class));
    }

    /**
     * 非同步对象的表在正式区照常导入；非正式区（未冻结）全部照常导入
     */
    @Test
    void frozenDeploymentKeepsNonSyncObjectTables() {
        assertFalse(SeedDataInitializer.skipOnFrozen(true, SysMenuEntity.class));
        assertFalse(SeedDataInitializer.skipOnFrozen(true, SysAdminEntity.class));
        assertFalse(SeedDataInitializer.skipOnFrozen(true, SysConfigEntity.class));
        assertFalse(SeedDataInitializer.skipOnFrozen(false, SysDictEntity.class));
        assertFalse(SeedDataInitializer.skipOnFrozen(false, SysBizModuleEntity.class));
    }

    /**
     * classpath 内置的种子文件覆盖白名单全部 15 张表，且每张表都能解析并转换成功
     */
    @Test
    void demoSeedFilesCoverAllTables() {
        var manifest = SeedDataInitializer.parseManifest(SeedDataInitializer.readResourceText("seed/manifest.json"));
        var tables = new ArrayList<String>();
        for (var fileName : manifest.files()) {
            var tableFile = SeedDataInitializer.parseTableFile(
                    SeedDataInitializer.readResourceText("seed/" + fileName), fileName);
            var entityClass = SeedDataInitializer.requireAllowedEntity(
                    tableFile.table(), tableFile.entity(), fileName);
            var entities = SeedDataInitializer.toEntities(tableFile, entityClass, fileName);
            //sys_task 内置任务已由代码任务「每日集中清理」统一执行，种子文件有意为空
            if (!"sys_task".equals(tableFile.table())) {
                assertFalse(entities.isEmpty(), fileName + " 未提供示例行");
            }
            tables.add(tableFile.table());
        }
        assertEquals(List.of("sys_comp", "sys_config", "sys_dynamic_page", "sys_menu", "sys_biz_module", "sys_business",
                "sys_dict", "sys_dict_item", "sys_biz_data_model", "sys_biz_data_model_field",
                "sys_api_client", "sys_api_config", "sys_task", "sys_dynamic_datasource_config", "sys_admin"), tables);
    }

    /**
     * 基线补齐：库中已存在的自然键对应行必须剔除，只保留缺失行
     */
    @Test
    void filterMissingRemovesRowsAlreadyInDatabase() {
        var existingRow = configRow("demo.exists");
        var missingRow = configRow("demo.missing");
        Set<List<Object>> existingKeys = Set.of(List.of("demo.exists"));
        var pending = SeedDataInitializer.filterMissing(List.of(existingRow, missingRow), List.of("key"), existingKeys);
        assertEquals(1, pending.size());
        assertSame(missingRow, pending.getFirst());
    }

    /**
     * 基线补齐：库中无任何已存在键时全部种子行都待补齐，且保持声明顺序
     */
    @Test
    void filterMissingKeepsAllRowsWhenDatabaseEmpty() {
        var first = configRow("demo.a");
        var second = configRow("demo.b");
        var pending = SeedDataInitializer.filterMissing(List.of(first, second), List.of("key"), Set.of());
        assertEquals(2, pending.size());
        assertSame(first, pending.get(0));
        assertSame(second, pending.get(1));
    }

    /**
     * 基线补齐：种子内自身重复的自然键只保留第一条，避免同批插入撞键
     */
    @Test
    void filterMissingKeepsFirstOfDuplicateSeedKeys() {
        var first = configRow("demo.dup");
        first.setName("第一条");
        var second = configRow("demo.dup");
        second.setName("第二条");
        var pending = SeedDataInitializer.filterMissing(List.of(first, second), List.of("key"), Set.of());
        assertEquals(1, pending.size());
        assertSame(first, pending.getFirst());
    }

    /**
     * 自然键读取：复合键严格按登记顺序取值（modelId 为 Long，fieldKey 为 String）
     */
    @Test
    void naturalKeyOfReadsCompositeKeyInDeclaredOrder() {
        var field = new SysBizDataModelFieldEntity();
        field.setModelId(100L);
        field.setFieldKey("amount");
        assertEquals(List.of(100L, "amount"), SeedDataInitializer.naturalKeyOf(field, List.of("modelId", "fieldKey")));
        assertEquals(List.of("amount", 100L), SeedDataInitializer.naturalKeyOf(field, List.of("fieldKey", "modelId")));
    }

    /**
     * 自然键读取：枚举键取到枚举常量本身（菜单 platform 为 MenuPlatform）
     */
    @Test
    void naturalKeyOfReadsEnumKey() {
        var menu = new SysMenuEntity();
        menu.setPlatform(MenuPlatform.MOBILE);
        menu.setName("移动端菜单");
        var key = SeedDataInitializer.naturalKeyOf(menu, List.of("platform", "name"));
        assertEquals(List.of(MenuPlatform.MOBILE, "移动端菜单"), key);
        assertSame(MenuPlatform.MOBILE, key.getFirst());
    }

    /**
     * 自然键读取：属性为 null 时键值保留 null 且不抛异常（弱键行同样参与判存）
     */
    @Test
    void naturalKeyOfKeepsNullValue() {
        var menu = new SysMenuEntity();
        var key = SeedDataInitializer.naturalKeyOf(menu, List.of("platform", "name"));
        assertEquals(2, key.size());
        assertNull(key.get(0));
        assertNull(key.get(1));
        assertEquals(Arrays.asList(null, null), key);
    }

    /**
     * 结构性引用：目标行存在时引用闭合，返回空列表
     */
    @Test
    void danglingReferencesEmptyWhenTargetExists() {
        var menu = new SysMenuEntity();
        menu.setParentId(10L);
        var references = Map.<String, Class<?>>of("parentId", SysMenuEntity.class);
        var existingIds = Map.<Class<?>, Set<Object>>of(SysMenuEntity.class, Set.of(10L));
        assertTrue(SeedDataInitializer.danglingReferences(menu, references, existingIds).isEmpty());
    }

    /**
     * 结构性引用：目标行缺失时返回悬空描述，含属性名、引用值与目标实体 SimpleName
     */
    @Test
    void danglingReferencesDescribesMissingTarget() {
        var menu = new SysMenuEntity();
        menu.setParentId(99L);
        var references = Map.<String, Class<?>>of("parentId", SysMenuEntity.class);
        var existingIds = Map.<Class<?>, Set<Object>>of(SysMenuEntity.class, Set.of(10L));
        var dangling = SeedDataInitializer.danglingReferences(menu, references, existingIds);
        assertEquals(1, dangling.size());
        assertEquals("parentId=99→SysMenuEntity", dangling.getFirst());
    }

    /**
     * 结构性引用：引用值为 null 视为未使用，跳过校验（顶级菜单 parentId 为空）
     */
    @Test
    void danglingReferencesSkipsNullReference() {
        var menu = new SysMenuEntity();
        menu.setParentId(null);
        var references = Map.<String, Class<?>>of("parentId", SysMenuEntity.class);
        assertTrue(SeedDataInitializer.danglingReferences(menu, references, Map.of()).isEmpty());
    }

    /**
     * 结构性引用：目标实体类型未出现在 existingIds 中时按空集合处理，判为悬空
     */
    @Test
    void danglingReferencesTreatsUnknownTargetTypeAsEmpty() {
        var business = new SysBusinessEntity();
        business.setModuleId(5L);
        var references = Map.<String, Class<?>>of("moduleId", SysBizModuleEntity.class);
        var existingIds = Map.<Class<?>, Set<Object>>of(SysMenuEntity.class, Set.of(5L));
        var dangling = SeedDataInitializer.danglingReferences(business, references, existingIds);
        assertEquals(List.of("moduleId=5→SysBizModuleEntity"), dangling);
    }

    /**
     * 白名单登记：10 张基线表的导入策略与自然键必须与约定一致（自然键顺序即判存顺序）
     */
    @Test
    void baselineTablesRegisterModeAndNaturalKey() {
        assertBaseline("sys_config", SysConfigEntity.class, "key");
        assertBaseline("sys_menu", SysMenuEntity.class, "id");
        assertBaseline("sys_biz_module", SysBizModuleEntity.class, "name");
        assertBaseline("sys_business", SysBusinessEntity.class, "name");
        assertBaseline("sys_dict", SysDictEntity.class, "compId", "code");
        assertBaseline("sys_dict_item", SysDictItemEntity.class, "dictId", "value");
        assertBaseline("sys_biz_data_model", SysBizDataModelEntity.class, "code");
        assertBaseline("sys_biz_data_model_field", SysBizDataModelFieldEntity.class, "modelId", "fieldKey");
        assertBaseline("sys_task", SysTaskEntity.class, "name");
        assertBaseline("sys_dynamic_datasource_config", SysDynamicDataSourceConfigEntity.class, "dbTypeName");
    }

    /**
     * 白名单登记：4 张仅空库导入表不登记自然键与结构性引用
     */
    @Test
    void freshOnlyTablesRegisterModeWithoutNaturalKey() {
        assertFreshOnly("sys_comp", SysCompEntity.class);
        assertFreshOnly("sys_api_client", SysApiClientEntity.class);
        assertFreshOnly("sys_api_config", SysApiConfigEntity.class);
        assertFreshOnly("sys_admin", SysAdminEntity.class);
    }

    /**
     * 白名单登记：有结构性引用的基线表必须登记正确的引用属性与目标实体，其余基线表引用为空
     */
    @Test
    void baselineTablesRegisterStructuralReferences() {
        assertEquals(Map.of("parentId", SysMenuEntity.class), seedOf("sys_menu", SysMenuEntity.class).references());
        assertEquals(Map.of("moduleId", SysBizModuleEntity.class), seedOf("sys_business", SysBusinessEntity.class).references());
        assertEquals(Map.of("businessId", SysBusinessEntity.class),
                seedOf("sys_biz_data_model", SysBizDataModelEntity.class).references());
        assertEquals(Map.of("modelId", SysBizDataModelEntity.class),
                seedOf("sys_biz_data_model_field", SysBizDataModelFieldEntity.class).references());
        assertEquals(Map.of("compId", SysCompEntity.class), seedOf("sys_dict", SysDictEntity.class).references());
        assertEquals(Map.of("dictId", SysDictEntity.class),
                seedOf("sys_dict_item", SysDictItemEntity.class).references());
        assertTrue(seedOf("sys_config", SysConfigEntity.class).references().isEmpty());
    }

    /**
     * requireAllowedEntity 委托 requireAllowedTable 后仍返回白名单实体类型，实体不一致与表越界照旧拒绝
     */
    @Test
    void requireAllowedEntityStillReturnsWhitelistedEntity() {
        var expected = Map.<String, Class<?>>ofEntries(
                Map.entry("sys_comp", SysCompEntity.class),
                Map.entry("sys_config", SysConfigEntity.class),
                Map.entry("sys_menu", SysMenuEntity.class),
                Map.entry("sys_biz_module", SysBizModuleEntity.class),
                Map.entry("sys_business", SysBusinessEntity.class),
                Map.entry("sys_dict", SysDictEntity.class),
                Map.entry("sys_dict_item", SysDictItemEntity.class),
                Map.entry("sys_biz_data_model", SysBizDataModelEntity.class),
                Map.entry("sys_biz_data_model_field", SysBizDataModelFieldEntity.class),
                Map.entry("sys_api_client", SysApiClientEntity.class),
                Map.entry("sys_api_config", SysApiConfigEntity.class),
                Map.entry("sys_task", SysTaskEntity.class),
                Map.entry("sys_dynamic_datasource_config", SysDynamicDataSourceConfigEntity.class),
                Map.entry("sys_admin", SysAdminEntity.class));
        for (var entry : expected.entrySet()) {
            var table = entry.getKey();
            var entity = entry.getValue();
            var fileName = table + ".json";
            assertEquals(entity, SeedDataInitializer.requireAllowedEntity(table, entity.getName(), fileName));
            assertEquals(entity, SeedDataInitializer.requireAllowedEntity(table, null, fileName));
            assertSame(entity, SeedDataInitializer.requireAllowedTable(table, entity.getName(), fileName).entity());
        }
        var mismatch = assertThrows(IllegalStateException.class, () -> SeedDataInitializer.requireAllowedEntity(
                "sys_menu", SysConfigEntity.class.getName(), "x.json"));
        assertTrue(mismatch.getMessage().contains("不一致"));
        var outside = assertThrows(IllegalStateException.class, () -> SeedDataInitializer.requireAllowedEntity(
                "sys_user", null, "x.json"));
        assertTrue(outside.getMessage().contains("白名单"));
    }

    /**
     * 判存键性质：仅单属性 id 视为主键判存（须含已逻辑删除行），业务键与复合键一律按有效行判存
     */
    @Test
    void byPrimaryKeyRecognizesSingleIdKey() {
        assertTrue(SeedDataInitializer.byPrimaryKey(List.of("id")));
        assertFalse(SeedDataInitializer.byPrimaryKey(List.of("key")));
        assertFalse(SeedDataInitializer.byPrimaryKey(List.of("dbTypeName")));
        assertFalse(SeedDataInitializer.byPrimaryKey(List.of("modelId", "fieldKey")));
        assertFalse(SeedDataInitializer.byPrimaryKey(List.of("id", "name")));
        assertFalse(SeedDataInitializer.byPrimaryKey(List.of()));
    }

    /**
     * 白名单登记：只有菜单按主键判存，其余 9 张基线表按业务自然键判存（已删除的同名行不挡住补齐）
     */
    @Test
    void onlyMenuJudgesByPrimaryKey() {
        assertTrue(SeedDataInitializer.byPrimaryKey(seedOf("sys_menu", SysMenuEntity.class).naturalKey()));
        var businessKeyTables = Map.<String, Class<?>>ofEntries(
                Map.entry("sys_config", SysConfigEntity.class),
                Map.entry("sys_biz_module", SysBizModuleEntity.class),
                Map.entry("sys_business", SysBusinessEntity.class),
                Map.entry("sys_dict", SysDictEntity.class),
                Map.entry("sys_dict_item", SysDictItemEntity.class),
                Map.entry("sys_biz_data_model", SysBizDataModelEntity.class),
                Map.entry("sys_biz_data_model_field", SysBizDataModelFieldEntity.class),
                Map.entry("sys_task", SysTaskEntity.class),
                Map.entry("sys_dynamic_datasource_config", SysDynamicDataSourceConfigEntity.class));
        for (var entry : businessKeyTables.entrySet()) {
            var seed = seedOf(entry.getKey(), entry.getValue());
            assertFalse(SeedDataInitializer.byPrimaryKey(seed.naturalKey()), entry.getKey());
        }
    }

    /**
     * 造一行系统参数种子实体（自然键为 key）
     */
    private static SysConfigEntity configRow(String key) {
        var config = new SysConfigEntity();
        config.setKey(key);
        return config;
    }

    /**
     * 读取白名单登记的种子表元数据
     */
    private static SeedDataInitializer.SeedTable seedOf(String table, Class<?> entity) {
        return SeedDataInitializer.requireAllowedTable(table, entity.getName(), table + ".json");
    }

    /**
     * 断言基线表的实体、导入策略与自然键登记
     */
    private static void assertBaseline(String table, Class<?> entity, String... keyFields) {
        var seed = seedOf(table, entity);
        assertSame(entity, seed.entity());
        assertEquals(SeedDataInitializer.SeedMode.BASELINE, seed.mode());
        assertEquals(List.of(keyFields), seed.naturalKey());
    }

    /**
     * 断言仅空库导入表的实体与策略登记（无自然键、无结构性引用）
     */
    private static void assertFreshOnly(String table, Class<?> entity) {
        var seed = seedOf(table, entity);
        assertSame(entity, seed.entity());
        assertEquals(SeedDataInitializer.SeedMode.FRESH_ONLY, seed.mode());
        assertTrue(seed.naturalKey().isEmpty());
        assertTrue(seed.references().isEmpty());
    }
}
