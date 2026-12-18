package com.openloom.core.service.impl.bizQuery;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.core.domain.bizData.BizDataExportQuery;
import com.openloom.core.domain.bizQuery.BizExportFile;
import com.openloom.core.domain.bizQuery.BizExportTaskDTO;
import com.openloom.core.domain.bizQuery.BizExportTaskStatus;
import com.openloom.core.domain.bizQuery.SysBizExportTaskEntity;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.file.IFileService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 业务导出任务的规则钉子（BizExportTaskService）。
 *
 * <p>钉住四组口径：①并发冲突文案与平台锁提示同格式（姓名+账号），发起人未知时退化为通用提示，
 * 运行标记存在即拒绝发起；②下载只允许本人已完成且文件仍在的任务，他人/未完成/文件缺失分别拒绝；
 * ③一键清空只删终态记录，运行中任务与其文件不受影响，且先删托管文件再删任务行；
 * ④终态写库把状态、最终行数、文件名与 fileId 一并落库，失败时写失败原因。</p>
 *
 * <p>项目无 Mockito：JDK 动态代理桩 + 直接注入 @Inject 字段（测试与被测类同包）；
 * 登录用户由子类覆盖 {@code currentUser()} 提供——AuthSupport 的静态初始化依赖 Solon 容器，单测内不加载该类。</p>
 */
class BizExportTaskRulesTest {

    @Test
    void lockMessageMatchesPlatformFormat() {
        //与 LocalLockSupport 的锁超时提示同格式：数据[业务导出]被张三(zhangsan)锁定，请稍后再试
        assertEquals("数据[业务导出]被张三(zhangsan)锁定，请稍后再试", BizExportTaskService.lockMessage("张三", "zhangsan"));
        //快照缺账号时只展示姓名（兜底路径不阻断提示）
        assertEquals("数据[业务导出]被张三锁定，请稍后再试", BizExportTaskService.lockMessage("张三", null));
        //发起人未知（快照丢失）退化为通用提示，不暴露空括号
        assertEquals("数据[业务导出]被他人锁定，请稍后再试", BizExportTaskService.lockMessage(null, "zhangsan"));
    }

    @Test
    void exportStartRejectsWhenAnotherTaskRunning() {
        var sniffed = new BizExportTaskDTO();
        sniffed.setTaskId(9L);
        sniffed.setUserName("张三");
        sniffed.setAccount("zhangsan");
        var service = fixture(stubDb(List.of(), new Captured()), stubCache(true, sniffed), stubFile(new Captured()), 10L);
        var ex = assertThrows(BusinessException.class, () -> service.exportStart(new BizDataExportQuery()));
        assertEquals("数据[业务导出]被张三(zhangsan)锁定，请稍后再试", ex.getMsg());
    }

    @Test
    void exportDownloadRejectsOthersTask() {
        var service = fixture(stubDb(List.of(taskRow(1L, 99L, BizExportTaskStatus.DONE, 500L)), new Captured()),
                stubCache(false, null), stubFile(new Captured()), 10L);
        var ex = assertThrows(ArgumentException.class, () -> service.exportDownload(1L));
        assertEquals("无权下载他人的导出文件", ex.getMsg());
    }

    @Test
    void exportDownloadRejectsUnfinishedTask() {
        var service = fixture(stubDb(List.of(taskRow(1L, 10L, BizExportTaskStatus.RUNNING, null)), new Captured()),
                stubCache(false, null), stubFile(new Captured()), 10L);
        var ex = assertThrows(ArgumentException.class, () -> service.exportDownload(1L));
        assertEquals("导出任务尚未完成，无法下载", ex.getMsg());
    }

    @Test
    void exportDownloadRejectsMissingFile() {
        var service = fixture(stubDb(List.of(taskRow(1L, 10L, BizExportTaskStatus.DONE, null)), new Captured()),
                stubCache(false, null), stubFile(new Captured()), 10L);
        var ex = assertThrows(ArgumentException.class, () -> service.exportDownload(1L));
        assertEquals("导出文件已过期或不存在，请重新导出", ex.getMsg());
    }

    @Test
    void exportDownloadReturnsOwnFinishedTask() {
        var row = taskRow(1L, 10L, BizExportTaskStatus.DONE, 500L);
        var service = fixture(stubDb(List.of(row), new Captured()), stubCache(false, null), stubFile(new Captured()), 10L);
        assertEquals(row, service.exportDownload(1L));
    }

    @Test
    void exportClearDeletesFilesThenRowsAndKeepsRunning() {
        var done = taskRow(1L, 10L, BizExportTaskStatus.DONE, 100L);
        var failed = taskRow(2L, 10L, BizExportTaskStatus.FAILED, null);
        var running = taskRow(3L, 10L, BizExportTaskStatus.RUNNING, 200L);
        var captured = new Captured();
        var service = fixture(stubDb(List.of(done, failed, running), captured), stubCache(false, null), stubFile(captured), 10L);
        service.exportClear();
        //终态且带文件的记录才删文件；运行中任务的托管文件必须原样保留
        assertEquals(List.of(100L), captured.deletedFileIds);
        //任务行只删终态两条
        assertEquals(List.of(1L, 2L), captured.deletedRows);
    }

