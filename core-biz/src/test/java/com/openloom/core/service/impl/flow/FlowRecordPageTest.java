package com.openloom.core.service.impl.flow;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.FlowRecordDTO;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.SysFlowRecordEntity;
import com.openloom.core.domain.flow.SysFlowTaskEntity;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.service.user.IAdminService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.flow.FlowQueryService;

/**
 * 处理意见记录分页装配（FlowQueryService.buildRecordRows）的页边界导航语义钉子。
 *
 * <p>钉住的是「翻页后三条推导与全量一致」：接收人（时间上更晚的第一条有操作人记录）、
 * 流程去向（更晚的第一条有节点名记录）、停留时长（时间上更早一条记录）在页边界各做一次单行跨页导航扫描补齐，
 * 页面内能取到时跨页扫描不参与（页面内优先）；进行中实例页顶无据可循时接收人兜底当前待办人、
 * 去向兜底实例当前节点；强制跳转记录去向恒取 extra（优先于页面内/跨页推导）。</p>
 *
 * <p>无容器测试：项目无 Mockito，{@link UnsafeAllocator} 绕过 BaseService 构造器的容器数据源获取
 * （先例 UserServiceChangePostsTest）；buildRecordRows 为私有方法走反射调用，
 * db（easy-query）与用户/管理员服务用动态代理桩（记录实体查询按调用序分叉为三段跨页导航）。</p>
 */
class FlowRecordPageTest {

    @Test
    void middlePageNavigatesAcrossBothBoundaries() throws Exception {
        //全量 id1..8（id 越大越新）；本页=第2页（pageNum=2,pageSize=3）→ 倒序 [id5,id4,id3]
        var r5 = record(5, 105L, "总经理审批", 30);
        var r4 = record(4, 104L, "总经理审批", 20);
        var r3 = record(3, 103L, "部门审批", 10);
        var crossNextOperator = record(6, 106L, "财务审批", 40);
        var crossNextNode = record(6, 106L, "财务审批", 40);
        var crossPrev = record(2, 102L, "部门审批", 5);
        var service = fixture(List.of(), List.of(crossNextOperator, crossNextNode, crossPrev), names());
        var rows = buildRows(service, List.of(r5, r4, r3), instance(FlowConst.STATE_RUNNING, "财务审批"));

        assertEquals(List.of(5L, 4L, 3L), rows.stream().map(FlowRecordDTO::getId).toList(), "输出与入参同序（id倒序）");
        //页顶：页面内无更晚记录 → 接收人/去向均由跨页导航扫描补齐
        assertEquals(List.of(106L), rows.get(0).getTargetIds(), "页顶接收人=跨页第一条有操作人记录");
        assertEquals(List.of("用户106"), rows.get(0).getTargetNames());
        assertEquals("财务审批", rows.get(0).getNextNodeName(), "页顶去向=跨页第一条有节点名记录");
        assertEquals(600_000L, rows.get(0).getDurationMillis(), "页顶时长页面内即可取（与更早一条 id4 差10分钟）");
        //页中：页面内优先，跨页扫描不参与
        assertEquals(List.of(105L), rows.get(1).getTargetIds(), "页中接收人=页面内更晚一条操作人（优先于跨页扫描）");
        assertEquals("总经理审批", rows.get(1).getNextNodeName());
        assertEquals(600_000L, rows.get(1).getDurationMillis());
        //页底：时长以跨页导航扫描的更早一条补齐
        assertEquals(List.of(104L), rows.get(2).getTargetIds());
        assertEquals("总经理审批", rows.get(2).getNextNodeName());
        assertEquals(300_000L, rows.get(2).getDurationMillis(), "页底时长=与跨页更早一条 id2 差5分钟");
    }

