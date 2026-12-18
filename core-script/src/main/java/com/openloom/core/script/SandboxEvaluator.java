package com.openloom.core.script;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.HashUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.liquor.DynamicCompiler;
import org.noear.liquor.Utils;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.Execable;
import org.noear.liquor.eval.ExecuteException;
import org.noear.liquor.eval.LRUCache;
import org.noear.liquor.eval.ParamSpec;

import javax.tools.StandardLocation;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 沙箱脚本评估器：复刻 Liquor {@code LiquorEvaluator} 的编译、缓存与模板机制，
 * 替代其默认单例成为平台脚本引擎，接入三项机制：
 * <p>
 * <ul>
 * <li><b>沙箱</b>：类加载链路换用 {@link SandboxClassLoader}（定义前守护 + 加载前否决），
 * 另在源码 import 语句上做 fail-fast 预检；</li>
 * <li><b>超时</b>：执行期按 {@link ScriptScene} 压入超时预算（{@link ScriptDeadline}），
 * 编译产物已由守卫注入检查点，超时以同线程异常中断；</li>
 * <li><b>分代</b>：带 {@link ScriptIdentity} 的执行按“脚本记录 + 内容版本”独占一个
 * {@link SandboxClassLoader}，换代即弃旧代，类数上限由活跃脚本数决定；无身份执行
 * （保存校验、调试、巡检）沿用缓存/临时类加载器按构建次数轮换。</li>
 * </ul>
 * 与 Liquor 原版的差异（其余逐字符复刻以保持行为兼容）：
 * <ol>
 * <li>生成模板的 catch 分支前置 {@code ScriptTimeoutException | ScriptSecurityException} 直通
 * （沙箱拒绝与超时不被包装为 ExecuteException）；</li>
 * <li>不复刻 eval 的"参数自动绑定"（按运行时值类型推导声明，null 值会导致 NPE），
 * 调用方须显式声明参数集；</li>
 * <li>编译前刷新白名单追加配置（值未变化时内部复用快照）。</li>
 * </ol>
 * 线程安全：编译由内部互斥锁串行，缓存与命名计数为并发安全结构，与 Liquor 原版一致。
 */
@XSlf4j
public class SandboxEvaluator {
    /**
     * 编译产物缓存容量（与 Liquor 默认一致）
     */
    private static final int CACHE_CAPACITY = 2048;
    /**
     * 无身份临时类加载器复用上限，超限重建以限制元空间占用（与 Liquor 默认一致）
     */
    private static final int TEMP_CLASS_LOADER_REUSE_LIMIT = 2048;
    /**
     * 无身份缓存路径的构建次数轮换上限：超过即换新类加载器并清空缓存，
     * 避免保存校验、调试与巡检长期占用类元数据
     */
    private static final int CACHED_CLASS_LOADER_BUILD_LIMIT = 512;
    /**
     * 分代数量默认上限（与缓存容量同量级）
     */
    private static final int DEFAULT_MAX_GENERATIONS = 2048;
    /**
     * 分代配置的进程内缓存有效期（毫秒）：系统参数修改后最多延迟该时长生效
     */
    private static final long GENERATION_SETTINGS_TTL_MS = 30_000L;
    /**
     * 编译上限下限（毫秒）：短超时场景（1~3 秒）的冷编译仍应有足够的独立预算
     */
    private static final long MIN_COMPILE_TIMEOUT_MS = 10_000L;
    /**
     * 编译上限上限（毫秒）：超出即判定编译异常（javac 不可中断，只能在编译结束后识别）
     */
    private static final long MAX_COMPILE_TIMEOUT_MS = 120_000L;
    /**
     * 编译上限相对执行预算的放宽倍数
     */
    private static final double COMPILE_TIMEOUT_FACTOR = 3.0;
    /**
     * 编译耗时超过该值记 warn（毫秒）
     */
    private static final long COMPILE_SLOW_WARN_MS = 5_000L;
    /**
     * 等编译锁超过该值记 warn（毫秒）：编译锁不可中断，排队时间需要可观测
     */
    private static final long COMPILE_LOCK_WARN_MS = 1_000L;
    /**
     * 纳秒转毫秒
     */
    private static final long NANOS_PER_MILLI = 1_000_000L;
    /**
     * 平台类路径锚点：本类（openloom-core）、业务异常（openloom-common）、执行契约（liquor）
     */
    private static final List<Class<?>> PLATFORM_ANCHORS = List.of(
            SandboxEvaluator.class, BusinessException.class, Execable.class);

