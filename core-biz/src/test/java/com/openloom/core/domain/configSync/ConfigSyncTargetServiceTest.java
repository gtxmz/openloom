package com.openloom.core.domain.configSync;

import com.openloom.common.exception.NotAllowedException;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.service.auth.IAuthService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.impl.configSync.ConfigSyncTargetService;
import com.openloom.core.utils.ContextUtils;
import org.junit.jupiter.api.Test;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.ContextEmpty;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 正式区接收端测试：冻结守门（fail-closed）与钉版本引用完整性校验。
 * <p>
 * 两者都是纯判定逻辑，不需要数据库：守门在任何读写之前执行，钉版本校验只读包内行快照。
 */
class ConfigSyncTargetServiceTest {

    @Test
    void rejectsAllEntryPointsWhenNotFrozen() {
        var original = readFrozen();
        writeFrozen(Boolean.FALSE);
        try {
            var service = service();
            var authError = assertThrows(NotAllowedException.class, () -> service.auth(new SyncAuthDTO()));
            assertTrue(authError.getMessage().contains("open-loom.config.freeze=true"), "应给出明确的冻结配置提示");

            assertThrows(NotAllowedException.class, () -> service.preview(new SyncPackage()));
            assertThrows(NotAllowedException.class, () -> service.apply(new SyncPackage()));
            assertThrows(NotAllowedException.class, () -> service.inventory(new SyncInventoryQuery()));
        } finally {
            writeFrozen(original);
        }
    }

    @Test
    void pinnedVersionMissingInPackageIsBlocked() {
        var pkg = viewPackage(1);
        addWorkflow(pkg, "{\"start\":{\"view\":{\"code\":\"order_view\",\"version\":2}}}");

        var result = new SyncPreviewResult();
        checkPinnedRefs(service(), result, pkg);

        assertFalse(result.isOk(), "包内缺少被钉住的视图版本必须阻断");
        assertEquals(1, result.getErrors().size());
        assertTrue(result.getErrors().get(0).contains("order_view"));
        assertTrue(result.getErrors().get(0).contains("版本 2"));
    }

    @Test
    void pinnedVersionPresentInPackagePasses() {
        var pkg = viewPackage(1, 2);
        addWorkflow(pkg, "{\"start\":{\"view\":{\"code\":\"order_view\",\"version\":2}}}");

        var result = new SyncPreviewResult();
        checkPinnedRefs(service(), result, pkg);

        assertTrue(result.isOk(), "包内存在被钉住的视图版本时不应阻断");
        assertTrue(result.getErrors().isEmpty());
    }

    @Test
    void pinnedCurrentVersionWithoutVersionRowPasses() {
        //当前版本内容在主行、版本表只有历史快照：与保存工作流时的口径一致，钉住主行当前版本不阻断
        var pkg = viewPackage(1);
        pkg.getBundles().get(0).getRows().get(0).put("version", 2);
        addWorkflow(pkg, "{\"start\":{\"view\":{\"code\":\"order_view\",\"version\":2}}}");

        var result = new SyncPreviewResult();
        checkPinnedRefs(service(), result, pkg);

        assertTrue(result.isOk(), "钉住视图主行当前版本时不应阻断");
        assertTrue(result.getErrors().isEmpty());
    }

    @Test
    void pinnedHistoryVersionStillNeedsVersionRow() {
        //主行当前版本是 3，钉住的是历史版本 2：必须有对应版本行，否则正式区读不到内容
        var pkg = viewPackage(1);
        pkg.getBundles().get(0).getRows().get(0).put("version", 3);
        addWorkflow(pkg, "{\"start\":{\"view\":{\"code\":\"order_view\",\"version\":2}}}");

        var result = new SyncPreviewResult();
        checkPinnedRefs(service(), result, pkg);

        assertFalse(result.isOk(), "钉住历史版本但包内无该版本行时必须阻断");
        assertTrue(result.getErrors().get(0).contains("版本 2"));
    }

    @Test
    void pinnedVersionInVersionRowIsAlsoChecked() {
        var pkg = viewPackage(1);
        var viewBundle = pkg.getBundles().get(0);
        var versionRow = new LinkedHashMap<String, Object>();
        versionRow.put("id", 5001L);
        versionRow.put("viewId", 1001L);
        versionRow.put("version", 1);
        versionRow.put("definition", "{\"grid\":{\"view\":{\"code\":\"order_view\",\"version\":3}}}");
        viewBundle.getVersionRows().add(versionRow);

        var result = new SyncPreviewResult();
        checkPinnedRefs(service(), result, pkg);

        assertFalse(result.isOk(), "版本行内的钉版本引用同样要校验");
        assertTrue(result.getErrors().get(0).contains("版本 3"));
    }