    @Test
    void exportClearNoopWhenNoFinishedTask() {
        var running = taskRow(3L, 10L, BizExportTaskStatus.RUNNING, 200L);
        var captured = new Captured();
        var service = fixture(stubDb(List.of(running), captured), stubCache(false, null), stubFile(captured), 10L);
        service.exportClear();
        //只剩运行中任务时清空是空操作：不发删除请求，也不碰文件
        assertTrue(captured.deletedRows.isEmpty());
        assertTrue(captured.deletedFileIds.isEmpty());
    }

    @Test
    void releaseRunningTaskOnlyRemovesOwnMarker() throws Exception {
        var removed = new ArrayList<String>();
        var cache = proxy(ICacheService.class, (_, method, args) -> switch (method.getName()) {
            case "getString" -> "99";
            case "remove" -> {
                removed.add((String) args[0]);
                yield null;
            }
            default -> defaultValue(method);
        });
        var service = fixture(stubDb(List.of(), new Captured()), cache, stubFile(new Captured()), 10L);
        var release = BizExportTaskService.class.getDeclaredMethod("releaseRunningTask", Long.class);
        release.setAccessible(true);
        //运行标记已由接替任务持有：旧任务收尾不得误删
        release.invoke(service, 7L);
        assertTrue(removed.isEmpty());
        //仍由本任务持有：正常释放
        release.invoke(service, 99L);
        assertEquals(List.of(CacheKey.BIZ_EXPORT_RUNNING), removed);
    }

    @Test
    void finishTaskWritesDoneState() throws Exception {
        var row = taskRow(7L, 10L, BizExportTaskStatus.RUNNING, null);
        var captured = new Captured();
        var service = fixture(stubDb(List.of(row), captured), stubCache(false, null), stubFile(captured), 10L);
        service.progressState(7L).processedRows = 42L;
        service.finishTask(7L, BizExportTaskStatus.DONE, new BizExportFile(88L, "数据20261030120000.xlsx"), null);
        assertEquals(BizExportTaskStatus.DONE, row.getStatus());
        assertEquals(42L, row.getProcessedRows());
        assertEquals("数据20261030120000.xlsx", row.getFileName());
        assertEquals(88L, row.getFileId());
        assertNull(row.getError());
        assertTrue(captured.updated.contains(row));
    }

    @Test
    void finishTaskWritesFailedReason() throws Exception {
        var row = taskRow(7L, 10L, BizExportTaskStatus.RUNNING, null);
        var captured = new Captured();
        var service = fixture(stubDb(List.of(row), captured), stubCache(false, null), stubFile(captured), 10L);
        service.progressState(7L).processedRows = 12L;
        service.finishTask(7L, BizExportTaskStatus.FAILED, null, "导出数据量超过上限[1000]，请缩小范围");
        assertEquals(BizExportTaskStatus.FAILED, row.getStatus());
        assertEquals(12L, row.getProcessedRows());
        assertNull(row.getFileName());
        assertNull(row.getFileId());
        assertEquals("导出数据量超过上限[1000]，请缩小范围", row.getError());
    }

    /**
     * 装配被测实例（直接注入同包可见的 @Inject 字段）
     *
     * @param db      数据源桩
     * @param cache   缓存桩
     * @param file    文件服务桩
     * @param userId  当前登录用户ID
     * @return 被测实例
     */
    private static BizExportTaskService fixture(EasyEntityQuery db, ICacheService cache, IFileService file, Long userId) {
        var service = new BizExportTaskService() {
            @Override
            protected UserInfo currentUser() {
                return user(userId);
            }
        };
        service.db = db;
        service.cacheService = cache;
        service.fileService = file;
        return service;
    }

    /**
     * 登录用户
     *
     * @param userId 用户ID
     * @return 用户信息
     */
    private static UserInfo user(Long userId) {
        var user = new UserInfo();
        user.setUserId(userId);
        user.setUserName("zhangsan");
        user.setName("张三");
        user.setCompId(1L);
        return user;
    }

    /**
     * 任务行
     *
     * @param id      任务ID
     * @param userId  发起人用户ID
     * @param status  任务状态
     * @param fileId  托管文件ID（可为 null）
     * @return 任务行
     */
    private static SysBizExportTaskEntity taskRow(Long id, Long userId, BizExportTaskStatus status, Long fileId) {
        var row = new SysBizExportTaskEntity();
        row.setId(id);
        row.setUserId(userId);
        row.setStatus(status);
        row.setProcessedRows(0L);
        row.setFileId(fileId);
        return row;
    }