    /**
     * 父类加载器（脚本可见的平台类路径来源）
     */
    private final ClassLoader parentClassLoader;
    /**
     * 场景禁用规则（空集合表示不额外禁用）
     */
    private final Set<String> denyRules;
    /**
     * 全局导入（固定三项，与 Liquor 一致）
     */
    private final List<String> globalImports = new ArrayList<>();
    /**
     * 缓存模式的编译产物缓存（仅无身份路径使用）
     */
    private final LRUCache<CodeSpec, Execable> cachedMap = new LRUCache<>(CACHE_CAPACITY);
    /**
     * 编译产物类名序号
     */
    private final AtomicLong nameIdx = new AtomicLong(0L);
    /**
     * 编译互斥锁（javac 动态编译与类加载器轮换须串行）
     */
    private final ReentrantLock lock = new ReentrantLock();
    /**
     * 有身份执行的脚本代次表
     */
    private final ScriptGenerations generations = new ScriptGenerations();
    /**
     * 分代开关与上限的进程内短缓存：避免每次解析都穿透配置服务（数据库查询与告警日志）
     */
    private volatile GenerationSettings generationSettings;

    /**
     * Liquor 动态编译器（线程不安全，由 lock 串行保护）
     */
    private final DynamicCompiler compiler;
    /**
     * 缓存模式使用的沙箱类加载器（无身份路径）
     */
    private SandboxClassLoader cachedClassLoader;
    /**
     * 非缓存模式使用的临时沙箱类加载器（无身份路径）
     */
    private SandboxClassLoader tempClassLoader;
    /**
     * 临时类加载器已复用次数
     */
    private int tempCount = 0;
    /**
     * 缓存类加载器已构建次数
     */
    private int cachedBuilds = 0;

    /**
     * 构造评估器（父加载器取线程上下文类加载器）
     */
    public SandboxEvaluator() {
        this(null);
    }

    /**
     * 构造评估器
     *
     * @param parentClassLoader 父类加载器（为null时取线程上下文类加载器）
     */
    public SandboxEvaluator(ClassLoader parentClassLoader) {
        this(parentClassLoader, Set.of());
    }

    /**
     * 构造评估器（带场景禁用规则）
     *
     * @param parentClassLoader 父类加载器（为null时取线程上下文类加载器）
     * @param denyRules         场景禁用规则
     */
    public SandboxEvaluator(ClassLoader parentClassLoader, Set<String> denyRules) {
        this.parentClassLoader = parentClassLoader;
        this.denyRules = denyRules == null ? Set.of() : Set.copyOf(denyRules);
        this.compiler = new DynamicCompiler(parentClassLoader);
        ensurePlatformClassPath();
        this.cachedClassLoader = new SandboxClassLoader(parentClassLoader, this.denyRules);
        this.compiler.setClassLoader(cachedClassLoader);
        this.tempClassLoader = new SandboxClassLoader(parentClassLoader, this.denyRules);

        globalImports.add(Map.class.getTypeName());
        globalImports.add(Execable.class.getTypeName());
        globalImports.add(ExecuteException.class.getTypeName());
    }

