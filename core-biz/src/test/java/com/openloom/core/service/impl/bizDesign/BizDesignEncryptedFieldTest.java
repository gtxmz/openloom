package com.openloom.core.service.impl.bizDesign;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldDTO;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizDesign.ViewBranch;
import com.openloom.core.domain.bizDesign.ViewColumn;
import com.openloom.core.domain.bizDesign.ViewColumnSource;
import com.openloom.core.domain.bizDesign.ViewConfig;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.support.UnsafeAllocator;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PlatformEncryptedColumn;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.PlatformEncryptedColumnRegistry;

/**
 * 平台加密列在导入/刷新/视图对账/字段保存链路上的行为钉子（BizDesignService 拆分类）。
 *
 * <p>钉住四组口径：①视图配置态直通引用的命中判定——输出列必须在每个分支都是源列直通
 * （kind=column 且源列命中白名单）且各分支策略一致才标记，条目明文长取各直通分支最大值（未声明分支不参与），
 * 常量/未命中/策略混排一律不标记，手写态与空分支返回空；②字段行对账三分支——从未配置（空）收敛为
 * 平台口径与明文长、显式配置过（含 NONE）人工优先、同源已配不重复写；③导入规格的明文长口径——
 * 实体声明明文长优先（不再看物理列长）、未声明才按物理长反推（跨 TEXT 上限的类型按明文长重判）、
 * 非放大值 fail-open 保留物理口径；④平台加密列长度归一——声明值直接收敛（用户改动一律归一回声明），
 * 未声明时无数据源 fail-open 不阻断保存。</p>
 *
 * <p>项目无 Mockito：JDK 动态代理桩 + 反射注入/直调（先例 LoginSecurityMonitorAudienceTest）；
 * 被测实现位于包内协作类（DbView/Model），ImportFieldSpec 为 BizDesignTypes 内 record，
 * 经反射构造与访问器断言。</p>
 */
class BizDesignEncryptedFieldTest {

    /**
     * 测试白名单（物理列名下划线口径，与生产 NameConversion 解析一致）：sys_user/sys_admin 的
     * totp_secret（AES，声明明文长 32）、sys_token_policy 的 token_value（TOKEN，未声明长度）
     */
    private static final Map<String, PlatformEncryptedColumn> WHITELIST = Map.of(
            "sys_user.totp_secret", new PlatformEncryptedColumn("totp_secret", EncryptType.AES, 32),
            "sys_admin.totp_secret", new PlatformEncryptedColumn("totp_secret", EncryptType.AES, 32),
            "sys_token_policy.token_value", new PlatformEncryptedColumn("token_value", EncryptType.TOKEN, null));

    @Test
    void viewPassthroughRequiresAllBranchesHitWithSameStrategy() throws Exception {
        var service = fixture(null, WHITELIST);
        //场景A：双分支直通同名 AES 列命中，普通列不命中
        var hit = viewMap(service, viewModel(
                List.of(viewColumn("totp_secret"), viewColumn("account")),
                List.of(branch("sys_user", Map.of("totp_secret", columnSource("totp_secret"),
                                "account", columnSource("account"))),
                        branch("sys_admin", Map.of("totp_secret", columnSource("totp_secret"),
                                "account", columnSource("account"))))));
        assertEquals(EncryptType.AES, hit.get("totp_secret").encryptType());
        assertEquals(32, hit.get("totp_secret").plainLength());
        assertFalse(hit.containsKey("account"));
        //场景B：某分支为常量映射（union all 混合来源）不命中
        var withConst = viewMap(service, viewModel(
                List.of(viewColumn("totp_secret")),
                List.of(branch("sys_user", Map.of("totp_secret", columnSource("totp_secret"))),
                        branch("sys_admin", Map.of("totp_secret", constSource())))));
        assertFalse(withConst.containsKey("totp_secret"));
        //场景C：分支间策略不一致（AES 列与 TOKEN 列合流）不命中
        var mixed = viewMap(service, viewModel(
                List.of(viewColumn("totp_secret")),
                List.of(branch("sys_user", Map.of("totp_secret", columnSource("totp_secret"))),
                        branch("sys_token_policy", Map.of("totp_secret", columnSource("token_value"))))));
        assertFalse(mixed.containsKey("totp_secret"));
        //场景D：源列未命中白名单不命中
        var miss = viewMap(service, viewModel(
                List.of(viewColumn("account")),
                List.of(branch("sys_user", Map.of("account", columnSource("account"))))));
        assertFalse(miss.containsKey("account"));
        //场景E：单分支直通 TOKEN 列标记为 TOKEN（策略跟随）
        var token = viewMap(service, viewModel(
                List.of(viewColumn("token_value")),
                List.of(branch("sys_token_policy", Map.of("token_value", columnSource("token_value"))))));
        assertEquals(EncryptType.TOKEN, token.get("token_value").encryptType());
    }