    @Test
    void duplicateCodesWithinPackageAreBlocked() {
        var pkgRows = new ArrayList<Map<String, Object>>();
        pkgRows.add(dictRow(1L, 100L, "order_status"));
        pkgRows.add(dictRow(2L, 100L, "order_status"));

        var problems = invokeCodes("duplicateDictCodes", new Class<?>[]{List.class}, pkgRows);

        assertEquals(1, problems.size(), "同租户同编码出现两个不同 ID 应判为包损坏");
        assertTrue(problems.get(0).contains("order_status"));
    }

    @Test
    void sameCodeInAnotherTenantIsAllowed() {
        var pkgRows = List.of(dictRow(1L, 100L, "order_status"));
        var targetRows = List.of(dictRow(9L, 200L, "order_status"));

        assertTrue(invokeCodes("conflictingDictCodes", new Class<?>[]{List.class, List.class},
                pkgRows, targetRows).isEmpty(), "跨租户同编码不冲突（唯一性以租户为界）");
    }

    @Test
    void sameCodeDifferentIdOnTargetIsBlocked() {
        var pkgRows = List.of(dictRow(1L, 100L, "order_status"));
        var targetRows = List.of(dictRow(9L, 100L, "order_status"));

        var problems = invokeCodes("conflictingDictCodes", new Class<?>[]{List.class, List.class},
                pkgRows, targetRows);

        assertEquals(1, problems.size(), "同租户同编码被另一条字典占用必须阻断");
        assertTrue(problems.get(0).contains("order_status"));
        assertTrue(problems.get(0).contains("ID 9"));
    }

    @Test
    void sameCodeSameIdIsOverwriteNotConflict() {
        var pkgRows = List.of(dictRow(1L, 100L, "order_status"));
        var targetRows = List.of(dictRow(1L, 100L, "order_status"));

        assertTrue(invokeCodes("conflictingDictCodes", new Class<?>[]{List.class, List.class},
                pkgRows, targetRows).isEmpty(), "同 ID 同编码属正常覆盖更新");
    }

    @Test
    void dictsCarriedInPackageSkipMissingCheck() {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1L);
        row.put("dictId", 88L);
        row.put("config", "{\"dictCode\":\"order_status\"}");
        var dictIdCache = new HashMap<Long, Boolean>();
        dictIdCache.put(88L, true);
        var dictCodeCache = new HashMap<String, Boolean>();
        dictCodeCache.put("order_status", true);

        var problems = invokeCodes("missingDicts", new Class<?>[]{Map.class, Map.class, Map.class},
                row, dictIdCache, dictCodeCache);

