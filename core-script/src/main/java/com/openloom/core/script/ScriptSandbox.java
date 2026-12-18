package com.openloom.core.script;

import com.openloom.common.constant.ConfigKey;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 脚本类访问沙箱（类引用白名单已取消）。
 * <p>
 * 原 fail-closed 白名单机制已下线：脚本现在可以引用任意类。
 * 本类保留仅用于兼容既有调用点，实际判定恒为放行（除空名外）。
 * 真正的安全层由 {@link BytecodeGuard} 承担：
 * <ul>
 * <li>危险方法调用硬拒（Class.* 反射、System.exit/halt/load、parallelStream 等）；</li>
 * <li>超时检查点插桩（防止死循环挂起线程）。</li>
 * </ul>
 * 配置键 {@link ConfigKey#SCRIPT_WHITELIST_EXTRA} 仍被读取，但不再影响判定结果。
 */
public final class ScriptSandbox {
    /**
     * 基线精确禁项：位于放行前缀之内但必须整体封禁的类型（配置追加可覆盖）
     */
    private static final Set<String> EXACT_DENY = Set.of(
            //Runtime 系（不可用前缀禁，避免误伤 RuntimeException 家族）
            "java.lang.Runtime",
            "java.lang.Runtime$Version",
            "java.lang.RuntimePermission",
            "java.lang.SecurityManager",
            "java.lang.Shutdown",
            "java.lang.Compiler",
            "java.lang.Terminator",
            //线程创建向量（挂起/逃逸检查点的另一入口）
            "java.util.Timer",
            "java.util.TimerTask",
            //服务发现与并行流开关（间接类加载/ForkJoin 逃逸）
            "java.util.ServiceLoader",
            "java.util.stream.StreamSupport");

    /**
     * 基线精确放行项：位于禁行前缀之内的必要例外（indy 与描述符闭包、注入类型、工具白名单）
     */
    private static final Set<String> EXACT_ALLOW = Set.of(
            //Class 放类但禁其方法调用（支持 .class 字面量；方法拒见 BytecodeGuard 指令规则）
            "java.lang.Class",
            //泛型签名/反射描述符闭包（Type 承载签名中的类型引用）
            "java.lang.reflect.Type",
            //indy 引导类与描述符闭包（lambda、字符串拼接、record、模式匹配 switch）
            "java.lang.invoke.LambdaMetafactory",
            "java.lang.invoke.StringConcatFactory",
            "java.lang.invoke.MethodHandles$Lookup",
            "java.lang.invoke.MethodType",
            "java.lang.invoke.MethodHandle",
            "java.lang.invoke.CallSite",
            "java.lang.invoke.TypeDescriptor",
            "java.lang.runtime.ObjectMethods",
            "java.lang.runtime.SwitchBootstraps",
            //okhttp3 精确闭包（API连接器注入的 Request.Builder / HttpUrl.Builder 描述符面）
            "okhttp3.Request",
            "okhttp3.Request$Builder",
            "okhttp3.HttpUrl",
            "okhttp3.HttpUrl$Builder",
            "okhttp3.Headers",
            "okhttp3.Headers$Builder",
            "okhttp3.MediaType",
            "okhttp3.RequestBody",
            "okhttp3.FormBody",
            "okhttp3.FormBody$Builder",
            "okhttp3.MultipartBody",
            "okhttp3.MultipartBody$Builder",
            "okhttp3.MultipartBody$Part",
            //注入上下文类型（动态API脚本）
            "jakarta.servlet.ServletRequest",
            "jakarta.servlet.http.HttpServletRequest",
            "org.noear.solon.core.handle.Context",
            "org.noear.solon.core.util.MultiMap",
            //liquor 执行契约（仅 Execable/ExecuteException；Scripts/Exprs/CodeSpec/ParamSpec 全禁，防绕过门面）
            "org.noear.liquor.eval.Execable",
            "org.noear.liquor.eval.ExecuteException",
            //插桩与模板自身引用（ScriptDeadline 为插桩目标，另两个为模板 catch 类型）
            "com.openloom.core.script.ScriptDeadline",
            "com.openloom.core.script.ScriptTimeoutException",
            "com.openloom.core.script.ScriptSecurityException",
            //工具类白名单（其余 com.openloom.common.utils / com.openloom.core.utils 全禁）
            "com.openloom.common.utils.StringUtils",
            "com.openloom.common.utils.ListUtils",
            "com.openloom.common.utils.DateUtils",
            "com.openloom.common.utils.HashUtils",
            "com.openloom.common.utils.Convert",
            "com.openloom.common.utils.EnumTools",
            "com.openloom.common.utils.JsonUtils",
            "com.openloom.common.utils.TreeUtils",
            //注入助手与请求体封装类型
            "com.openloom.core.service.impl.flow.FlowScriptAssistant",
            "com.openloom.core.service.impl.http.HttpSupport$Body");

    /**
     * 基线前缀规则（禁/放双集合，最长匹配优先）
     */
    private static final List<PrefixRule> BASELINE_PREFIXES = List.of(
            //放行大前缀
            new PrefixRule("java.lang.", true),
            new PrefixRule("java.util.", true),
            new PrefixRule("java.util.concurrent.atomic.", true),
            new PrefixRule("java.util.stream.", true),
            new PrefixRule("java.util.regex.", true),
            new PrefixRule("java.util.function.", true),
            new PrefixRule("java.util.spi.", true),
            new PrefixRule("java.util.random.", true),
            new PrefixRule("java.math.", true),
            new PrefixRule("java.time.", true),
            new PrefixRule("java.text.", true),
            new PrefixRule("org.slf4j.", true),
            new PrefixRule("com.easy.query.", true),
            new PrefixRule("com.openloom.common.constant.", true),
            new PrefixRule("com.openloom.common.exception.", true),
            new PrefixRule("com.openloom.common.domain.", true),
            new PrefixRule("com.openloom.core.constant.", true),
            new PrefixRule("com.openloom.core.domain.", true),
            //java.lang 内的禁行子域与危险类族
            new PrefixRule("java.lang.System", false),
            new PrefixRule("java.lang.Thread", false),
            new PrefixRule("java.lang.Process", false),
            new PrefixRule("java.lang.ClassLoader", false),
            new PrefixRule("java.lang.Module", false),
            new PrefixRule("java.lang.StackWalker", false),
            new PrefixRule("java.lang.instrument.", false),
            new PrefixRule("java.lang.management.", false),
            new PrefixRule("java.lang.foreign.", false),
            new PrefixRule("java.lang.classfile.", false),
            new PrefixRule("java.lang.ref.", false),
            new PrefixRule("java.lang.reflect.", false),
            new PrefixRule("java.lang.invoke.", false),
            new PrefixRule("java.lang.runtime.", false),
            new PrefixRule("java.lang.constant.", false),
            //java.util 内的禁行子域与危险类
            new PrefixRule("java.util.concurrent.", false),
            new PrefixRule("java.util.logging.", false),
            new PrefixRule("java.util.zip.", false),
            new PrefixRule("java.util.jar.", false),
            new PrefixRule("java.util.prefs.", false),
            new PrefixRule("java.util.ResourceBundle", false),
            //utils 包全禁（仅上方 8 个精确放行项例外）
            new PrefixRule("com.openloom.common.utils.", false),
            new PrefixRule("com.openloom.core.utils.", false));

    /**
     * 当前生效的规则快照（基线 + 追加配置解析结果），volatile 整替保证读写一致
     */
    private static volatile Snapshot snapshot = new Snapshot("", Set.of(), BASELINE_PREFIXES);

    private ScriptSandbox() {
    }

    /**
     * 判定类型（JVM 二进制名，点分、内嵌类保留 $）是否允许被脚本引用。
     * <p>
     * 类引用白名单已取消：除空名外一律放行。危险方法调用仍由 {@link BytecodeGuard} 拦截。
     *
     * @param binaryName 类型二进制名
     * @return 是否放行（空名拒绝，其余放行）
     */
    public static boolean isAllowed(String binaryName) {
        return binaryName != null && !binaryName.isEmpty();
    }

    /**
     * 判定类型是否命中场景禁用规则（查询脚本等受限场景使用）。
     * <p>规则项以 "." 结尾表示包前缀，其余为精确类名（含其内嵌类）；
     * 禁用规则优先于类访问放行判定。</p>
     *
     * @param binaryName 类型二进制名
     * @param denyRules  禁用规则集合
     * @return 是否命中禁用规则
     */
    public static boolean isDenied(String binaryName, Set<String> denyRules) {
        if (binaryName == null || binaryName.isEmpty() || denyRules == null || denyRules.isEmpty()) {
            return false;
        }
        for (String rule : denyRules) {
            if (rule.endsWith(".")) {
                if (binaryName.startsWith(rule)) {
                    return true;
                }
            } else if (binaryName.equals(rule) || binaryName.startsWith(rule + "$")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 刷新配置追加白名单（懒加载：配置值未变化时直接复用当前快照）
     * <p>
     * 调用时机为脚本编译（冷路径）；执行期类加载白名单否决只读快照，无配置读取开销。
     */
    public static void refreshExtra() {
        String raw = readExtraConfig();
        Snapshot current = snapshot;
        if (raw.equals(current.raw)) {
            return;
        }
        Set<String> extraExact = new HashSet<>();
        List<PrefixRule> prefixRules = new ArrayList<>(BASELINE_PREFIXES);
        for (String item : raw.split(",")) {
            String entry = item.trim();
            if (entry.isEmpty()) {
                continue;
            }
            if (entry.endsWith("*")) {
                entry = entry.substring(0, entry.length() - 1);
            }
            if (entry.endsWith(".")) {
                prefixRules.add(new PrefixRule(entry, true));
            } else {
                extraExact.add(entry);
            }
        }
        snapshot = new Snapshot(raw, extraExact, prefixRules);
    }

    /**
     * import 预检（已废弃：类引用白名单取消后不再拒绝任何 import）。
     *
     * @param importLine 单条 import 语句
     */
    public static void checkImportLine(String importLine) {
        //类引用白名单已取消，所有 import 均放行
    }

    /**
     * import 预检（带场景禁用规则）：类访问白名单已取消，本方法仅校验禁用规则。
     *
     * @param importLine 单条 import 语句
     * @param denyRules  场景禁用规则集合
     * @throws ScriptSecurityException 导入命中禁用规则时
     */
    public static void checkImportLine(String importLine, Set<String> denyRules) {
        if (importLine == null || denyRules == null || denyRules.isEmpty()) {
            return;
        }
        String body = importLine.trim();
        if (!body.startsWith("import ")) {
            return;
        }
        body = body.substring("import ".length()).trim();
        if (body.startsWith("static ")) {
            body = body.substring("static ".length()).trim();
        }
        if (body.endsWith(";")) {
            body = body.substring(0, body.length() - 1).trim();
        }
        String target = body.endsWith(".*") ? body.substring(0, body.length() - 1) : body;
        if (isDenied(target, denyRules)) {
            throw new ScriptSecurityException("脚本沙箱拒绝：当前场景禁止访问类[" + target + "]");
        }
    }

    /**
     * 校验导入目标类（import 的类是源码点分写法，内嵌类可用点或 $ 书写，此处按候选切分判定；
     * 最终边界仍在运行期类加载否决，此处为 fail-fast 提示层）
     *
     * @param dottedName 点分类型名
     * @param importLine 原 import 行（用于报错文案）
     */
    private static void requireImportType(String dottedName, String importLine) {
        if (!isAllowedImportType(dottedName)) {
            rejectImport(importLine, dottedName);
        }
    }

    /**
     * 抛出导入拒绝异常
     *
     * @param importLine 原 import 行
     * @param target     被拒目标
     */
    private static void rejectImport(String importLine, String target) {
        throw new ScriptSecurityException("脚本沙箱拒绝：[" + importLine + "]引用了类访问白名单之外的类[" + target + "]"
                + "，如确需使用请在参数配置的[" + ConfigKey.SCRIPT_WHITELIST_EXTRA + "]中追加（仅可追加放行）");
    }

    /**
     * 判定导入目标类是否在白名单内（尝试全点分与各内嵌切分候选）
     *
     * @param dottedName 点分类型名（如 com.openloom.core.service.impl.http.HttpSupport.Body）
     * @return 是否有候选命中白名单
     */
    private static boolean isAllowedImportType(String dottedName) {
        if (isAllowed(dottedName)) {
            return true;
        }
        String[] parts = dottedName.split("\\.");
        //内嵌类源码点分名与二进制 $ 名互转：依次把右起 k 段用 $ 连接后重试
        for (int cut = parts.length - 1; cut >= 1; cut--) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < cut; i++) {
                if (i > 0) {
                    sb.append('.');
                }
                sb.append(parts[i]);
            }
            for (int j = cut; j < parts.length; j++) {
                sb.append('$').append(parts[j]);
            }
            if (isAllowed(sb.toString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 前缀匹配三态：取最长命中；同长时放行优先（配置追加可覆盖同长基线禁项）
     *
     * @param rules 前缀规则集
     * @param name  待判名
     * @return 1=最长命中为放行；-1=最长命中为禁；0=无命中
     */
    private static int matchPrefixState(List<PrefixRule> rules, String name) {
        int bestLen = -1;
        boolean bestAllow = false;
        for (PrefixRule rule : rules) {
            if (name.startsWith(rule.prefix)) {
                int len = rule.prefix.length();
                if (len > bestLen || (len == bestLen && rule.allow && !bestAllow)) {
                    bestLen = len;
                    bestAllow = rule.allow;
                }
            }
        }
        if (bestLen < 0) {
            return 0;
        }
        return bestAllow ? 1 : -1;
    }

    /**
     * 读取追加白名单配置
     *
     * @return 配置值；未配置或非容器环境（如单元测试）时返回空串
     */
    private static String readExtraConfig() {
        try {
            ScriptConfigProvider configService = ScriptConfigProviders.get();
            if (configService != null) {
                String value = configService.getString(ConfigKey.SCRIPT_WHITELIST_EXTRA);
                return value == null ? "" : value;
            }
        } catch (Exception e) {
            //非容器环境下无配置服务，视为无追加
        }
        return "";
    }

    /**
     * 前缀规则条目：prefix 为点分前缀（包前缀保留尾点；类名族前缀不带尾点）
     *
     * @param prefix 前缀
     * @param allow  是否为放行规则
     */
    private record PrefixRule(String prefix, boolean allow) {
    }

    /**
     * 规则快照：基线 + 追加配置解析结果的不可变视图
     *
     * @param raw         追加配置原始值（用于变更检测）
     * @param extraExact  追加的精确放行集合
     * @param prefixRules 合并后的前缀规则表
     */
    private record Snapshot(String raw, Set<String> extraExact, List<PrefixRule> prefixRules) {
    }
}