    /**
     * 数据源桩：queryable 返回固定行集，updatable 捕获被更新行，deletable 捕获被删ID
     *
     * @param rows     查询结果
     * @param captured 桩捕获容器
     * @return 数据源桩
     */
    private static EasyEntityQuery stubDb(List<SysBizExportTaskEntity> rows, Captured captured) {
        return proxy(EasyEntityQuery.class, (_, method, args) -> switch (method.getName()) {
            case "queryable" -> queryStub(rows);
            case "updatable" -> {
                captured.updated.add(args[0]);
                yield writeStub(method.getReturnType());
            }
            case "deletable" -> deleteStub(method.getReturnType(), captured);
            default -> defaultValue(method);
        });
    }

    /**
     * 只读链桩：条件方法回自身，toList/firstOrNull 返回固定结果
     *
     * @param rows 查询结果
     * @return 查询链桩
     */
    private static Object queryStub(List<SysBizExportTaskEntity> rows) {
        return Proxy.newProxyInstance(BizExportTaskRulesTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "whereById", "orderBy", "select" -> p;
                    case "toList" -> new ArrayList<>(rows);
                    case "firstOrNull" -> rows.isEmpty() ? null : rows.getFirst();
                    default -> defaultValue(method);
                });
    }

    /**
     * 更新链桩：条件方法回自身，executeRows 恒 1
     *
     * @param type 写入接口类型
     * @return 更新链桩
     */
    private static Object writeStub(Class<?> type) {
        return Proxy.newProxyInstance(BizExportTaskRulesTest.class.getClassLoader(),
                new Class<?>[]{type},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "whereById", "setColumns", "batch" -> p;
                    case "executeRows" -> method.getReturnType() == long.class ? 1L : 1;
                    default -> defaultValue(method);
                });
    }

    /**
     * 删除链桩：whereByIds 捕获被删ID，executeRows 恒 1
     *
     * @param type     写入接口类型
     * @param captured 桩捕获容器
     * @return 删除链桩
     */
    private static Object deleteStub(Class<?> type, Captured captured) {
        return Proxy.newProxyInstance(BizExportTaskRulesTest.class.getClassLoader(),
                new Class<?>[]{type},
                (p, method, args) -> switch (method.getName()) {
                    case "whereByIds" -> {
                        captured.deletedRows.addAll(((List<?>) args[0]).stream().map(Long.class::cast).toList());
                        yield p;
                    }
                    case "where", "whereById" -> p;
                    case "executeRows" -> method.getReturnType() == long.class ? 1L : 1;
                    default -> defaultValue(method);
                });
    }

    /**
     * 缓存桩：运行标记存在性与任务快照固定返回
     *
     * @param runningMark 运行标记是否存在
     * @param task        任务快照
     * @return 缓存桩
     */
    private static ICacheService stubCache(boolean runningMark, BizExportTaskDTO task) {
        return proxy(ICacheService.class, (_, method, _) -> switch (method.getName()) {
            case "exists" -> runningMark;
            case "getString" -> runningMark ? "9" : null;
            case "get" -> task;
            default -> defaultValue(method);
        });
    }

    /**
     * 文件服务桩：捕获删除的文件ID
     *
     * @param captured 桩捕获容器
     * @return 文件服务桩
     */
    private static IFileService stubFile(Captured captured) {
        return proxy(IFileService.class, (_, method, args) -> {
            if ("delete".equals(method.getName())) {
                captured.deletedFileIds.add((Long) args[0]);
            }
            return defaultValue(method);
        });
    }

    /**
     * 通用动态代理
     *
     * @param type    接口类型
     * @param handler 调用处理器
     * @param <T>     接口类型
     * @return 代理实例
     */
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(BizExportTaskRulesTest.class.getClassLoader(),
                new Class<?>[]{type}, handler));
    }

    /**
     * 基本类型缺省值（void 返回 null）
     *
     * @param method 被调方法
     * @return 缺省返回值
     */
    private static Object defaultValue(Method method) {
        var type = method.getReturnType();
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        return null;
    }

    /**
     * 反射设置实例字段
     *
     * @param target 目标实例
     * @param name   字段名
     * @param value  字段值
     * @throws Exception 字段不存在
     */
    private static void setField(Object target, String name, Object value) throws Exception {
        //被测实例可能是覆盖了 currentUser() 的匿名子类，私有字段声明在父类，须沿继承链查找
        for (var type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                var field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                //继续向父类查找
            }
        }
        throw new NoSuchFieldException(name);
    }

    /**
     * 桩捕获容器
     */
    private static final class Captured {
        /**
         * 被删除的托管文件ID
         */
        private final List<Long> deletedFileIds = new ArrayList<>();
        /**
         * 被删除的任务行ID
         */
        private final List<Long> deletedRows = new ArrayList<>();
        /**
         * 被更新提交的行对象
         */
        private final List<Object> updated = new ArrayList<>();
    }
}
