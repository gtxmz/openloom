package com.openloom.core.script;

import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.Execable;

import java.util.Map;
import java.util.Set;

/**
 * 脚本门面：平台内全部脚本编译与执行的统一入口。
 * <p>
 * 惰性单例持有三个 {@link SandboxEvaluator}（父加载器取平台类加载器），调用方按
 * {@link ScriptScene} 传入场景以获得对应超时预算与沙箱约束；三者各自维护分代表，
 * 有身份执行按“脚本记录 + 内容版本”独占类加载器，无身份执行走缓存/临时加载器轮换。
 * 平台代码不得再直接使用 Liquor 的 {@code Scripts}/{@code Exprs} 或评估器默认单例。
 */
public final class OpenloomScripts {
    /**
     * 查询脚本场景禁用规则：包前缀以 "." 结尾，其余为精确类名（含内嵌类）。
     * <p>查询脚本只允许通过只读门面取数，必须封堵 JDBC、文件、网络、线程与反射逃逸入口；
     * java.lang.invoke 保留（lambda/字符串拼接等 indy 依赖），MethodHandles 调用另由字节码守卫拦截。</p>
     */
    private static final Set<String> QUERY_DENY_RULES = Set.of(
            "java.sql.", "javax.sql.", "java.io.", "java.nio.file.", "java.nio.channels.",
            "java.net.", "javax.naming.", "javax.net.",
            "java.lang.reflect.", "java.lang.ref.",
            "java.lang.Runtime", "java.lang.Process", "java.lang.ProcessBuilder", "java.lang.ProcessHandle",
            "java.lang.Thread", "java.lang.ThreadGroup",
            "java.lang.ClassLoader", "java.lang.Module", "java.lang.StackWalker",
            "java.lang.instrument.", "java.lang.management.", "java.lang.foreign.", "java.lang.classfile.",
            "java.util.concurrent.",
            "java.util.Timer", "java.util.TimerTask", "java.util.ServiceLoader",
            "java.util.logging.", "java.util.zip.", "java.util.jar.", "java.util.prefs.",
            "java.util.ResourceBundle");
    /**
     * 动态接口脚本禁用规则：在查询脚本安全基线（禁 JDBC/文件/网络/线程/反射逃逸）之上
     */
    private static final Set<String> DYNAMIC_API_DENY_RULES = Set.of(
            "java.sql.", "javax.sql.", "java.io.", "java.nio.file.", "java.nio.channels.",
            "java.net.", "javax.naming.", "javax.net.",
            "java.lang.reflect.", "java.lang.ref.",
            "java.lang.Runtime", "java.lang.Process", "java.lang.ProcessBuilder", "java.lang.ProcessHandle",
            "java.lang.Thread", "java.lang.ThreadGroup",
            "java.lang.ClassLoader", "java.lang.Module", "java.lang.StackWalker",
            "java.lang.instrument.", "java.lang.management.", "java.lang.foreign.", "java.lang.classfile.",
            "java.util.concurrent.",
            "java.util.Timer", "java.util.TimerTask", "java.util.ServiceLoader",
            "java.util.logging.", "java.util.zip.", "java.util.jar.", "java.util.prefs.",
            "java.util.ResourceBundle",
            "org.noear.solon.Solon", "org.noear.solon.core.AppContext");
    /**
     * 全局评估器（双检锁惰性初始化）
     */
    private static volatile SandboxEvaluator evaluator;
    /**
     * 查询脚本评估器（独立类加载器，带场景禁用规则）
     */
    private static volatile SandboxEvaluator queryEvaluator;
    /**
     * 动态接口脚本评估器（独立类加载器，禁平台库直连与平台服务层）
     */
    private static volatile SandboxEvaluator dynamicApiEvaluator;

    private OpenloomScripts() {
    }

    /**
     * 编译脚本（缓存模式）
     *
     * @param codeSpec 代码申明
     * @return 可执行脚本实例
     */
    public static Execable compile(CodeSpec codeSpec) {
        return getEvaluator().compile(codeSpec);
    }