    @Test
    void viewPassthroughIsEmptyForHandwrittenAndEmptyBranches() throws Exception {
        var service = fixture(null, WHITELIST);
        //手写态：无 viewConfig 无识别
        var handwritten = new SysBizDataModelEntity();
        handwritten.setCode("v_handwritten");
        handwritten.setSourceType(BizDesignFieldConstants.SOURCE_TYPE_DB_VIEW);
        assertTrue(viewMap(service, handwritten).isEmpty());
        //配置态但无分支：无法证明直通，保守不标记
        assertTrue(viewMap(service, viewModel(List.of(viewColumn("totp_secret")), List.of())).isEmpty());
    }

    @Test
    void viewPassthroughTakesMaxDeclaredPlainLengthAcrossBranches() throws Exception {
        //两分支声明长度不一致（32 vs 64）：条目取最大值，保证 union all 容量上界
        var maxService = fixture(null, Map.of(
                "sys_user.totp_secret", new PlatformEncryptedColumn("totp_secret", EncryptType.AES, 32),
                "sys_admin.totp_secret", new PlatformEncryptedColumn("totp_secret", EncryptType.AES, 64)));
        var maxMap = viewMap(maxService, viewModel(
                List.of(viewColumn("totp_secret")),
                List.of(branch("sys_user", Map.of("totp_secret", columnSource("totp_secret"))),
                        branch("sys_admin", Map.of("totp_secret", columnSource("totp_secret"))))));
        assertEquals(EncryptType.AES, maxMap.get("totp_secret").encryptType());
        assertEquals(64, maxMap.get("totp_secret").plainLength());
        //混排（一声明一未声明）：未声明分支不参与最大取值
        var mixedService = fixture(null, Map.of(
                "sys_user.totp_secret", new PlatformEncryptedColumn("totp_secret", EncryptType.AES, 32),
                "sys_admin.totp_secret", new PlatformEncryptedColumn("totp_secret", EncryptType.AES, null)));
        var mixedMap = viewMap(mixedService, viewModel(
                List.of(viewColumn("totp_secret")),
                List.of(branch("sys_user", Map.of("totp_secret", columnSource("totp_secret"))),
                        branch("sys_admin", Map.of("totp_secret", columnSource("totp_secret"))))));
        assertEquals(32, mixedMap.get("totp_secret").plainLength());
        //全部未声明：明文长为 null
        var token = viewMap(fixture(null, WHITELIST), viewModel(
                List.of(viewColumn("token_value")),
                List.of(branch("sys_token_policy", Map.of("token_value", columnSource("token_value"))))));
        assertEquals(EncryptType.TOKEN, token.get("token_value").encryptType());
        assertNull(token.get("token_value").plainLength());
    }