    @Test
    void newestPageFallsBackToPageLocalThenPendingAndStatus() throws Exception {
        //第1页（最新一页）：倒序 [id8,id7,id6]；页顶之上无记录（跨页扫描全null），页底之下有 id5
        var r8 = record(8, 108L, "结束", 60);
        var r7 = record(7, null, null, 50); //系统自动动作记录：无操作人、无节点名、无动作
        var r6 = record(6, 106L, "财务审批", 40);
        var crossPrev = record(5, 105L, "总经理审批", 30);
        var service = fixture(List.of(pendingTask(201L)), Arrays.asList(null, null, crossPrev), names());
        var rows = buildRows(service, List.of(r8, r7, r6), instance(FlowConst.STATE_RUNNING, "财务审批"));

        //页顶：无跨页更晚记录 → 接收人兜底当前待办任务受理人、去向兜底实例当前节点（进行中）
        assertEquals(List.of(201L), rows.get(0).getTargetIds(), "页顶接收人兜底=当前待办人");
        assertEquals(List.of("用户201"), rows.get(0).getTargetNames());
        assertEquals("财务审批", rows.get(0).getNextNodeName(), "页顶去向兜底=实例当前节点（进行中）");
        assertEquals(600_000L, rows.get(0).getDurationMillis(), "与更早一条 id7 差10分钟");
        //系统记录：操作人展示为「系统」，动作/岗位/部门判空不抛
        assertEquals("系统", rows.get(1).getOperatorName());
        assertNull(rows.get(1).getActionLabel());
        assertNull(rows.get(1).getOperatorPost());
        assertEquals(List.of(108L), rows.get(1).getTargetIds(), "系统记录的接收人=更晚一条有操作人记录");
        assertEquals(List.of("用户108"), rows.get(1).getTargetNames());
        //页底：时长以跨页更早一条补齐；接收人页面内即可取（跳过无操作人的系统记录）
        assertEquals(600_000L, rows.get(2).getDurationMillis(), "页底时长=与跨页 id5 差10分钟");
        assertEquals(List.of(108L), rows.get(2).getTargetIds());
    }

    @Test
    void forceJumpRecordTakesDestinationFromExtra() throws Exception {
        var jump = record(4, 104L, "部门审批", 20);
        jump.setAction(FlowConst.ACTION_FORCE_JUMP);
        jump.setExtra(JsonUtils.serialize(Map.of("from", "部门审批", "to", "总经理审批")));
        var r3 = record(3, 103L, "部门审批", 10);
        //页顶之上还有记录（跨页扫描有值）：强制跳转记录仍以 extra 为去向真源
        var crossNextNode = record(6, 106L, "财务审批", 40);
        var service = fixture(List.of(), Arrays.asList(null, crossNextNode, null), names());
        var rows = buildRows(service, List.of(jump, r3), instance(FlowConst.STATE_RUNNING, "财务审批"));

        assertEquals("部门审批", rows.get(0).getFromNodeNames(), "来源节点名取 extra.from");
        assertEquals("总经理审批", rows.get(0).getNextNodeName(), "去向取 extra.to（优先于页面内/跨页推导）");
    }

    @Test
    void transferKeepsUnhandledReceiverAsSource() throws Exception {
        //账号101提交 → 待办到102未处理 → 超管199把任务转办给103
        var transfer = record(2, 199L, "部门审批", 20);
        transfer.setAction(FlowConst.ACTION_TRANSFER);
        transfer.setExtra(JsonUtils.serialize(Map.of("targetUserId", 103L,
                "sourceAssigneeId", 102L, "admin", true)));
        var submit = record(1, 101L, "部门审批", 10);
        submit.setAction(FlowConst.ACTION_SUBMIT);
        var service = fixture(List.of(), Arrays.asList(null, null, null), names());
        var rows = buildRows(service, List.of(transfer, submit), instance(FlowConst.STATE_RUNNING, "部门审批"));

        assertEquals(List.of(103L), rows.get(0).getTargetIds(), "转办记录接收人=目标办理人103");
        assertEquals(List.of(102L), rows.get(1).getTargetIds(), "提交记录接收人=被转走的原办理人102，不得被转办人覆盖");
        assertEquals(List.of("用户102"), rows.get(1).getTargetNames());
    }

    @Test
    void crossPageTransferKeepsUnhandledReceiverAsSource() throws Exception {
        //页内只有提交记录；转办发生在页顶之上（跨页扫描命中），原办理人姓名仍须可解析
        var submit = record(3, 101L, "部门审批", 10);
        submit.setAction(FlowConst.ACTION_SUBMIT);
        var crossTransfer = record(4, 199L, "部门审批", 20);
        crossTransfer.setAction(FlowConst.ACTION_TRANSFER);
        crossTransfer.setExtra(JsonUtils.serialize(Map.of("targetUserId", 103L, "sourceAssigneeId", 102L)));
        var service = fixture(List.of(), Arrays.asList(crossTransfer, null, null), names());
        var rows = buildRows(service, List.of(submit), instance(FlowConst.STATE_RUNNING, "部门审批"));

        assertEquals(List.of(102L), rows.get(0).getTargetIds());
        assertEquals(List.of("用户102"), rows.get(0).getTargetNames(), "原办理人姓名须纳入回填，不能显示未知用户");
    }