    /**
     * 编译表达式（未声明返回类型时按 Object 返回）
     *
     * @param codeSpec 代码申明
     * @return 可执行脚本实例
     */
    public static Execable compileExpression(CodeSpec codeSpec) {
        return getEvaluator().compileExpression(codeSpec);
    }

    /**
     * 编译表达式
     *
     * @param code 表达式源码
     * @return 可执行脚本实例
     */
    public static Execable compileExpression(String code) {
        return getEvaluator().compileExpression(code);
    }

    /**
     * 编译查询脚本（受限场景：禁用 JDBC/文件/网络/线程）
     *
     * @param codeSpec 代码申明
     * @return 可执行脚本实例
     */
    public static Execable compileQuery(CodeSpec codeSpec) {
        return getQueryEvaluator().compile(codeSpec);
    }

    /**
     * 执行脚本（按场景压入超时预算）
     *
     * @param scene   脚本场景
     * @param codeSpec 代码申明
     * @param context 执行参数
     * @return 脚本返回值
     */
    public static Object eval(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context) {
        return getEvaluator().eval(scene, codeSpec, context);
    }

    /**
     * 执行已编译脚本（批量执行复用编译产物，不重复编译；超时按场景默认）
     *
     * @param scene    脚本场景
     * @param execable 已编译脚本实例
     * @param context  执行参数
     * @return 脚本返回值
     */
    public static Object exec(ScriptScene scene, Execable execable, Map<String, Object> context) {
        return getEvaluator().exec(scene, execable, context);
    }

    /**
     * 执行脚本（按记录级超时或场景默认压入超时预算）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒），null或非正数时按场景默认超时
     * @return 脚本返回值
     */
    public static Object eval(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context, Integer timeoutSeconds) {
        return getEvaluator().eval(scene, codeSpec, context, timeoutSeconds);
    }

    /**
     * 执行脚本（按脚本身份分代，超时按场景默认）
     *
     * @param scene    脚本场景
     * @param codeSpec 代码申明
     * @param context  执行参数
     * @param identity 脚本身份，null等价于无身份执行
     * @return 脚本返回值
     */
    public static Object eval(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context, ScriptIdentity identity) {
        return getEvaluator().eval(scene, codeSpec, context, null, identity);
    }

    /**
     * 执行脚本（按脚本身份分代，同一记录同一版本复用同一类加载器）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒）
     * @param identity       脚本身份，null等价于无身份执行
     * @return 脚本返回值
     */
    public static Object eval(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context,
                              Integer timeoutSeconds, ScriptIdentity identity) {
        return getEvaluator().eval(scene, codeSpec, context, timeoutSeconds, identity);
    }

    /**
     * 执行表达式（未声明返回类型时按 Object 返回）
     *
     * @param scene   脚本场景
     * @param codeSpec 代码申明
     * @param context 执行参数
     * @return 表达式结果
     */
    public static Object evalExpression(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context) {
        return getEvaluator().evalExpression(scene, codeSpec, context);
    }

    /**
     * 执行表达式（未声明返回类型时按 Object 返回；按记录级超时或场景默认压入超时预算）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒），null或非正数时按场景默认超时
     * @return 表达式结果
     */
    public static Object evalExpression(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context, Integer timeoutSeconds) {
        return getEvaluator().evalExpression(scene, codeSpec, context, timeoutSeconds);
    }

    /**
     * 执行表达式（按脚本身份分代）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒）
     * @param identity       脚本身份，null等价于无身份执行
     * @return 表达式结果
     */
    public static Object evalExpression(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context,
                                        Integer timeoutSeconds, ScriptIdentity identity) {
        return getEvaluator().evalExpression(scene, codeSpec, context, timeoutSeconds, identity);
    }

    /**
     * 执行表达式
     *
     * @param scene   脚本场景
     * @param code    表达式源码
     * @param context 执行参数
     * @return 表达式结果
     */
    public static Object evalExpression(ScriptScene scene, String code, Map<String, Object> context) {
        return getEvaluator().evalExpression(scene, code, context);
    }

    /**
     * 执行查询脚本（受限场景：禁用 JDBC/文件/网络/线程）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒），null或非正数时按场景默认超时
     * @return 脚本返回值
     */
    public static Object evalQuery(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context, Integer timeoutSeconds) {
        return getQueryEvaluator().eval(scene, codeSpec, context, timeoutSeconds);
    }

