package com.openloom.core.service.impl.perm;

import cn.hutool.core.date.DatePattern;
import cn.hutool.core.date.DateUtil;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.domain.menu.MenuPlatform;
import com.openloom.core.domain.menu.MenuType;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.menu.SysMenuRouterDTO;
import com.openloom.core.domain.perm.*;
import com.openloom.core.domain.res.ResUserQuery;
import com.openloom.core.domain.res.SysResDTO;
import com.openloom.core.domain.res.SysResEntity;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.excel.write.ExcelSheet;
import com.openloom.core.excel.write.ExcelWorkbook;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.perm.IPermExportService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.res.IResService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.excel.ExcelUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.io.File;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 权限导出服务（六类权限清单异步导出，每个类型对应一个sheet）
 * <p>
 * 防 OOM 设计说明：菜单/资源/业务的用户归并查询涉及多授权源（直接授权/角色/岗位/部门）的优先级合并，
 * 无法用单游标（如 JdbcStreamResult）流式读取，故采用固定批次 keyset 分页（每批 {@value #BATCH} 条）
 * 循环查询 + SXSSF 流式工作簿逐批写入临时文件，任一时刻的内存占用有界。
 * <p>
 * 产物托管：导出完成后临时文件移交 IFileService 统一管理（存储可能非本地），任务只保留 fileId，
 * 下载经文件服务流式回写，不依赖执行节点临时文件的存活。
 * <p>
 * 任务记录持久化于 sys_perm_export_task（历史查询/下载/清空的依据，进程重启不丢），
 * 缓存仅承担运行期进度快照（PermExportTask，随写随刷供 exportCurrent 读取）。
 */
@Component
@Valid
@XSlf4j
public class PermExportService implements IPermExportService, TableSyncProvider {
    /**
     * 每批查询/写入的行数
     */
    private static final int BATCH = 1000;

    @Inject
    protected IPermService permService;
    @Inject
    protected IResService resService;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IFileService fileService;
    @Inject
    protected EasyEntityQuery db;

    @Override
    @Lock(value = LockKey.PERM_EXPORT, name = "权限导出", time = 1)
    public Long exportStart(List<PermExportType> types) {
        if (ListUtils.isEmpty(types)) {
            throw new ArgumentException("导出类型不能为空");
        }
        var userInfo = AuthSupport.getUserInfoNotNull();
        //运行标记兜底防并发：@Lock仅串行化下面的检查与置位，异步任务本身在锁外执行
        if (cacheService.exists(CacheKey.PERM_EXPORT_RUNNING)) {
            throw new ArgumentException("已有导出任务正在进行中，请等待完成后再试");
        }
        //清扫陈年RUNNING行：进程异常终止时finally不执行，行会停在RUNNING（判定阈值与运行标记TTL对齐）
        sweepStaleTasks();
        var distinctTypes = types.stream().distinct().toList();
        var taskId = IdUtils.getId();
        //历史持久化：插入任务行（运行期进度由saveTask同步刷新，终态由doExport收尾）
        var row = new SysPermExportTaskEntity();
        row.setId(taskId);
        row.setUserId(userInfo.getUserId());
        row.setUserName(userInfo.getName());
        row.setTypes(distinctTypes.stream().map(PermExportType::name).collect(Collectors.joining(",")));
        row.setStatus(PermExportTaskStatus.RUNNING);
        row.setProcessedRows(0L);
        db.insertable(row).executeRows();
        var task = new PermExportTask();
        task.setTaskId(taskId);
        task.setUserId(userInfo.getUserId());
        task.setUserName(userInfo.getName());
        task.setTypes(distinctTypes);
        task.setStatus(PermExportTaskStatus.RUNNING);
        task.setProcessedRows(0);
        //运行标记带TTL兜底：进程异常宕机后30分钟自动释放
        cacheService.store(CacheKey.PERM_EXPORT_RUNNING, taskId, 30, TimeUnit.MINUTES);
        saveTask(task);
        ThreadUtils.run(() -> doExport(task, userInfo));
        return taskId;
    }

    @Override
    public PermExportTask exportCurrent() {
        var runningTaskId = cacheService.getString(CacheKey.PERM_EXPORT_RUNNING);
        if (StringUtils.isEmpty(runningTaskId)) {
            //运行标记已移除（任务刚结束）时回读到最近结束的任务，供前端在结束瞬间展示终态与失败原因
            runningTaskId = cacheService.getString(CacheKey.PERM_EXPORT_LAST);
        }
        if (StringUtils.isEmpty(runningTaskId)) {
            return null;
        }
        var task = cacheService.get(CacheKey.PERM_EXPORT_TASK + runningTaskId, PermExportTask.class);
        if (task == null) {
            //运行标记在而快照丢失（缓存被清）时从持久化行兜底
            var row = db.queryable(SysPermExportTaskEntity.class).whereById(Long.valueOf(runningTaskId)).firstOrNull();
            if (row == null) {
                return null;
            }
            task = toTask(row);
        }
        //fileId 仅内部使用，不下发
        task.setFileId(null);
        return task;
    }

    @Override
    public EasyPageResult<SysPermExportTaskDTO> exportHistory(PageInfo query) {
        var result = db.queryable(SysPermExportTaskEntity.class)
                .orderBy(t -> t.createTime().desc())
                .toPageResult(query.getPageNum(), query.getPageSize());
        //实体审计字段被@JsonField(encode=false)从JSON剔除，出参须走DTO透出createTime等展示字段；fileId为内部凭据不在DTO范围
        return new DefaultPageResult<>(result.getTotal(),
                result.getData().stream().map(SysPermExportTaskDTO::from).toList());
    }

    @Override
    public SysPermExportTaskEntity exportDownload(Long taskId) {
        AssertUtils.notNull(taskId, "任务ID不能为空");
        //comp_id 由租户拦截器自动过滤：本租户内即可下载，不限发起人
        var row = db.queryable(SysPermExportTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(row, "导出任务不存在或已删除");
        AssertUtils.isTrue(row.getStatus() == PermExportTaskStatus.DONE, "导出任务尚未完成，无法下载");
        AssertUtils.notNull(row.getFileId(), "导出文件已过期或不存在，请重新导出");
        return row;
    }

    @Override
    public void exportClear() {
        //仅清终态记录；运行中任务行不属于历史（全局同一时刻至多一个）
        var rows = db.queryable(SysPermExportTaskEntity.class)
                .where(t -> t.status().ne(PermExportTaskStatus.RUNNING))
                .toList();
        if (rows.isEmpty()) {
            return;
        }
        //先删托管文件再删记录，避免残留指向已删文件的记录
        rows.forEach(row -> {
            if (row.getFileId() != null) {
                fileService.delete(row.getFileId());
            }
        });
        db.deletable(SysPermExportTaskEntity.class).whereByIds(rows.stream().map(SysPermExportTaskEntity::getId).toList()).executeRows();
    }

    /**
     * 导出主流程（ThreadUtils 异步线程中执行）：逐类型分批查询并流式写临时文件，结束后更新任务状态
     *
     * @param task     任务记录
     * @param userInfo 发起人信息（用于在异步线程中播种登录与租户上下文）
     */
    private void doExport(PermExportTask task, UserInfo userInfo) {
        var file = new File(System.getProperty("java.io.tmpdir"), "perm_export_" + task.getTaskId() + ".xlsx");
        //异步线程播种当前登录用户与租户上下文（不写缓存）
        AuthSupport.setUserInfo(userInfo, false);
        try {
            try (var workbook = new ExcelWorkbook(ExcelUtils.formatExcel(12, false))) {//表头字号12，内容不自动换行，其余样式与系统导出统一
                for (var type : task.getTypes()) {
                    task.setCurrentType(type.getLabel());
                    saveTask(task);
                    var sheet = workbook.createModelSheet(type.getLabel(), headClass(type), ExcelWorkbook.DEFAULT_COLUMN_WIDTH_UNITS);
                    switch (type) {
                    case USER_MENU -> writeUserMenuSheet(sheet, task);
                    case MENU_USER -> writeMenuUserSheet(sheet, task);
                    case USER_RES -> writeUserResSheet(sheet, task);
                    case RES_USER -> writeResUserSheet(sheet, task);
                    case USER_BIZ -> writeUserBizSheet(sheet, task);
                    case BIZ_USER -> writeBizUserSheet(sheet, task);
                }
                }
                workbook.writeTo(file);
            }
            //工作簿在 close 时才释放临时文件，移交文件服务必须在写出关闭之后，否则可能存入空文件
            task.setStatus(PermExportTaskStatus.DONE);
            task.setCurrentType(null);
            task.setFileName("权限清单" + DateUtil.format(new Date(), DatePattern.PURE_DATETIME_PATTERN) + ".xlsx");
            //生成文件移交文件服务统一托管（存储可能非本地），任务只保留 fileId，临时文件随即清理
            task.setFileId(fileService.save(file, task.getFileName(), null));
            file.delete();
            saveTask(task);
            finishTaskRow(task);
        } catch (Exception e) {
            log.error("权限导出失败, taskId: {}", task.getTaskId(), e);
            task.setStatus(PermExportTaskStatus.FAILED);
            var msg = e.getMessage();
            var reason = StringUtils.isEmpty(msg) ? e.getClass().getSimpleName() : msg;
            //带上失败时正在导出的类型，便于在导出历史中定位是哪张表出错
            task.setError(StringUtils.isEmpty(task.getCurrentType()) ? reason : "[" + task.getCurrentType() + "] " + reason);
            saveTask(task);
            finishTaskRow(task);
            //删除残留的半成品文件
            file.delete();
        } finally {
            AuthSupport.clear();
            //先落最近结束任务标记再移除运行标记，保证 exportCurrent 在两个标记切换间隙不回读到空
            cacheService.store(CacheKey.PERM_EXPORT_LAST, task.getTaskId(), 5, TimeUnit.MINUTES);
            cacheService.removeKeys(CacheKey.PERM_EXPORT_RUNNING);
            //终态快照在 LAST 有效期内供前端读取
            cacheService.store(CacheKey.PERM_EXPORT_TASK + task.getTaskId(), task, 5, TimeUnit.MINUTES);
        }
    }

    /**
     * 用户→菜单 sheet：逐个启用用户展开其菜单权限树（含按钮）
     */
    private void writeUserMenuSheet(ExcelSheet sheet, PermExportTask task) {
        //菜单权限树（SysMenuRouterDTO）不含平台，按菜单ID回填，保持运行时权限查询口径不变
        var platformById = menuPlatformById();
        long lastId = 0;
        while (true) {
            var users = queryActiveUsers(lastId);
            if (users.isEmpty()) {
                break;
            }
            lastId = users.getLast().getId();
            for (var user : users) {
                var rows = new ArrayList<PermExportUserMenuRow>();
                collectMenuRows(permService.getMenuPermsByUser(user.getId()), user, platformById, rows);
                writeBatch(sheet, rows, task);
            }
            if (users.size() < BATCH) {
                break;
            }
        }
    }

    /**
     * 菜单→用户 sheet：逐个菜单分页查询具备该菜单权限的用户
     */
    private void writeMenuUserSheet(ExcelSheet sheet, PermExportTask task) {
        long lastId = 0;
        while (true) {
            Long cursor = lastId;//lambda捕获需effectively final
            var menus = db.queryable(SysMenuEntity.class).where(m -> m.id().gt(cursor))
                    .orderBy(m -> m.id().asc()).limit(0, BATCH).toList();
            if (menus.isEmpty()) {
                break;
            }
            lastId = menus.getLast().getId();
            for (var menu : menus) {
                int pageNum = 1;
                while (true) {
                    var query = new PermUserQuery();
                    query.setMenuId(menu.getId());
                    query.setPageNum(pageNum);
                    query.setPageSize(BATCH);
                    var users = permService.getUsersByMenu(query).getData();
                    if (ListUtils.isNotEmpty(users)) {
                        writeBatch(sheet, users.stream().map(u -> new PermExportMenuUserRow(
                                menu.getTitle(), platformName(menu.getPlatform()), u.getAccount(), u.getName(), u.getSourceName(),
                                Boolean.TRUE.equals(u.getEnable()) ? "启用" : "停用")).toList(), task);
                    }
                    if (users.size() < BATCH) {
                        break;
                    }
                    pageNum++;
                }
            }
            if (menus.size() < BATCH) {
                break;
            }
        }
    }

    /**
     * 用户→资源 sheet：逐个启用用户展开其资源权限树
     */
    private void writeUserResSheet(ExcelSheet sheet, PermExportTask task) {
        long lastId = 0;
        while (true) {
            var users = queryActiveUsers(lastId);
            if (users.isEmpty()) {
                break;
            }
            lastId = users.getLast().getId();
            for (var user : users) {
                var rows = new ArrayList<PermExportUserResRow>();
                collectResRows(resService.getDTOListByUserId(user.getId()), user, rows);
                writeBatch(sheet, rows, task);
            }
            if (users.size() < BATCH) {
                break;
            }
        }
    }

    /**
     * 资源→用户 sheet：逐个资源分页查询具备该资源权限的用户
     */
    private void writeResUserSheet(ExcelSheet sheet, PermExportTask task) {
        long lastId = 0;
        while (true) {
            Long cursor = lastId;//lambda捕获需effectively final
            var resList = db.queryable(SysResEntity.class).where(r -> r.id().gt(cursor))
                    .orderBy(r -> r.id().asc()).limit(0, BATCH).toList();
            if (resList.isEmpty()) {
                break;
            }
            lastId = resList.getLast().getId();
            for (var res : resList) {
                int pageNum = 1;
                while (true) {
                    var query = new ResUserQuery();
                    query.setResId(res.getId());
                    query.setPageNum(pageNum);
                    query.setPageSize(BATCH);
                    var users = resService.getUsersByRes(query).getData();
                    if (ListUtils.isNotEmpty(users)) {
                        writeBatch(sheet, users.stream().map(u -> new PermExportResUserRow(
                                res.getCode(), res.getName(), u.getAccount(), u.getName(), u.getSourceName(),
                                Boolean.TRUE.equals(u.getEnable()) ? "启用" : "停用")).toList(), task);
                    }
                    if (users.size() < BATCH) {
                        break;
                    }
                    pageNum++;
                }
            }
            if (resList.size() < BATCH) {
                break;
            }
        }
    }

    /**
     * 用户→业务 sheet：分页循环用户→业务权限归并查询
     */
    private void writeUserBizSheet(ExcelSheet sheet, PermExportTask task) {
        int pageNum = 1;
        while (true) {
            var query = new BizPermQuery();
            query.setPageNum(pageNum);
            query.setPageSize(BATCH);
            var rows = permService.getBizPermByUser(query).getData();
            if (ListUtils.isNotEmpty(rows)) {
                writeBatch(sheet, toBizRows(rows), task);
            }
            if (rows.size() < BATCH) {
                break;
            }
            pageNum++;
        }
    }

    /**
     * 业务→用户 sheet：逐个业务全量查询明细行，按批次写盘防 OOM
     */
    private void writeBizUserSheet(ExcelSheet sheet, PermExportTask task) {
        long lastId = 0;
        while (true) {
            Long cursor = lastId;//lambda捕获需effectively final
            var businesses = db.queryable(SysBusinessEntity.class).where(b -> b.id().gt(cursor))
                    .orderBy(b -> b.id().asc()).limit(0, BATCH).toList();
            if (businesses.isEmpty()) {
                break;
            }
            lastId = businesses.getLast().getId();
            for (var business : businesses) {
                var query = new BizPermQuery();
                query.setBusinessId(business.getId());
                var rows = permService.listBizPermDetails(query);
                for (int start = 0; start < rows.size(); start += BATCH) {
                    writeBatch(sheet, toBizRows(rows.subList(start, Math.min(start + BATCH, rows.size()))), task);
                }
            }
            if (businesses.size() < BATCH) {
                break;
            }
        }
    }

    /**
     * 写入一批数据并累计已处理行数（空列表跳过），随写随刷任务缓存供进度订阅读取
     *
     * @param sheet  目标sheet
     * @param rows   本批数据行
     * @param task   任务记录（累计 processedRows 并保存）
     */
    private void writeBatch(ExcelSheet sheet, List<?> rows, PermExportTask task) {
        if (ListUtils.isEmpty(rows)) {
            return;
        }
        sheet.write(rows);
        task.setProcessedRows(task.getProcessedRows() + rows.size());
        saveTask(task);
    }

    /**
     * 菜单权限树展开为用户→菜单行（递归含子菜单与按钮）
     */
    private void collectMenuRows(List<SysMenuRouterDTO> menus, SysUserEntity user, Map<Long, String> platformById, List<PermExportUserMenuRow> rows) {
        for (var menu : menus) {
            if (menu == null) {
                continue;
            }
            rows.add(new PermExportUserMenuRow(
                    user.getAccount(), user.getName(),
                    menu.getMeta() == null ? null : menu.getMeta().getTitle(),
                    menu.getId() == null ? null : platformById.get(menu.getId()),
                    menuTypeName(menu.getType()),
                    menu.getPerms(),
                    Boolean.TRUE.equals(menu.getGlobal()) ? "是" : "否",
                    ListUtils.isEmpty(menu.getAllSource()) ? null : String.join("，", menu.getAllSource())));
            if (ListUtils.isNotEmpty(menu.getChildren())) {
                collectMenuRows(menu.getChildren(), user, platformById, rows);
            }
        }
    }

    /**
     * 菜单ID→平台展示名映射
     */
    private Map<Long, String> menuPlatformById() {
        Map<Long, String> result = new HashMap<>();
        for (var menu : db.queryable(SysMenuEntity.class).toList()) {
            result.put(menu.getId(), platformName(menu.getPlatform()));
        }
        return result;
    }

    /**
     * 资源权限树展开为用户→资源行（递归含子资源）
     */
    private void collectResRows(List<SysResDTO> resList, SysUserEntity user, List<PermExportUserResRow> rows) {
        for (var res : resList) {
            if (res == null) {
                continue;
            }
            rows.add(new PermExportUserResRow(
                    user.getAccount(), user.getName(),
                    res.getCode(), res.getName(),
                    Boolean.TRUE.equals(res.getGlobal()) ? "是" : "否",
                    res.getSourceName()));
            if (ListUtils.isNotEmpty(res.getChildren())) {
                collectResRows(res.getChildren(), user, rows);
            }
        }
    }

    /**
     * 业务权限行转换为导出行
     */
    private List<PermExportBizRow> toBizRows(List<BizPermRow> rows) {
        return rows.stream().map(r -> new PermExportBizRow(
                r.getAccount(), r.getName(), r.getRoleName(), r.getBusinessName(), r.getPerms(), r.getSourceName())).toList();
    }

    /**
     * 按id升序分批查询启用且未过期的用户（与业务权限展示口径一致）
     *
     * @param lastId 上一批最后一条的用户ID（首批传0）
     * @return 本批用户
     */
    private List<SysUserEntity> queryActiveUsers(Long lastId) {
        return db.queryable(SysUserEntity.class).where(user -> {
            user.enable().eq(true);
            user.or(() -> {
                user.overdueTime().isNull();
                user.overdueTime().gt(LocalDateTime.now());
            });
            user.id().gt(lastId);
        }).orderBy(user -> user.id().asc()).limit(0, BATCH).toList();
    }

    /**
     * 各导出类型对应 sheet 的表头实体
     */
    private Class<?> headClass(PermExportType type) {
        return switch (type) {
            case USER_MENU -> PermExportUserMenuRow.class;
            case MENU_USER -> PermExportMenuUserRow.class;
            case USER_RES -> PermExportUserResRow.class;
            case RES_USER -> PermExportResUserRow.class;
            case USER_BIZ, BIZ_USER -> PermExportBizRow.class;
        };
    }

    /**
     * 菜单类型展示名
     */
    private String menuTypeName(MenuType type) {
        return switch (type) {
            case null -> null;
            case DIR -> "目录";
            case MENU -> "菜单";
            case BTN -> "按钮";
            case FINE_REPORT -> "帆软报表";
            case DYNAMIC_PAGE -> "动态页面";
        };
    }

    /**
     * 菜单平台展示名
     */
    private String platformName(MenuPlatform platform) {
        return switch (platform) {
            case null -> null;
            case PC -> "电脑端";
            case MOBILE -> "移动端";
        };
    }

    /**
     * 保存任务快照到缓存（每次刷新TTL），并同步刷新持久化行的进度与活跃时间（DB 供历史兜底与陈旧清扫判定）
     */
    private void saveTask(PermExportTask task) {
        cacheService.store(CacheKey.PERM_EXPORT_TASK + task.getTaskId(), task, 30, TimeUnit.MINUTES);
        //表达式更新不经过实体更新拦截器，updateTime 显式直设
        db.updatable(SysPermExportTaskEntity.class)
                .setColumns(t -> {
                    t.processedRows().set((long) task.getProcessedRows());
                    t.updateTime().set(LocalDateTime.now());
                })
                .where(t -> t.id().eq(task.getTaskId()))
                .executeRows();
    }

    /**
     * 任务终态同步到持久化行（实体更新，审计字段由拦截器补全；异步线程已播种登录上下文）
     */
    private void finishTaskRow(PermExportTask task) {
        var row = db.queryable(SysPermExportTaskEntity.class).whereById(task.getTaskId()).firstOrNull();
        if (row == null) {
            return;
        }
        row.setStatus(task.getStatus());
        row.setProcessedRows((long) task.getProcessedRows());
        row.setFileName(task.getFileName());
        row.setFileId(task.getFileId());
        row.setError(task.getError());
        db.updatable(row).executeRows();
    }

    /**
     * 清扫陈年的 RUNNING 任务行（进程异常终止时 finally 不执行所致），置为失败便于历史口径完整
     */
    private void sweepStaleTasks() {
        db.updatable(SysPermExportTaskEntity.class)
                .setColumns(t -> {
                    t.status().set(PermExportTaskStatus.FAILED);
                    t.error().set("任务中断（服务异常终止）");
                })
                .where(t -> t.status().eq(PermExportTaskStatus.RUNNING))
                .where(t -> t.updateTime().lt(LocalDateTime.now().minusMinutes(30)))
                .executeRows();
    }

    /**
     * 持久化行转换为任务快照（exportCurrent 缓存丢失时的兜底路径）
     */
    private PermExportTask toTask(SysPermExportTaskEntity row) {
        var task = new PermExportTask();
        task.setTaskId(row.getId());
        task.setUserId(row.getUserId());
        task.setUserName(row.getUserName());
        task.setTypes(StringUtils.isEmpty(row.getTypes()) ? List.of() : Arrays.stream(row.getTypes().split(",")).map(PermExportType::valueOf).toList());
        task.setStatus(row.getStatus());
        task.setProcessedRows(row.getProcessedRows() == null ? 0 : row.getProcessedRows().intValue());
        task.setFileName(row.getFileName());
        task.setError(row.getError());
        return task;
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysPermExportTaskEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