    /**
     * 补充动态编译器的类路径：javac 默认只认启动类路径，独立部署（主程序 jar 与依赖目录分离）时
     * 脚本模板引用的平台类（如沙箱异常类型）会解析失败并报「程序包不存在」；
     * 这里把父加载器位置、进程类路径与平台锚点类所在位置显式补进编译器（已存在的去重）。
     */
    private void ensurePlatformClassPath() {
        var seen = new HashSet<String>();
        try {
            var existing = compiler.getStandardFileManager().getLocation(StandardLocation.CLASS_PATH);
            if (existing != null) {
                for (var file : existing) {
                    if (file != null) {
                        seen.add(file.getAbsolutePath());
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("脚本编译器读取类路径失败，按空路径补充", e);
        }
        var candidates = new ArrayList<File>();
        if (parentClassLoader instanceof URLClassLoader urlClassLoader) {
            for (var url : urlClassLoader.getURLs()) {
                collectClassPath(url, candidates);
            }
        }
        var processClassPath = System.getProperty("java.class.path");
        if (processClassPath != null) {
            for (var entry : processClassPath.split(File.pathSeparator)) {
                collectClassPath(entry, candidates);
            }
        }
        for (var anchor : PLATFORM_ANCHORS) {
            var source = anchor.getProtectionDomain().getCodeSource();
            if (source != null && source.getLocation() != null) {
                collectClassPath(source.getLocation(), candidates);
            }
        }
        for (var candidate : candidates) {
            if (!seen.add(candidate.getAbsolutePath())) {
                continue;
            }
            try {
                compiler.addClassPath(candidate);
                log.debug("脚本编译器补充类路径：{}", candidate);
            } catch (IOException e) {
                log.warn("脚本编译器补充类路径失败：{}", candidate, e);
            }
        }
    }

    /**
     * 收集类路径位置（非 file 协议忽略）
     *
     * @param url 类路径 URL
     * @param out 候选清单
     */
    private static void collectClassPath(URL url, List<File> out) {
        if (!"file".equalsIgnoreCase(url.getProtocol())) {
            return;
        }
        try {
            collectClassPath(new File(url.toURI()).getAbsolutePath(), out);
        } catch (Exception ignored) {
            // 无法解析的 URL 不作为候选
        }
    }

    /**
     * 收集类路径位置（不存在的忽略）
     *
     * @param path 类路径文本
     * @param out  候选清单
     */
    private static void collectClassPath(String path, List<File> out) {
        if (path == null || path.isBlank()) {
            return;
        }
        var file = new File(path);
        if (file.exists()) {
            out.add(file);
        }
    }

    /**
     * 编译脚本
     *
     * @param codeSpec 代码申明
     * @return 可执行脚本实例
     * @throws ScriptSecurityException 源码预检或字节码守卫拒绝时
     */
    public Execable compile(CodeSpec codeSpec) {
        if (codeSpec == null) {
            throw new IllegalArgumentException("The codeSpec parameter is null");
        }

        if (!codeSpec.isCached()) {
            //不缓存
            return clazzToExecable(build(codeSpec));
        }
        //缓存
        return cachedMap.computeIfAbsent(codeSpec, _ -> clazzToExecable(build(codeSpec)));
    }

    /**
     * 编译表达式（未声明返回类型时按 Object 返回，与 Liquor Exprs 语义一致）
     *
     * @param codeSpec 代码申明
     * @return 可执行脚本实例
     */
    public Execable compileExpression(CodeSpec codeSpec) {
        if (codeSpec == null) {
            throw new IllegalArgumentException("The codeSpec parameter is null");
        }
        if (codeSpec.getReturnType() == null) {
            codeSpec.returnType(Object.class);
        }
        return compile(codeSpec);
    }

    /**
     * 编译表达式
     *
     * @param code 表达式源码
     * @return 可执行脚本实例
     */
    public Execable compileExpression(String code) {
        return compileExpression(new CodeSpec(code));
    }

    /**
     * 执行脚本（按场景压入超时预算）
     *
     * @param scene   脚本场景（提供超时预算）
     * @param codeSpec 代码申明（须显式声明参数集，不自动绑定）
     * @param context 执行参数
     * @return 脚本返回值
     * @throws ScriptTimeoutException  执行超时被检查点中断时
     * @throws ScriptSecurityException 沙箱拒绝时
     */
    public Object eval(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context) {
        return evalInternal(scene, codeSpec, context, null, null);
    }

    /**
     * 执行脚本（按记录级超时或场景默认压入超时预算）
     *
     * @param scene          脚本场景（记录级超时为空时提供超时预算）
     * @param codeSpec       代码申明（须显式声明参数集，不自动绑定）
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒），null或非正数时按场景默认超时
     * @return 脚本返回值
     * @throws ScriptTimeoutException  执行超时被检查点中断时
     * @throws ScriptSecurityException 沙箱拒绝时
     */
    public Object eval(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context, Integer timeoutSeconds) {
        return evalInternal(scene, codeSpec, context, timeoutSeconds, null);
    }

    /**
     * 执行脚本（按脚本身份分代，同一记录同一版本复用同一类加载器）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒），null或非正数时按场景默认超时
     * @param identity       脚本身份，null等价于无身份执行
     * @return 脚本返回值
     */
    public Object eval(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context,
                       Integer timeoutSeconds, ScriptIdentity identity) {
        return evalInternal(scene, codeSpec, context, timeoutSeconds, identity);
    }

    /**
     * 执行表达式（未声明返回类型时按 Object 返回）
     *
     * @param scene   脚本场景
     * @param codeSpec 代码申明
     * @param context 执行参数
     * @return 表达式结果
     */
    public Object evalExpression(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context) {
        return evalExpression(scene, codeSpec, context, null, null);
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
    public Object evalExpression(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context, Integer timeoutSeconds) {
        return evalExpression(scene, codeSpec, context, timeoutSeconds, null);
    }

    /**
     * 执行表达式（按脚本身份分代）
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒），null或非正数时按场景默认超时
     * @param identity       脚本身份，null等价于无身份执行
     * @return 表达式结果
     */
    public Object evalExpression(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context,
                                 Integer timeoutSeconds, ScriptIdentity identity) {
        if (codeSpec == null) {
            throw new IllegalArgumentException("The codeSpec parameter is null");
        }
        if (codeSpec.getReturnType() == null) {
            codeSpec.returnType(Object.class);
        }
        return evalInternal(scene, codeSpec, context, timeoutSeconds, identity);
    }

    /**
     * 执行表达式
     *
     * @param scene   脚本场景
     * @param code    表达式源码
     * @param context 执行参数
     * @return 表达式结果
     */
    public Object evalExpression(ScriptScene scene, String code, Map<String, Object> context) {
        return evalExpression(scene, new CodeSpec(code), context, null, null);
    }

    /**
     * 执行（统一入口）：有身份走分代，无身份走缓存/临时类加载器。
     * <p>阶段划分：先编译（javac、类加载与字节码扫描不受脚本检查点约束，用独立且更宽的编译上限度量，
     * 不占用执行预算），编译完成后再打开执行超时预算，保证「脚本超时」只代表执行阶段超时。</p>
     *
     * @param scene          脚本场景
     * @param codeSpec       代码申明
     * @param context        执行参数
     * @param timeoutSeconds 记录级超时（秒）
     * @param identity       脚本身份，可为 null
     * @return 脚本返回值
     */
    private Object evalInternal(ScriptScene scene, CodeSpec codeSpec, Map<String, Object> context,
                                Integer timeoutSeconds, ScriptIdentity identity) {
        if (scene == null) {
            throw new IllegalArgumentException("The scene parameter is null");
        }
        if (codeSpec == null) {
            throw new IllegalArgumentException("The codeSpec parameter is null");
        }
        if (codeSpec.getCode() == null || codeSpec.getCode().isEmpty()) {
            throw new IllegalArgumentException("The codeSpec code is empty");
        }

        //阶段一：编译（独立预算，结束后重算执行预算）
        long compileStart = System.nanoTime();
        Execable execable;
        try {
            execable = identity == null ? compile(codeSpec) : resolve(codeSpec, identity);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new ExecuteException(e);
        }
        checkCompileBudget(scene, timeoutSeconds, codeSpec, (System.nanoTime() - compileStart) / NANOS_PER_MILLI);

        //阶段二：执行（超时预算只包裹 exec，编译耗时不再消耗执行预算）
        try (ScriptDeadline.Scope ignored = ScriptDeadline.open(scene, timeoutSeconds)) {
            return execable.exec(context);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new ExecuteException(e);
        }
    }

    /**
     * 校验编译阶段耗时：超过独立编译上限时抛「编译超时」（与执行超时错误信息区分），
     * 接近上限时记 warn 便于发现热点脚本冷编译问题。
     * <p>javac 在编译锁内执行且不可中断，本方法只能在编译结束后识别超限，用于避免继续执行已无意义的脚本。</p>
     *
     * @param scene          脚本场景
     * @param timeoutSeconds 记录级超时（秒）
     * @param codeSpec       代码申明（取指纹用于日志定位）
     * @param compileMs      本次编译耗时（毫秒）
     */
    private void checkCompileBudget(ScriptScene scene, Integer timeoutSeconds, CodeSpec codeSpec, long compileMs) {
        long execBudgetMs = timeoutSeconds != null && timeoutSeconds > 0
                ? timeoutSeconds * 1000L : scene.getTimeoutMs();
        long compileLimitMs = Math.min(MAX_COMPILE_TIMEOUT_MS,
                Math.max(MIN_COMPILE_TIMEOUT_MS, (long) (execBudgetMs * COMPILE_TIMEOUT_FACTOR)));
        if (compileMs > compileLimitMs) {
            log.error("脚本编译超时（区别于执行超时）：场景[{}]，编译耗时{}ms超过编译上限{}ms，本次不执行，脚本指纹={}",
                    scene.name(), compileMs, compileLimitMs, fingerprint(codeSpec));
            throw new ScriptCompileTimeoutException(scene.name(), compileMs, compileLimitMs);
        }
        if (compileMs > COMPILE_SLOW_WARN_MS) {
            log.warn("脚本编译耗时较长：场景[{}]，编译{}ms（不计入执行超时预算），脚本指纹={}",
                    scene.name(), compileMs, fingerprint(codeSpec));
        }
    }

    /**
     * 执行已编译脚本（批量执行复用编译产物，不重复编译；按场景压入超时预算）
     *
     * @param scene    脚本场景
     * @param execable 已编译脚本实例
     * @param context  执行参数
     * @return 脚本返回值
     */
    public Object exec(ScriptScene scene, Execable execable, Map<String, Object> context) {
        if (scene == null) {
            throw new IllegalArgumentException("The scene parameter is null");
        }
        if (execable == null) {
            throw new IllegalArgumentException("The execable parameter is null");
        }
        try (ScriptDeadline.Scope ignored = ScriptDeadline.open(scene, null)) {
            return execable.exec(context);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new ExecuteException(e);
        }
    }

    /**
     * 按脚本身份解析可执行实例：版本与内容指纹均命中当前代则复用，否则编译并换代
     *
     * @param codeSpec 代码申明
     * @param identity 脚本身份
     * @return 可执行脚本实例
     */
    public Execable resolve(CodeSpec codeSpec, ScriptIdentity identity) {
        if (identity == null || !isGenerationEnabled()) {
            return compile(codeSpec);
        }
        String fingerprint = fingerprint(codeSpec);
        String versionToken = identity.versionToken() == null ? fingerprint : identity.versionToken();

        ScriptGeneration generation = generations.get(identity.recordKey());
        if (generation != null && generation.matches(versionToken, fingerprint)) {
            return generation.touch();
        }

        long waitStart = System.nanoTime();
        lock.lock();
        logLockWait(waitStart, identity.recordKey());
        try {
            generation = generations.get(identity.recordKey());
            if (generation != null && generation.matches(versionToken, fingerprint)) {
                return generation.touch();
            }
            ScriptSandbox.refreshExtra();
            SandboxClassLoader loader = new SandboxClassLoader(parentClassLoader, denyRules);
            Execable execable;
            try {
                compiler.setClassLoader(loader);
                execable = clazzToExecable(compileIn(codeSpec, loader));
            } finally {
                //DynamicCompiler 会强引用最后一次 set 的加载器，编译后切回临时加载器解除钉住
                compiler.setClassLoader(tempClassLoader);
            }
            ScriptGeneration previous = generations.put(identity.recordKey(),
                    new ScriptGeneration(identity, versionToken, fingerprint, loader, execable));
            if (previous != null && log.isDebugEnabled()) {
                log.debug("脚本代次替换：{}(旧代待GC)", identity.recordKey());
            }
            generations.evictIfNeeded(maxGenerations());
            return execable;
        } catch (ScriptSecurityException | ScriptTimeoutException e) {
            //沙箱拒绝/超时原样穿透，不建代
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            lock.unlock();
        }
    }

    /**
     * 弃用某条脚本记录的当前代（发布/保存等已知变更点主动调用）
     *
     * @param recordKey 记录级身份键
     * @return 是否弃用了已存在的代
     */
    public boolean discard(String recordKey) {
        return generations.remove(recordKey);
    }

    /**
     * 当前代次数量（用于观测与测试）
     *
     * @return 代次数量
     */
    public int generationCount() {
        return generations.size();
    }

    /**
     * 构建脚本类（无身份路径：编译 + 定义 + 装入）
     *
     * @param codeSpec 代码申明
     * @return 已装入的脚本类
     */
    private Class<?> build(CodeSpec codeSpec) {
        //白名单追加配置在每次编译前刷新（值未变化时内部复用快照）
        ScriptSandbox.refreshExtra();

        boolean isCached = codeSpec.isCached();

        long waitStart = System.nanoTime();
        lock.lock();
        logLockWait(waitStart, null);
        try {
            if (isCached) {
                if (cachedBuilds++ >= CACHED_CLASS_LOADER_BUILD_LIMIT) {
                    cachedClassLoader = new SandboxClassLoader(parentClassLoader, denyRules);
                    cachedMap.clear();
                    cachedBuilds = 0;
                }
                compiler.setClassLoader(cachedClassLoader);
            } else {
                if (tempCount++ > TEMP_CLASS_LOADER_REUSE_LIMIT) {
                    tempClassLoader = new SandboxClassLoader(parentClassLoader, denyRules);
                    tempCount = 0;
                }
                compiler.setClassLoader(tempClassLoader);
            }
            return compileIn(codeSpec, compiler.getClassLoader());
        } catch (ScriptSecurityException | ScriptTimeoutException e) {
            //沙箱拒绝/超时原样穿透，供调用方识别独立失败语义
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            lock.unlock();
        }
    }

    /**
     * 记录编译锁等待耗时：编译锁不可中断，热点脚本冷编译期间其他脚本都在同一把锁上排队，
     * 等待过久时至少留下可观测日志（不改变串行语义）。
     *
     * @param waitStart 开始等锁的 System.nanoTime
     * @param recordKey 脚本记录身份键（可为null）
     */
    private static void logLockWait(long waitStart, String recordKey) {
        long waitedMs = (System.nanoTime() - waitStart) / NANOS_PER_MILLI;
        if (waitedMs >= COMPILE_LOCK_WARN_MS) {
            log.warn("脚本编译等锁{}ms（编译锁串行且不可中断，record={}）", waitedMs, recordKey == null ? "-" : recordKey);
        }
    }

    /**
     * 在当前编译器上下文里组装源码、编译并装入指定类加载器
     *
     * @param codeSpec 代码申明
     * @param loader   目标类加载器（须已由调用方 setClassLoader）
     * @return 已装入的脚本类
     * @throws ClassNotFoundException 编译产物未能装入目标加载器时
     */
    private Class<?> compileIn(CodeSpec codeSpec, ClassLoader loader) throws ClassNotFoundException {
        String clazzName = addSource(codeSpec);
        compiler.build();
        return loader.loadClass(clazzName);
    }

    /**
     * 组装源码并提交编译器（模板复刻自 Liquor LiquorEvaluator#addSource，差异见类注释）
     *
     * @param codeSpec 代码申明
     * @return 编译产物类名
     */
    private String addSource(CodeSpec codeSpec) {
        //1.分离导入代码
        Set<String> importBuilder = new TreeSet<>();
        StringBuilder codeBuilder = new StringBuilder();

        //全局导入
        for (String imp : globalImports) {
            importBuilder.add("import " + imp + ";\n");
        }

        //申明导入（沙箱预检）
        for (String imp : codeSpec.getImports()) {
            ScriptSandbox.checkImportLine("import " + imp + ";", denyRules);
            importBuilder.add("import " + imp + ";\n");
        }

        //代码导入
        if (codeSpec.getCode().contains("import ")) {
            BufferedReader reader = new BufferedReader(new StringReader(codeSpec.getCode()));
            try {
                String line;
                String lineTrim;
                while ((line = reader.readLine()) != null) {
                    lineTrim = line.trim();
                    if (lineTrim.startsWith("import ")) {
                        ScriptSandbox.checkImportLine(lineTrim, denyRules);
                        importBuilder.add(lineTrim + "\n");
                    } else {
                        codeBuilder.append(line).append("\n");
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        } else {
            codeBuilder.append(codeSpec.getCode());
        }

        //2.构建代码申明
        String clazzName = "Execable$" + nameIdx.incrementAndGet();
        StringBuilder code = new StringBuilder();
        if (!importBuilder.isEmpty()) {
            for (String impCode : importBuilder) {
                code.append(impCode);
            }
            code.append("\n");
        }
        code.append("public class ").append(clazzName).append(" implements Execable {\n");
        {
            code.append("  public Object exec(Map<String, Object> context) throws ExecuteException {\n");
            code.append("    try {\n");
            if (codeSpec.getReturnType() == null) {
                code.append("      execDo(context");
            } else {
                code.append("      return execDo(context");
            }
            code.append(");\n");
            code.append("    } catch(com.openloom.core.script.ScriptTimeoutException | com.openloom.core.script.ScriptSecurityException e) {\n");
            code.append("      throw e;\n");
            code.append("    } catch(Throwable e) {\n");
            code.append("      throw new ExecuteException(e);\n");
            code.append("    }\n");
            if (codeSpec.getReturnType() == null) {
                code.append("    return null;\n");
            }
            code.append("  }\n\n");
            code.append("  public ");
            if (codeSpec.getReturnType() != null) {
                String typeName = Utils.getTypeName(codeSpec.getReturnType());
                code.append(typeName);
            } else {
                code.append("void");
            }
            code.append(" execDo(Map<String, Object> _$$) throws Throwable\n");
            code.append("  {\n");
            if (codeSpec.getParameters() != null && !codeSpec.getParameters().isEmpty()) {
                for (ParamSpec ps : codeSpec.getParameters()) {
                    String typeName = ps.getTypeName();

                    code.append("    ").append(typeName).append(" ").append(ps.getName())
                            .append(" = ")
                            .append("(").append(typeName).append(")_$$.get(\"").append(ps.getName()).append("\");")
                            .append("\n");
                }
            }

            if (codeSpec.getCode().indexOf(';') < 0) {
                //没有 ";" 号（支持表达式）
                if (codeSpec.getReturnType() == null) {
                    //没返回
                    code.append("    ").append(codeSpec.getCode()).append(";\n");
                } else {
                    //有返回
                    code.append("    return ").append(codeSpec.getCode()).append(";\n");
                }
            } else {
                //有 ";" 号，说明是完整的语句（已提前构建）
                code.append("    ").append(codeBuilder).append("\n");
            }

            code.append("  }\n");
        }
        code.append("}");
        if (log.isDebugEnabled()) {
            log.debug("-- OpenloomScript Class Start({}) --\n{}\n-- End({}) --", clazzName, code, clazzName);
        }
        compiler.addSource(clazzName, code.toString());
        return clazzName;
    }

    /**
     * 脚本类实例化
     *
     * @param clazz 脚本类
     * @return 可执行脚本实例
     */
    private Execable clazzToExecable(Class<?> clazz) {
        try {
            return (Execable) clazz.getConstructor().newInstance();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 内容指纹：源码 + 导入 + 参数声明 + 返回类型
     * <p>
     * Liquor CodeSpec 的等值判定不含 imports，不能直接作为代次键；这里显式纳入全部影响编译产物的因素。
     *
     * @param codeSpec 代码申明
     * @return md5 指纹
     */
    private String fingerprint(CodeSpec codeSpec) {
        StringBuilder builder = new StringBuilder(64);
        builder.append(codeSpec.getCode() == null ? "" : codeSpec.getCode());
        builder.append('\u0001');
        Collection<String> imports = codeSpec.getImports();
        if (imports != null && !imports.isEmpty()) {
            imports.stream().sorted().forEach(item -> builder.append(item).append('\u0002'));
        }
        builder.append('\u0003');
        Collection<ParamSpec> parameters = codeSpec.getParameters();
        if (parameters != null) {
            for (ParamSpec parameter : parameters) {
                builder.append(parameter.getName()).append(':').append(parameter.getTypeName()).append(';');
            }
        }
        builder.append('\u0004');
        if (codeSpec.getReturnType() != null) {
            builder.append(Utils.getTypeName(codeSpec.getReturnType()));
        }
        return HashUtils.md5(builder.toString());
    }

    /**
     * 分代开关（关闭后退回单加载器轮换，用于快速回滚）
     *
     * @return 是否启用分代
     */
    private boolean isGenerationEnabled() {
        return generationSettings().enabled();
    }

    /**
     * 分代数量上限
     *
     * @return 上限值（非正数时取默认）
     */
    private int maxGenerations() {
        return generationSettings().maxGenerations();
    }

    /**
     * 读取分代开关与上限：与脚本超时同口径走系统参数（缓存 → sys_config → yml 兜底），
     * 结果带进程内短缓存（有效期 {@value #GENERATION_SETTINGS_TTL_MS} 毫秒），修改后最多延迟该时长生效；
     * 非容器环境（如单元测试）无配置服务时使用默认值
     *
     * @return 分代设置快照
     */
    private GenerationSettings generationSettings() {
        var cached = generationSettings;
        long now = System.currentTimeMillis();
        if (cached != null && cached.expireAt() > now) {
            return cached;
        }
        boolean enabled = true;
        int max = DEFAULT_MAX_GENERATIONS;
        try {
            ScriptConfigProvider configService = ScriptConfigProviders.get();
            if (configService != null) {
                Boolean enabledValue = configService.getBoolean(ConfigKey.SCRIPT_GENERATION_ENABLED);
                enabled = enabledValue == null || enabledValue;
                Integer maxValue = configService.getInteger(ConfigKey.SCRIPT_MAX_GENERATIONS);
                max = maxValue != null && maxValue > 0 ? maxValue : DEFAULT_MAX_GENERATIONS;
            }
        } catch (Exception e) {
            //非容器环境（如单元测试）下无配置服务，按默认值处理
        }
        var settings = new GenerationSettings(enabled, max, now + GENERATION_SETTINGS_TTL_MS);
        generationSettings = settings;
        return settings;
    }

    /**
     * 分代设置快照
     *
     * @param enabled        是否启用分代
     * @param maxGenerations 代次数上限
     * @param expireAt       缓存过期时刻（epoch 毫秒）
     */
    private record GenerationSettings(boolean enabled, int maxGenerations, long expireAt) {
    }
}