    @Test
    void transferWithoutSourceFallsBackToOperator() throws Exception {
        //历史普通转办未记录原办理人：退化为转办操作人（普通转办人就是原办理人）
        var transfer = record(2, 102L, "部门审批", 20);
        transfer.setAction(FlowConst.ACTION_TRANSFER);
        transfer.setExtra(JsonUtils.serialize(Map.of("targetUserId", 103L)));
        var submit = record(1, 101L, "部门审批", 10);
        submit.setAction(FlowConst.ACTION_SUBMIT);
        var service = fixture(List.of(), Arrays.asList(null, null, null), names());
        var rows = buildRows(service, List.of(transfer, submit), instance(FlowConst.STATE_RUNNING, "部门审批"));

        assertEquals(List.of(102L), rows.get(1).getTargetIds(), "无 sourceAssigneeId 时回落转办操作人");
    }

    @Test
    void emptyPageReturnsEmptyRows() throws Exception {
        var service = fixture(List.of(), List.of(), names());
        assertTrue(buildRows(service, List.of(), instance(FlowConst.STATE_APPROVED, null)).isEmpty());
    }

    /**
     * 装配被测实例：{@link UnsafeAllocator} 绕过构造器 + 反射注入数据源与用户/管理员服务桩
     *
     * @param pendingTasks 进行中实例的待办任务（接收人兜底用）
     * @param crossNav     跨页导航扫描结果（按调用序：crossNextOperator/crossNextNode/crossPrev，元素可为null）
     * @param userNames    用户ID→姓名（userService.getByIds 桩数据）
     * @return 被测实例
     * @throws Exception 反射注入失败
     */
    private static FlowQueryService fixture(List<SysFlowTaskEntity> pendingTasks, List<Object> crossNav,
                                            Map<Long, String> userNames) throws Exception {
        //FlowQueryService 继承 BaseService，构造器经容器取数据源（单测无容器必 NPE），绕过构造器直接分配实例
        var service = UnsafeAllocator.allocate(FlowQueryService.class);
        setField(service, "db", stubDb(pendingTasks, crossNav));
        setField(service, "userService", stubUserService(userNames));
        setField(service, "adminService", proxy(IAdminService.class,
                (_, method, _) -> "getList".equals(method.getName()) ? List.of() : defaultValue(method)));
        return service;
    }

    /**
     * 数据源桩：queryable 按实体分叉——记录实体返回跨页导航序号桩（三次查询按调用序分叉）、
     * 任务实体返回待办列表、其余（岗位/部门链）返回空结果
     *
     * @param pendingTasks 待办任务查询结果
     * @param crossNav     跨页导航结果（按调用序）
     * @return 数据源桩
     */
    private static EasyEntityQuery stubDb(List<SysFlowTaskEntity> pendingTasks, List<Object> crossNav) {
        var navIndex = new int[1];
        return proxy(EasyEntityQuery.class, (_, method, args) -> switch (method.getName()) {
            case "queryable" -> {
                if (args[0] == SysFlowRecordEntity.class) {
                    yield navQueryStub(crossNav, navIndex);
                }
                if (args[0] == SysFlowTaskEntity.class) {
                    yield queryStub(pendingTasks);
                }
                //岗位/部门链（userOrgNames）：空结果早退
                yield queryStub(List.of());
            }
            default -> defaultValue(method);
        });
    }