        assertTrue(problems.isEmpty(), "包内自带的字典不应再判缺失");
    }

    /**
     * 系统平台表模型（sysTable=true）跳过物理表同步：包内模型行与字段行照常落库，不再进平台建表入口
     * <p>
     * 用例只放系统平台表行：跳过判定发生在建立租户上下文之前，判定失效即会走到平台建表入口，
     * 而测试环境没有公司/租户 Bean，必然抛错——这正是本用例要拦住的回归。
     */
    @Test
    void sysTableModelSkipsPhysicalTableSync() {
        var sysRow = new LinkedHashMap<String, Object>();
        sysRow.put("id", 468976451252142595L);
        sysRow.put("compId", 1L);
        sysRow.put("code", "sys_user");
        sysRow.put("sysTable", true);

        var bundle = new SyncObjectBundle();
        bundle.setKind(SyncObjectKind.DATA_MODEL);
        bundle.setRows(new ArrayList<>(List.of(sysRow)));

        var pkg = new SyncPackage();
        pkg.getBundles().add(bundle);

        var called = new ArrayList<Long>();
        var service = service();
        inject(service, "bizDesignService", recordSyncCalls(called));

        invokeSyncModelTables(service, pkg, new SyncApplyResult());

        assertTrue(called.isEmpty(), "系统平台表模型不应进入物理表同步");
    }

    // ===== 在线组件校验 =====

    @Test
    void draftOnlineCompIsBlocked() {
        var row = onlineCompRow(7001L, "order_widget", "PUBLISHED", true);
        row.put("draftMeta", "{}");

        var problems = onlineCompRowProblems(List.of(row), Set.of());

        assertEquals(1, problems.size(), "带未发布草稿的组件必须阻断");
        assertTrue(problems.get(0).contains("未发布草稿"));
        assertTrue(problems.get(0).contains("order_widget"));
    }

    @Test
    void draftSourceWithoutTimeIsStillBlocked() {
        var row = onlineCompRow(7001L, "order_widget", "PUBLISHED", true);
        row.put("draftSourcePc", "export default {}");

        assertEquals(1, onlineCompRowProblems(List.of(row), Set.of()).size(),
                "草稿源码非空同样视为存在未发布草稿");
    }

    @Test
    void unpublishedOnlineCompIsBlocked() {
        var row = onlineCompRow(7001L, "order_widget", "DRAFT", true);

        var problems = onlineCompRowProblems(List.of(row), Set.of());

        assertEquals(1, problems.size(), "未发布组件不能进正式区");
        assertTrue(problems.get(0).contains("尚未发布"));
    }

    @Test
    void disabledReferencedOnlineCompIsBlocked() {
        var row = onlineCompRow(7001L, "order_widget", "PUBLISHED", false);

        var problems = onlineCompRowProblems(List.of(row), Set.of("order_widget"));

        assertEquals(1, problems.size(), "被包内页面/视图引用的停用组件必须阻断");
        assertTrue(problems.get(0).contains("已停用"));
    }

    @Test
    void disabledUnreferencedOnlineCompPasses() {
        var row = onlineCompRow(7001L, "order_widget", "PUBLISHED", false);

        assertTrue(onlineCompRowProblems(List.of(row), Set.of()).isEmpty(), "停用但未被引用允许同步");
    }

    @Test
    void duplicateOnlineCompCodesInPackageAreBlocked() {
        var first = onlineCompRow(7001L, "order_widget", "PUBLISHED", true);
        var second = onlineCompRow(7002L, "order_widget", "PUBLISHED", true);

        var problems = onlineCompRowProblems(List.of(first, second), Set.of());

        assertEquals(1, problems.size(), "包内同编码两条组件必须阻断");
        assertTrue(problems.get(0).contains("重复的在线组件编码"));
    }

    @Test
    void targetSameCodeKeptRowIsBlocked() {
        var errors = new ArrayList<String>();
        var warnings = new ArrayList<String>();

        onlineCompCodeConflicts(
                List.of(onlineCompRow(7001L, "order_widget", "PUBLISHED", true)),
                List.of(onlineCompRow(7009L, "order_widget", "PUBLISHED", true)),
                Set.of(7001L, 7009L), errors, warnings);

        assertEquals(1, errors.size(), "目标同编码行在源侧清单内会被保留，同步后同编码两条必须阻断");
        assertTrue(errors.get(0).contains("ID 7009"));
        assertTrue(warnings.isEmpty());
    }

    @Test
    void targetSameCodeRowToBeDeletedIsWarned() {
        var errors = new ArrayList<String>();
        var warnings = new ArrayList<String>();

        onlineCompCodeConflicts(
                List.of(onlineCompRow(7001L, "order_widget", "PUBLISHED", true)),
                List.of(onlineCompRow(7009L, "order_widget", "PUBLISHED", true)),
                Set.of(7001L), errors, warnings);

        assertTrue(errors.isEmpty(), "目标行不在源侧清单内会被镜像删除，不应阻断");
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("删除行"));
    }

    @Test
    void targetSameIdSameCodeIsOverwrite() {
        var errors = new ArrayList<String>();
        var warnings = new ArrayList<String>();

        onlineCompCodeConflicts(
                List.of(onlineCompRow(7001L, "order_widget", "PUBLISHED", true)),
                List.of(onlineCompRow(7001L, "order_widget", "DRAFT", false)),
                Set.of(7001L), errors, warnings);

        assertTrue(errors.isEmpty(), "同 ID 同编码属正常覆盖更新");
        assertTrue(warnings.isEmpty());
    }

    @Test
    void conflictingOnlineCompVersionIsBlocked() {
        var problems = onlineCompVersionConflicts(
                List.of(onlineCompVersionRow(9001L, 7001L, 1)),
                List.of(onlineCompVersionRow(9009L, 7001L, 1)));

        assertEquals(1, problems.size(), "同组件同版本不同主键会撞唯一索引，必须阻断");
        assertTrue(problems.get(0).contains("版本唯一约束"));
    }

    @Test
    void sameOnlineCompVersionSameIdIsOverwrite() {
        assertTrue(onlineCompVersionConflicts(
                List.of(onlineCompVersionRow(9001L, 7001L, 1)),
                List.of(onlineCompVersionRow(9001L, 7001L, 1))).isEmpty(), "同主键属正常覆盖");
    }

    @Test
    void unavailableOnlineCompCodesExcludePackageAndTarget() {
        var missing = unavailableOnlineCompCodes(
                List.of("in_pkg", "available", "gone"), Set.of("in_pkg"), Set.of("available"));

        assertEquals(List.of("gone"), missing, "包内自带与正式区可用组件之外才提示缺失");
    }

    @Test
    void onlineCompRowsDoNotTriggerPinnedViewCheck() {
        var pkg = viewPackage(1);
        var compRow = onlineCompRow(7001L, "order_widget", "PUBLISHED", true);
        compRow.put("meta", "{\"props\":{\"code\":\"order_view\",\"version\":9}}");
        var bundle = new SyncObjectBundle();
        bundle.setKind(SyncObjectKind.ONLINE_COMP);
        bundle.setRows(new ArrayList<>(List.of(compRow)));
        bundle.setVersionRows(new ArrayList<>());
        pkg.getBundles().add(bundle);

        var result = new SyncPreviewResult();
        checkPinnedRefs(service(), result, pkg);

        assertTrue(result.isOk(), "组件 meta/artifact 是任意 JSON，{code,version} 不代表钉住视图");
        assertTrue(result.getErrors().isEmpty());
    }

    // ===== 同步令牌携带操作者 =====

    @Test
    void tokenCarriesAuthenticatedOperator() {
        var original = readFrozen();
        writeFrozen(Boolean.TRUE);
        try {
            var admin = new SysAdminEntity();
            admin.setId(11L);
            admin.setAccount("root");
            var store = new HashMap<String, Object>();
            var service = new ConfigSyncTargetService();
            inject(service, "rowMapper", new ConfigSyncRowMapper());
            inject(service, "authService", fakeAuthService(admin));
            inject(service, "cacheService", fakeCacheService(store));

            ContextUtils.setContext(originContext("10.0.0.8", "junit-agent"));
            try {
                var authResult = service.auth(new SyncAuthDTO());
                var operator = service.checkToken(authResult.getToken());
                var rotated = operator.getToken();

                assertEquals(11L, operator.getAdminId(), "落库审计字段必须归属正式区执行超管");
                assertEquals("root", operator.getAccount());

                //换来源 IP 校验轮换令牌：来源绑定不一致必须作废并拒绝
                ContextUtils.setContext(originContext("10.0.0.9", "junit-agent"));
                var originError = assertThrows(NotAllowedException.class, () -> service.checkToken(rotated));
                assertTrue(originError.getMessage().contains("来源"), "来源不一致应给出明确拒绝原因");

                ContextUtils.setContext(originContext("10.0.0.8", "junit-agent"));
                store.clear();
                assertThrows(NotAllowedException.class, () -> service.checkToken(authResult.getToken()),
                        "令牌过期仍应拒绝");
            } finally {
                ContextUtils.clearContext();
            }
        } finally {
            writeFrozen(original);
        }
    }

    /**
     * 构造来源绑定的假请求上下文：远程 IP 固定，UA 写入请求头
     *
     * @param remoteIp  远程 IP
     * @param userAgent User-Agent
     * @return 假请求上下文
     */
    private static Context originContext(String remoteIp, String userAgent) {
        var context = new ContextEmpty() {
            @Override
            public String remoteIp() {
                return remoteIp;
            }
        };
        context.headerMap().put("User-Agent", userAgent);
        return context;
    }

    /**
     * 构造在线组件行快照
     *
     * @param id     组件 ID
     * @param code   组件编码
     * @param status 发布状态
     * @param enable 是否启用
     * @return 组件行
     */
    private static Map<String, Object> onlineCompRow(Long id, String code, String status, boolean enable) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", id);
        row.put("code", code);
        row.put("name", "订单组件");
        row.put("status", status);
        row.put("enable", enable);
        return row;
    }

    /**
     * 构造在线组件版本行快照
     *
     * @param id      行 ID
     * @param compId  组件 ID
     * @param version 版本号
     * @return 版本行
     */
    private static Map<String, Object> onlineCompVersionRow(Long id, Long compId, int version) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", id);
        row.put("compId", compId);
        row.put("version", version);
        return row;
    }

    /**
     * 驱动包内组件行校验（纯判定）
     *
     * @param rows            包内组件行
     * @param referencedCodes 被引用的组件编码
     * @return 阻断原因
     */
    private static List<String> onlineCompRowProblems(List<Map<String, Object>> rows, Set<String> referencedCodes) {
        return invoke(new Class<?>[]{List.class, Set.class}, "onlineCompRowProblems", rows, referencedCodes);
    }

    /**
     * 驱动目标侧同编码占用判定（纯判定）
     *
     * @param pkgRows    包内组件行
     * @param targetRows 目标侧组件行
     * @param sourceIds  源侧全量组件 ID
     * @param errors     阻断原因累加器
     * @param warnings   提示信息累加器
     */
    private static void onlineCompCodeConflicts(List<Map<String, Object>> pkgRows,
                                                List<Map<String, Object>> targetRows, Set<Long> sourceIds,
                                                List<String> errors, List<String> warnings) {
        invoke(new Class<?>[]{List.class, List.class, Set.class, List.class, List.class},
                "onlineCompCodeConflicts", pkgRows, targetRows, sourceIds, errors, warnings);
    }

    /**
     * 驱动版本唯一约束判定（纯判定）
     *
     * @param pkgRows    包内版本行
     * @param targetRows 目标侧版本行
     * @return 问题说明列表
     */
    private static List<String> onlineCompVersionConflicts(List<Map<String, Object>> pkgRows,
                                                          List<Map<String, Object>> targetRows) {
        return invoke(new Class<?>[]{List.class, List.class}, "onlineCompVersionConflicts", pkgRows, targetRows);
    }

    /**
     * 驱动缺失组件编码判定（纯判定）
     *
     * @param refs      引用的编码
     * @param pkgCodes  包内编码
     * @param available 正式区可用编码
     * @return 缺失编码
     */
    private static List<String> unavailableOnlineCompCodes(Collection<String> refs, Set<String> pkgCodes,
                                                          Set<String> available) {
        return invoke(new Class<?>[]{Collection.class, Set.class, Set.class},
                "unavailableOnlineCompCodes", refs, pkgCodes, available);
    }

    /**
     * 反射调用接收端私有判定方法
     *
     * @param types 参数类型
     * @param name  方法名
     * @param args  实参
     * @param <T>   返回类型
     * @return 调用结果
     */
    @SuppressWarnings("unchecked")
    private static <T> T invoke(Class<?>[] types, String name, Object... args) {
        try {
            var service = new ConfigSyncTargetService();
            inject(service, "rowMapper", new ConfigSyncRowMapper());
            Method method = ConfigSyncTargetService.class.getDeclaredMethod(name, types);
            method.setAccessible(true);
            return (T) method.invoke(service, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 构造返回指定超管的假认证服务
     *
     * @param admin 超管实体
     * @return 假认证服务
     */
    private static IAuthService fakeAuthService(SysAdminEntity admin) {
        return (IAuthService) Proxy.newProxyInstance(
                IAuthService.class.getClassLoader(),
                new Class<?>[]{IAuthService.class},
                (proxy, method, args) -> "verifySuperAdminCredentials".equals(method.getName()) ? admin : null);
    }

    /**
     * 构造内存缓存：store 写入 map，get 读取，delay 忽略
     *
     * @param store 内存存储
     * @return 假缓存服务
     */
    private static ICacheService fakeCacheService(Map<String, Object> store) {
        return (ICacheService) Proxy.newProxyInstance(
                ICacheService.class.getClassLoader(),
                new Class<?>[]{ICacheService.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "store" -> {
                        store.put((String) args[0], args[1]);
                        yield null;
                    }
                    case "get" -> store.get((String) args[0]);
                    case "increment" -> 1;
                    default -> null;
                });
    }

    /**
     * 构造被测服务（行映射器无状态，直接注入；其余依赖在本组用例中用不到）
     *
     * @return 接收端服务
     */
    private ConfigSyncTargetService service() {
        var service = new ConfigSyncTargetService();
        inject(service, "rowMapper", new ConfigSyncRowMapper());
        return service;
    }

    /**
     * 构造含视图主行与指定版本行的同步包
     *
     * @param versions 版本号
     * @return 同步包
     */
    private SyncPackage viewPackage(int... versions) {
        var viewRow = new LinkedHashMap<String, Object>();
        viewRow.put("id", 1001L);
        viewRow.put("code", "order_view");
        viewRow.put("name", "订单视图");

        var viewBundle = new SyncObjectBundle();
        viewBundle.setKind(SyncObjectKind.BIZ_VIEW);
        viewBundle.setRows(new ArrayList<>(List.of(viewRow)));
        viewBundle.setVersionRows(new ArrayList<>());
        for (var version : versions) {
            var versionRow = new LinkedHashMap<String, Object>();
            versionRow.put("id", 2000L + version);
            versionRow.put("viewId", 1001L);
            versionRow.put("version", version);
            viewBundle.getVersionRows().add(versionRow);
        }

        var pkg = new SyncPackage();
        pkg.getBundles().add(viewBundle);
        return pkg;
    }

    /**
     * 追加一条含钉版本引用的工作流主行
     *
     * @param pkg        同步包
     * @param definition 流程定义 JSON
     */
    private void addWorkflow(SyncPackage pkg, String definition) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 3001L);
        row.put("businessId", 300L);
        row.put("name", "订单审批");
        row.put("definition", definition);

        var bundle = new SyncObjectBundle();
        bundle.setKind(SyncObjectKind.BIZ_WORKFLOW);
        bundle.setRows(new ArrayList<>(List.of(row)));
        pkg.getBundles().add(bundle);
    }

    /**
     * 构造字典行快照
     *
     * @param id     字典 ID
     * @param compId 租户 ID
     * @param code   字典编码
     * @return 字典行
     */
    private static Map<String, Object> dictRow(Long id, Long compId, String code) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", id);
        row.put("compId", compId);
        row.put("code", code);
        return row;
    }

    /**
     * 调私有字典校验方法（纯函数，测试直接驱动）
     *
     * @param name  方法名
     * @param types 参数类型
     * @param args  实参
     * @return 问题说明列表
     */
    @SuppressWarnings("unchecked")
    private static List<String> invokeCodes(String name, Class<?>[] types, Object... args) {
        try {
            var service = new ConfigSyncTargetService();
            inject(service, "rowMapper", new ConfigSyncRowMapper());
            Method method = ConfigSyncTargetService.class.getDeclaredMethod(name, types);
            method.setAccessible(true);
            return (List<String>) method.invoke(service, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 调私有校验方法（校验本身是纯函数，测试直接驱动）
     *
     * @param service 接收端服务
     * @param result  预检结果
     * @param pkg     同步包
     */
    private static void checkPinnedRefs(ConfigSyncTargetService service, SyncPreviewResult result, SyncPackage pkg) {
        try {
            Method method = ConfigSyncTargetService.class.getDeclaredMethod(
                    "checkPinnedRefs", SyncPreviewResult.class, SyncPackage.class);
            method.setAccessible(true);
            method.invoke(service, result, pkg);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 调私有物理表同步方法（同步包驱动，依赖注入假设计服务）
     *
     * @param service 接收端服务
     * @param pkg     同步包
     * @param result  执行结果（物理表同步失败项写入此处）
     */
    private static void invokeSyncModelTables(ConfigSyncTargetService service, SyncPackage pkg,
                                              SyncApplyResult result) {
        try {
            Method method = ConfigSyncTargetService.class.getDeclaredMethod("syncModelTables",
                    SyncPackage.class, SyncApplyResult.class);
            method.setAccessible(true);
            method.invoke(service, pkg, result);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 构造记录调用的假设计服务：只关心物理表同步是否被调起，其余方法返回空
     *
     * @param called 已调起的模型 ID 收集器
     * @return 假设计服务
     */
    private static IBizDesignService recordSyncCalls(List<Long> called) {
        return (IBizDesignService) Proxy.newProxyInstance(
                IBizDesignService.class.getClassLoader(),
                new Class<?>[]{IBizDesignService.class},
                (proxy, method, args) -> {
                    if ("syncDataModelTable".equals(method.getName())) {
                        called.add((Long) args[0]);
                    }
                    return null;
                });
    }

    /**
     * 反射注入私有依赖
     *
     * @param target 目标对象
     * @param name   字段名
     * @param value  字段值
     */
    private static void inject(Object target, String name, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 读取冻结开关原值（测试结束还原，避免污染其他用例）
     *
     * @return 原值，未初始化时为 null
     */
    private static Object readFrozen() {
        try {
            Field field = ConfigFreezeGuard.class.getDeclaredField("frozen");
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 写入冻结开关（绕过部署配置，直接驱动开关两种状态）
     *
     * @param value 开关值
     */
    private static void writeFrozen(Object value) {
        try {
            Field field = ConfigFreezeGuard.class.getDeclaredField("frozen");
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