    @Test
    void platformEncryptedColumnOfRoutesTableAndViewModelCases() throws Exception {
        var service = fixture(null, WHITELIST);
        //物理表模型：表名+列名忽略大小写命中，条目携带声明明文长
        var tableModel = new SysBizDataModelEntity();
        tableModel.setCode("sys_user");
        tableModel.setSourceType(BizDesignFieldConstants.SOURCE_TYPE_TABLE);
        var hit = platformColumnOf(service, tableModel, "TOTP_SECRET");
        assertEquals(EncryptType.AES, hit.encryptType());
        assertEquals(32, hit.plainLength());
        assertNull(platformColumnOf(service, tableModel, "account"));
        //视图模型：按配置态直通映射命中
        var viewModel = viewModel(List.of(viewColumn("totp_secret")),
                List.of(branch("sys_user", Map.of("totp_secret", columnSource("totp_secret")))));
        assertEquals(EncryptType.AES, platformColumnOf(service, viewModel, "totp_secret").encryptType());
    }

    @Test
    void importSpecsPreferDeclaredPlainLengthOverPhysicalFold() throws Exception {
        var service = modelFixture(null, WHITELIST);
        var columns = List.of(
                new PhysicalTableColumn("totp_secret", "varchar", 255, null, false, null, 1),
                new PhysicalTableColumn("domain_user_pwd", "varchar", 2704, null, true, null, 2),
                new PhysicalTableColumn("account", "varchar", 20, null, false, null, 3),
                new PhysicalTableColumn("odd_secret", "varchar", 206, null, true, null, 4));
        Function<String, PlatformEncryptedColumn> lookup = column -> switch (column) {
            case "totp_secret" -> new PlatformEncryptedColumn(column, EncryptType.AES, 32);
            case "domain_user_pwd", "odd_secret" -> new PlatformEncryptedColumn(column, EncryptType.AES, null);
            default -> null;
        };
        var specs = importSpecs(service, "sys_user", columns, lookup);
        assertEquals(4, specs.size());
        //声明明文长 32 优先：物理 255（存量宽列）不再参与反推，类型按明文长保持 TEXT
        assertEquals("TEXT", specField(specs.get(0), "type"));
        assertEquals(32, specField(specs.get(0), "length"));
        assertEquals("AES", specField(specs.get(0), "encryptType"));
        //无声明条目才按物理长反推（2704→500）：物理越 TEXT 上限被判 LONG_TEXT 后按明文长重判回 TEXT
        assertEquals("TEXT", specField(specs.get(1), "type"));
        assertEquals(500, specField(specs.get(1), "length"));
        assertEquals("AES", specField(specs.get(1), "encryptType"));
        //非命中列：物理口径原样，无加密标记
        assertEquals("TEXT", specField(specs.get(2), "type"));
        assertEquals(20, specField(specs.get(2), "length"));
        assertNull(specField(specs.get(2), "encryptType"));
        //无声明 + 206 非放大值：折算失败保留物理长，加密标记仍播种（fail-open）
        assertEquals(206, specField(specs.get(3), "length"));
        assertEquals("AES", specField(specs.get(3), "encryptType"));
    }

    @Test
    void refreshReconcileConvergesEmptyButKeepsExplicitAndSame() throws Exception {
        var empty = fieldRow("totp_secret", "TEXT", 208, null);
        var explicitNone = fieldRow("domain_user_pwd", "TEXT", 2704, "NONE");
        var sameAes = fieldRow("api_key", "TEXT", 32, "AES");
        var updated = new ArrayList<Object>();
        var service = modelFixture(stubDesignDb(List.of(empty, explicitNone, sameAes), updated), WHITELIST);
        invokeReconcileRefresh(service, 1L, List.of(
                spec("totp_secret", "TEXT", 32, "AES"),
                spec("domain_user_pwd", "TEXT", 500, "AES"),
                spec("api_key", "TEXT", 32, "AES")));
        //空行收敛：加密方式 + 明文长一并收敛
        assertEquals("AES", empty.getEncryptType());
        assertEquals(32, empty.getLength());
        //显式 NONE 行人工优先：整行不动
        assertEquals("NONE", explicitNone.getEncryptType());
        assertEquals(2704, explicitNone.getLength());
        //同源已配行：口径一致不重复写
        assertEquals("AES", sameAes.getEncryptType());
        assertEquals(32, sameAes.getLength());
        //仅空行触发一次写
        assertEquals(1, updated.size());
        assertSame(empty, updated.getFirst());
    }