    /**
     * 记录实体查询桩：where/orderBy/limit 链式回自身，firstOrNull 按调用序弹出预置导航结果
     *
     * @param crossNav 跨页导航结果（按调用序）
     * @param index    调用序号（跨三次查询共享）
     * @return 查询桩
     */
    private static Object navQueryStub(List<Object> crossNav, int[] index) {
        return Proxy.newProxyInstance(FlowRecordPageTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "orderBy", "limit" -> p;
                    case "firstOrNull" -> index[0] < crossNav.size() ? crossNav.get(index[0]++) : null;
                    default -> defaultValue(method);
                });
    }

    /**
     * 常规查询桩：where/orderBy/select 链式回自身，toList 返回预设列表
     *
     * @param toListResult toList 返回列表
     * @return 查询桩
     */
    private static Object queryStub(List<?> toListResult) {
        return Proxy.newProxyInstance(FlowRecordPageTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "orderBy", "select" -> p;
                    case "toList" -> toListResult;
                    default -> defaultValue(method);
                });
    }

    /**
     * 用户服务桩：getByIds 按名单返回（名单外ID不返回，触发姓名缺失回退链）
     *
     * @param names 用户ID→姓名
     * @return 用户服务桩
     */
    private static IUserService stubUserService(Map<Long, String> names) {
        return proxy(IUserService.class, (_, method, args) -> {
            if ("getByIds".equals(method.getName()) && args != null && args[0] instanceof List<?> ids) {
                var users = new ArrayList<SimpleSysUserDTO>();
                for (var id : ids) {
                    if (names.containsKey((Long) id)) {
                        var user = new SimpleSysUserDTO();
                        user.setId((Long) id);
                        user.setName(names.get(id));
                        users.add(user);
                    }
                }
                return users;
            }
            return defaultValue(method);
        });
    }

    /**
     * 反射调用 buildRecordRows（分页装配的记录行组装）
     *
     * @param service  被测实例
     * @param records  当前页记录（id 倒序）
     * @param instance 流程实例
     * @return 记录行列表
     * @throws Exception 反射调用失败
     */
    @SuppressWarnings("unchecked")
    private static List<FlowRecordDTO> buildRows(FlowQueryService service, List<SysFlowRecordEntity> records,
                                                 SysFlowInstanceEntity instance) throws Exception {
        var method = FlowQueryService.class.getDeclaredMethod("buildRecordRows", List.class, SysFlowInstanceEntity.class);
        method.setAccessible(true);
        return (List<FlowRecordDTO>) method.invoke(service, records, instance);
    }

    /**
     * 记录行构造（createTime=基准时间+分钟偏移，id 越大越新）
     *
     * @param id         记录ID
     * @param operatorId 操作人ID（null=系统动作）
     * @param nodeName   节点名（null=系统动作无节点）
     * @param minutes    相对基准时间的分钟偏移
     * @return 记录行
     */
    private static SysFlowRecordEntity record(long id, Long operatorId, String nodeName, int minutes) {
        var record = new SysFlowRecordEntity();
        record.setId(id);
        record.setOperatorId(operatorId);
        record.setNodeName(nodeName);
        record.setAction(operatorId == null ? null : FlowConst.ACTION_APPROVE);
        record.setCreateTime(LocalDateTime.of(2026, 10, 16, 10, 0).plusMinutes(minutes));
        return record;
    }

    /**
     * 流程实例构造
     *
     * @param state            实例状态（FlowConst.STATE_*）
     * @param currentNodeNames 当前节点名（进行中页顶去向兜底用）
     * @return 流程实例
     */
    private static SysFlowInstanceEntity instance(String state, String currentNodeNames) {
        var instance = new SysFlowInstanceEntity();
        instance.setId(9001L);
        instance.setState(state);
        instance.setCurrentNodeNames(currentNodeNames);
        return instance;
    }

    /**
     * 待办任务构造（仅需受理人，接收人兜底用）
     *
     * @param assigneeId 受理人ID
     * @return 待办任务
     */
    private static SysFlowTaskEntity pendingTask(long assigneeId) {
        var task = new SysFlowTaskEntity();
        task.setAssigneeId(assigneeId);
        return task;
    }

    /**
     * 用户姓名桩数据（101..110 与 201）
     *
     * @return 用户ID→姓名
     */
    private static Map<Long, String> names() {
        var names = new HashMap<Long, String>();
        for (long id = 101; id <= 110; id++) {
            names.put(id, "用户" + id);
        }
        names.put(201L, "用户201");
        return names;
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
        return (T) Proxy.newProxyInstance(FlowRecordPageTest.class.getClassLoader(),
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