    /**
     * 执行查询脚本（按脚本身份分代）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒）
     * @param identity       脚本身份，null等价于无身份执行
     * @return 脚本返回值
     */
    public static Object evalQuery(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context,
                                   Integer timeoutSeconds, ScriptIdentity identity) {
        return getQueryEvaluator().eval(scene, codeSpec, context, timeoutSeconds, identity);
    }

    /**
     * 编译动态接口脚本（受限场景：禁 JDBC/文件/网络/线程、平台库直连与平台服务层）
     *
     * @param codeSpec 代码申明
     * @return 可执行脚本实例
     */
    public static Execable compileDynamicApi(CodeSpec codeSpec) {
        return getDynamicApiEvaluator().compile(codeSpec);
    }

    /**
     * 执行动态接口脚本（受限场景：禁 JDBC/文件/网络/线程、平台库直连与平台服务层）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒），null或非正数时按场景默认超时
     * @return 脚本返回值
     */
    public static Object evalDynamicApi(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context,
                                        Integer timeoutSeconds) {
        return getDynamicApiEvaluator().eval(scene, codeSpec, context, timeoutSeconds);
    }

    /**
     * 执行动态接口脚本（按脚本身份分代）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒）
     * @param identity       脚本身份，null等价于无身份执行
     * @return 脚本返回值
     */
    public static Object evalDynamicApi(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context,
                                        Integer timeoutSeconds, ScriptIdentity identity) {
        return getDynamicApiEvaluator().eval(scene, codeSpec, context, timeoutSeconds, identity);
    }

    /**
     * 弃用某条脚本记录的当前代（仅影响本进程；跨节点依赖既有缓存失效通知）
     *
     * @param recordKey 记录级身份键
     */
    public static void discard(String recordKey) {
        SandboxEvaluator local = evaluator;
        if (local != null) {
            local.discard(recordKey);
        }
        local = queryEvaluator;
        if (local != null) {
            local.discard(recordKey);
        }
        local = dynamicApiEvaluator;
        if (local != null) {
            local.discard(recordKey);
        }
    }

    /**
     * 弃用某条脚本记录的当前代
     *
     * @param table 脚本所属表名
     * @param id    记录主键
     * @param slot  槽位
     */
    public static void discard(String table, Object id, String slot) {
        discard(ScriptIdentity.recordKey(table, id, slot));
    }

    /**
     * 获取动态接口脚本评估器（双检锁惰性初始化，带动态接口禁用规则）
     *
     * @return 动态接口脚本评估器
     */
    private static SandboxEvaluator getDynamicApiEvaluator() {
        SandboxEvaluator local = dynamicApiEvaluator;
        if (local == null) {
            synchronized (OpenloomScripts.class) {
                local = dynamicApiEvaluator;
                if (local == null) {
                    local = new SandboxEvaluator(OpenloomScripts.class.getClassLoader(), DYNAMIC_API_DENY_RULES);
                    dynamicApiEvaluator = local;
                }
            }
        }
        return local;
    }

    /**
     * 获取全局评估器（双检锁惰性初始化）
     *
     * @return 全局评估器实例
     */
    private static SandboxEvaluator getEvaluator() {
        SandboxEvaluator local = evaluator;
        if (local == null) {
            synchronized (OpenloomScripts.class) {
                local = evaluator;
                if (local == null) {
                    local = new SandboxEvaluator(OpenloomScripts.class.getClassLoader());
                    evaluator = local;
                }
            }
        }
        return local;
    }

    /**
     * 获取查询脚本评估器（双检锁惰性初始化，带场景禁用规则）
     *
     * @return 查询脚本评估器实例
     */
    private static SandboxEvaluator getQueryEvaluator() {
        SandboxEvaluator local = queryEvaluator;
        if (local == null) {
            synchronized (OpenloomScripts.class) {
                local = queryEvaluator;
                if (local == null) {
                    local = new SandboxEvaluator(OpenloomScripts.class.getClassLoader(), QUERY_DENY_RULES);
                    queryEvaluator = local;
                }
            }
        }
        return local;
    }
}