    @Test
    void viewReconcileConvergesPassthroughAndCarriesEncryptTypeOnInsert() throws Exception {
        var converge = fieldRow("totp_secret", "TEXT", 208, null);
        var untouched = fieldRow("account", "TEXT", 30, null);
        var updated = new ArrayList<Object>();
        var inserted = new ArrayList<List<SysBizDataModelFieldEntity>>();
        var service = fixture(stubDesignDb(List.of(converge, untouched), updated, inserted), WHITELIST);
        var configColumn = viewColumn("api_key");
        configColumn.setLabel("API密钥");
        var model = viewModel(List.of(viewColumn("totp_secret"), viewColumn("account"), configColumn), List.of());
        model.setId(1L);
        invokeReconcileView(service, model, List.of(
                spec("totp_secret", "TEXT", 32, "AES"),
                spec("account", "TEXT", 30, null),
                spec("api_key", "TEXT", 32, "AES")));
        //直通命中列存量行：加密方式 + 明文长收敛
        assertEquals("AES", converge.getEncryptType());
        assertEquals(32, converge.getLength());
        //未命中列：原样保留
        assertNull(untouched.getEncryptType());
        assertEquals(30, untouched.getLength());
        assertEquals(1, updated.size());
        //新增行：走配置列覆盖分支仍携带加密标记
        assertEquals(1, inserted.size());
        var insertedRow = inserted.getFirst().getFirst();
        assertEquals("api_key", insertedRow.getFieldKey());
        assertEquals("API密钥", insertedRow.getName());
        assertEquals("AES", insertedRow.getEncryptType());
    }

    @Test
    void alignEncryptLengthPrefersDeclaredValueAndFailsOpenWithoutIt() throws Exception {
        var service = fixture(null, WHITELIST);
        var model = new SysBizDataModelEntity();
        model.setCode("sys_user");
        //声明明文长条目：用户改任意值保存一律归一回声明值，不触库
        var dto = new SysBizDataModelFieldDTO();
        dto.setFieldKey("totp_secret");
        dto.setLength(999);
        invokeAlignEncryptLength(service, model, dto,
                new PlatformEncryptedColumn("totp_secret", EncryptType.AES, 32));
        assertEquals(32, dto.getLength());
        //无声明条目：无数据源形态读物理列失败被吞掉，保留原值不阻断保存
        var fallback = new SysBizDataModelFieldDTO();
        fallback.setFieldKey("domain_user_pwd");
        fallback.setLength(77);
        invokeAlignEncryptLength(service, model, fallback,
                new PlatformEncryptedColumn("domain_user_pwd", EncryptType.AES, null));
        assertEquals(77, fallback.getLength());
    }

    /**
     * 装配 DB 视图协作类实例：反射注入数据源桩与加密列白名单，并挂上可用的模型协作类
     * （reconcileViewFields 新增行经 modelService.insertImportFields 落库）
     *
     * @param db        数据源桩，可为 null（不触库的用例）
     * @param whitelist 加密列白名单（表名.列名小写 → 加密列条目）
     * @return 被测实例
     * @throws Exception 反射注入失败
     */
    private static BizDesignDbViewModelService fixture(EasyEntityQuery db, Map<String, PlatformEncryptedColumn> whitelist) throws Exception {
        //协作类继承 BaseService，其构造器经 DbUtils 从 Solon 容器异步取数据源
        //（单测无容器上下文必 NPE），故绕过构造器直接分配实例，再反射注入桩
        var service = UnsafeAllocator.allocate(BizDesignDbViewModelService.class);
        setField(service, "db", db);
        var registry = new PlatformEncryptedColumnRegistry();
        setField(registry, "whitelist", whitelist);
        setField(service, "platformEncryptedColumnRegistry", registry);
        setField(service, "modelService", modelFixture(db, whitelist));
        return service;
    }

    /**
     * 装配模型协作类实例（导入规格收集与刷新对账的宿主）
     *
     * @param db        数据源桩，可为 null（不触库的用例）
     * @param whitelist 加密列白名单（表名.列名小写 → 加密列条目）
     * @return 被测实例
     * @throws Exception 反射注入失败
     */
    private static BizDesignModelService modelFixture(EasyEntityQuery db, Map<String, PlatformEncryptedColumn> whitelist) throws Exception {
        var service = UnsafeAllocator.allocate(BizDesignModelService.class);
        setField(service, "db", db);
        var registry = new PlatformEncryptedColumnRegistry();
        setField(registry, "whitelist", whitelist);
        setField(service, "platformEncryptedColumnRegistry", registry);
        return service;
    }

    /**
     * 数据模型字段表的数据源桩：queryable 返回查询桩（where 等链式回自身、toList 返回现存行），
     * updatable/insertable/deletable 返回写入桩（executeRows 恒 1）并捕获写入载荷；不执行 lambda
     *
     * @param existing     字段行查询结果
     * @param updatedRows  updatable 捕获列表（追加被写实体）
     * @return 数据源桩
     */
    private static EasyEntityQuery stubDesignDb(List<SysBizDataModelFieldEntity> existing, List<Object> updatedRows) {
        return stubDesignDb(existing, updatedRows, new ArrayList<>());
    }

    /**
     * 数据模型字段表的数据源桩（带新增捕获）
     *
     * @param existing     字段行查询结果
     * @param updatedRows  updatable 捕获列表（追加被写实体）
     * @param insertedRows insertable 捕获列表（按批次追加实体清单）
     * @return 数据源桩
     */
    private static EasyEntityQuery stubDesignDb(List<SysBizDataModelFieldEntity> existing, List<Object> updatedRows,
                                                List<List<SysBizDataModelFieldEntity>> insertedRows) {
        return proxy(EasyEntityQuery.class, (_, method, args) -> switch (method.getName()) {
            case "queryable" -> queryStub(existing);
            case "updatable" -> {
                if (args != null && args.length == 1) {
                    updatedRows.add(args[0]);
                }
                yield writeStub(method.getReturnType());
            }
            case "insertable" -> {
                if (args != null && args.length == 1 && args[0] instanceof List<?> list) {
                    insertedRows.add(list.stream().map(row -> (SysBizDataModelFieldEntity) row).toList());
                } else if (args != null && args.length == 1 && args[0] instanceof SysBizDataModelFieldEntity row) {
                    insertedRows.add(List.of(row));
                }
                yield writeStub(method.getReturnType());
            }
            case "deletable" -> writeStub(method.getReturnType());
            default -> defaultValue(method);
        });
    }

    /**
     * 查询桩：where/select/orderBy/whereById 链式回自身，toList 返回现存行
     *
     * @param existing 字段行查询结果
     * @return 查询桩
     */
    private static Object queryStub(List<SysBizDataModelFieldEntity> existing) {
        return Proxy.newProxyInstance(BizDesignEncryptedFieldTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "select", "orderBy", "whereById" -> p;
                    case "toList" -> existing;
                    default -> defaultValue(method);
                });
    }

    /**
     * 写入桩（updatable/insertable/deletable 的链式层）：where/whereById 回自身，executeRows 返回 1
     *
     * @param type 接口类型（反射取方法返回类型）
     * @return 写入桩
     */
    private static Object writeStub(Class<?> type) {
        return Proxy.newProxyInstance(BizDesignEncryptedFieldTest.class.getClassLoader(),
                new Class<?>[]{type},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "whereById" -> p;
                    case "executeRows" -> method.getReturnType() == long.class ? 1L : 1;
                    default -> defaultValue(method);
                });
    }

    /**
     * 字段行实体构造（对账用例的库中现存行）
     *
     * @param fieldKey    字段键
     * @param type        字段类型
     * @param length      长度
     * @param encryptType 加密方式（null=从未配置）
     * @return 字段行实体
     */
    private static SysBizDataModelFieldEntity fieldRow(String fieldKey, String type, Integer length, String encryptType) {
        var row = new SysBizDataModelFieldEntity();
        row.setModelId(1L);
        row.setFieldKey(fieldKey);
        row.setType(type);
        row.setLength(length);
        row.setEncryptType(encryptType);
        return row;
    }

    /**
     * 反射构造私有 record ImportFieldSpec（frozenset 规格）
     *
     * @param fieldKey    字段键（name 同值）
     * @param type        字段类型
     * @param length      长度
     * @param encryptType 加密方式，可为 null
     * @return 规格实例
     * @throws Exception 反射构造失败
     */
    private static Object spec(String fieldKey, String type, Integer length, String encryptType) throws Exception {
        var constructor = Class.forName("com.openloom.core.service.impl.bizDesign.BizDesignTypes$ImportFieldSpec")
                .getDeclaredConstructor(String.class, String.class, String.class, Integer.class, Integer.class,
                        boolean.class, String.class, int.class, boolean.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance(fieldKey, fieldKey, type, length, null, false, null, 0, false, encryptType);
    }

    /**
     * 反射读取规格组件值
     *
     * @param spec     规格实例
     * @param name     组件访问器名
     * @return 组件值
     * @throws Exception 访问器缺失或调用失败
     */
    private static Object specField(Object spec, String name) throws Exception {
        var accessor = spec.getClass().getDeclaredMethod(name);
        accessor.setAccessible(true);
        return accessor.invoke(spec);
    }

    /**
     * 反射调用私有 collectImportFieldSpecs（MYSQL 方言，按主表口径）
     *
     * @param service   被测实例
     * @param tableName 表名
     * @param columns   物理列清单
     * @param lookup    平台加密列判定函数（入参列名小写，返回白名单条目或 null）
     * @return 规格清单
     * @throws Exception 方法缺失或调用失败
     */
    @SuppressWarnings("unchecked")
    private static List<Object> importSpecs(BizDesignModelService service, String tableName,
                                            List<PhysicalTableColumn> columns,
                                            Function<String, PlatformEncryptedColumn> lookup) throws Exception {
        var method = BizDesignModelService.class.getDeclaredMethod("collectImportFieldSpecs", String.class, List.class,
                DynamicDatabase.class, String.class, String.class, Function.class);
        method.setAccessible(true);
        return (List<Object>) method.invoke(service, tableName, columns, DynamicDatabase.MYSQL,
                BizDesignFieldConstants.MODEL_TYPE_MAIN, "主表", lookup);
    }

    /**
     * 反射调用私有 viewPlatformEncryptedColumns
     *
     * @param service 被测实例
     * @param model   视图模型
     * @return 输出列名小写 → 平台加密列条目
     * @throws Exception 方法缺失或调用失败
     */
    @SuppressWarnings("unchecked")
    private static Map<String, PlatformEncryptedColumn> viewMap(BizDesignDbViewModelService service, SysBizDataModelEntity model) throws Exception {
        var method = BizDesignDbViewModelService.class.getDeclaredMethod("viewPlatformEncryptedColumns",
                SysBizDataModelEntity.class);
        method.setAccessible(true);
        return (Map<String, PlatformEncryptedColumn>) method.invoke(service, model);
    }

    /**
     * 反射调用私有 platformEncryptedColumnOf
     *
     * @param service  被测实例
     * @param model    模型
     * @param fieldKey 字段键
     * @return 平台加密列条目；未命中返回 null
     * @throws Exception 方法缺失或调用失败
     */
    private static PlatformEncryptedColumn platformColumnOf(BizDesignDbViewModelService service, SysBizDataModelEntity model,
                                                            String fieldKey) throws Exception {
        var method = BizDesignDbViewModelService.class.getDeclaredMethod("platformEncryptedColumnOf",
                SysBizDataModelEntity.class, String.class);
        method.setAccessible(true);
        return (PlatformEncryptedColumn) method.invoke(service, model, fieldKey);
    }

    /**
     * 反射调用私有 reconcileRefreshFields
     *
     * @param service 被测实例
     * @param modelId 模型ID
     * @param specs   规格清单
     * @throws Exception 方法缺失或调用失败
     */
    private static void invokeReconcileRefresh(BizDesignModelService service, Long modelId, List<Object> specs) throws Exception {
        var method = BizDesignModelService.class.getDeclaredMethod("reconcileRefreshFields", Long.class, List.class);
        method.setAccessible(true);
        method.invoke(service, modelId, specs);
    }

    /**
     * 反射调用私有 reconcileViewFields
     *
     * @param service 被测实例
     * @param model   视图模型
     * @param specs   规格清单
     * @throws Exception 方法缺失或调用失败
     */
    private static void invokeReconcileView(BizDesignDbViewModelService service, SysBizDataModelEntity model,
                                            List<Object> specs) throws Exception {
        var method = BizDesignDbViewModelService.class.getDeclaredMethod("reconcileViewFields",
                SysBizDataModelEntity.class, List.class);
        method.setAccessible(true);
        method.invoke(service, model, specs);
    }

    /**
     * 反射调用私有 alignEncryptLength
     *
     * @param service        被测实例
     * @param model          数据模型
     * @param dto            字段属性（length 原地归一）
     * @param platformColumn 平台加密列条目
     * @throws Exception 方法缺失或调用失败
     */
    private static void invokeAlignEncryptLength(BizDesignDbViewModelService service, SysBizDataModelEntity model,
                                                 SysBizDataModelFieldDTO dto,
                                                 PlatformEncryptedColumn platformColumn) throws Exception {
        var method = BizDesignDbViewModelService.class.getDeclaredMethod("alignEncryptLength", SysBizDataModelEntity.class,
                SysBizDataModelFieldDTO.class, PlatformEncryptedColumn.class);
        method.setAccessible(true);
        method.invoke(service, model, dto, platformColumn);
    }

    /**
     * 视图模型构造（配置态）
     *
     * @param columns  输出列清单
     * @param branches 数据分支清单
     * @return 视图模型
     */
    private static SysBizDataModelEntity viewModel(List<ViewColumn> columns, List<ViewBranch> branches) {
        var config = new ViewConfig();
        config.setColumns(columns);
        config.setBranches(branches);
        var model = new SysBizDataModelEntity();
        model.setCode("v_test");
        model.setSourceType(BizDesignFieldConstants.SOURCE_TYPE_DB_VIEW);
        model.setViewConfig(config);
        return model;
    }

    /**
     * 输出列构造
     *
     * @param name 输出列名
     * @return 输出列
     */
    private static ViewColumn viewColumn(String name) {
        var column = new ViewColumn();
        column.setName(name);
        column.setType("TEXT");
        column.setLength(200);
        return column;
    }

    /**
     * 数据分支构造
     *
     * @param table   源表名
     * @param mapping 列映射（输出列名精确大小写 → 来源）
     * @return 数据分支
     */
    private static ViewBranch branch(String table, Map<String, ViewColumnSource> mapping) {
        var branch = new ViewBranch();
        branch.setTable(table);
        branch.setMapping(new LinkedHashMap<>(mapping));
        return branch;
    }

    /**
     * 源列直通来源构造
     *
     * @param column 源列名
     * @return 来源定义（kind=column）
     */
    private static ViewColumnSource columnSource(String column) {
        var source = new ViewColumnSource();
        source.setKind("column");
        source.setColumn(column);
        return source;
    }

    /**
     * 常量来源构造
     *
     * @return 来源定义（kind=const）
     */
    private static ViewColumnSource constSource() {
        var source = new ViewColumnSource();
        source.setKind("const");
        source.setValue("x");
        return source;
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

    /**
     * 创建接口动态代理
     *
     * @param type    代理接口
     * @param handler 调用处理器
     * @param <T>     接口类型
     * @return 代理实例
     */
    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(BizDesignEncryptedFieldTest.class.getClassLoader(),
                new Class<?>[]{type}, handler);
    }

    /**
     * 未被桩覆盖方法的兜底返回值（基本类型给默认值，其余返回 null）
     *
     * @param method 被调用的方法
     * @return 兜底返回值
     */
    private static Object defaultValue(Method method) {
        var returnType = method.getReturnType();
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        return null;
    }
}
