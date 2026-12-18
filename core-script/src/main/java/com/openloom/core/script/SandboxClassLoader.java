package com.openloom.core.script;

import org.noear.liquor.DynamicClassLoader;
import org.noear.liquor.MemoryByteCode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 脚本沙箱类加载器：在 Liquor 动态类加载器的类定义与类加载两个入口上加装沙箱。
 * <p>
 * <ul>
 * <li>{@link #defineClass(MemoryByteCode)}：javac 编译产物在定义前先经 {@link BytecodeGuard} 处理
 * （引用点白名单扫描 + 超时检查点插桩），守卫过程 fail-closed，异常即拒绝定义；</li>
 * <li>{@link #loadClass(String, boolean)}：所有运行期类加载先经 {@link ScriptSandbox} 白名单否决，
 * 封堵脚本对白名单外类型的运行期引用（含经泛型签名、方法句柄等间接路径的引用）；</li>
 * <li>{@link #prepareClasses()}：跳过历史被拒产物——基类字节码表无删除接口，被拒编译的产物会残留在表中，
 * 若不记录跳过，后续每次编译都会重扫历史失败产物并把本次编译一并毒化。</li>
 * </ul>
 * 实例生命周期有两条：有身份执行按“脚本记录 + 内容版本”分代，一代一实例，弃代后
 * 随类加载器被 GC 卸载，类数上限由活跃脚本数决定；无身份执行（保存校验、调试、巡检）
 * 由评估器的缓存/临时类加载器按构建次数轮换。被拒记录随实例存亡。
 * <p>
 * 类名 {@code Execable$N} 中的 {@code $} 仅为命名风格，不表示内嵌关系。
 */
public class SandboxClassLoader extends DynamicClassLoader {
    /**
     * 守卫拒绝过的编译产物类名（基类字节码表无删除接口，以记录替代删除）
     */
    private final Set<String> rejectedNames = ConcurrentHashMap.newKeySet();
    /**
     * 场景禁用规则（空集合表示不额外禁用）
     */
    private final Set<String> denyRules;

    /**
     * 构造沙箱类加载器
     *
     * @param parent 父类加载器（为null时取线程上下文类加载器，与 Liquor 行为一致）
     */
    public SandboxClassLoader(ClassLoader parent) {
        this(parent, Set.of());
    }

    /**
     * 构造沙箱类加载器（带场景禁用规则）
     *
     * @param parent    父类加载器
     * @param denyRules 场景禁用规则集合
     */
    public SandboxClassLoader(ClassLoader parent, Set<String> denyRules) {
        super(parent);
        this.denyRules = denyRules == null ? Set.of() : Set.copyOf(denyRules);
    }

    /**
     * 预处理类：等价复刻基类语义（对未定义类逐个定义），额外跳过被拒产物；
     * 基类以 {@code MemoryByteCode.defined} 判定已定义，此处以 {@link #findLoadedClass} 等价替代
     * （守卫失败的类不会进入 JVM，故两者对"已成功定义"判定一致）。
     */
    @Override
    protected void prepareClasses() {
        for (String name : getClassNames()) {
            if (isRejected(name) || findLoadedClass(name) != null) {
                continue;
            }
            MemoryByteCode byteCode = getClassBytes(name);
            if (byteCode != null) {
                defineClass(byteCode);
            }
        }
    }

    /**
     * 判定类名是否属于被拒产物（含内部类连坐：外层类被拒后其内部类/匿名类无独立价值）
     *
     * @param name 类二进制名
     * @return 是否属于被拒产物
     */
    private boolean isRejected(String name) {
        if (rejectedNames.contains(name)) {
            return true;
        }
        int idx = name.lastIndexOf('$');
        while (idx > 0) {
            if (rejectedNames.contains(name.substring(0, idx))) {
                return true;
            }
            idx = name.lastIndexOf('$', idx - 1);
        }
        return false;
    }

    /**
     * 加载类：本加载器编译产物交由 {@link #findClass} 走守卫定义；
     * 其余类型先经白名单否决再委派父加载器。
     *
     * @param name    类二进制名（点分、内嵌类保留$）
     * @param resolve 是否解析
     * @return 已加载的类
     * @throws ClassNotFoundException 类型不在类访问白名单内或任何加载器都找不到时
     */
    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> clazz = findLoadedClass(name);
            if (clazz == null) {
                if (ScriptSandbox.isDenied(name, denyRules)) {
                    throw new ClassNotFoundException("脚本沙箱拒绝类加载[" + name + "]：当前场景禁止访问该类");
                }
                if (ScriptSandbox.isAllowed(name)) {
                    clazz = super.loadClass(name, false);
                } else if (getClassBytes(name) != null && !isRejected(name)) {
                    //本加载器已注册的编译产物：由本加载器定义（经 BytecodeGuard 守卫）
                    clazz = findClass(name);
                } else {
                    throw new ClassNotFoundException("脚本沙箱拒绝类加载[" + name + "]：该类型不在类访问白名单内，"
                            + "如确需使用请在参数配置的追加白名单项中配置（仅可追加放行）");
                }
            }
            if (resolve) {
                resolveClass(clazz);
            }
            return clazz;
        }
    }

    /**
     * 定义类：先对编译产物执行沙箱守卫（扫描 + 插桩），守卫后的字节码回写后再定义。
     *
     * @param byteCode 编译产物内存字节码对象
     * @return 已定义的类
     * @throws ScriptSecurityException 守卫拒绝或守卫过程异常时（fail-closed）
     */
    @Override
    protected Class<?> defineClass(MemoryByteCode byteCode) {
        byte[] guarded;
        try {
            guarded = BytecodeGuard.guard(byteCode.getByteCode(), getClassNames(), denyRules);
        } catch (ScriptSecurityException e) {
            //记录拒绝：产物将残留在基类字节码表中，登记后由 prepareClasses 与 loadClass 跳过
            rejectedNames.add(byteCode.getClassName());
            throw e;
        }
        //守卫结果必须回写进产物本身：super.defineClass 读取的是 MemoryByteCode 持有的字节码，
        //不回写就会定义未经扫描与插桩的原始字节码。该流是产物复用的内存缓冲（ByteArrayOutputStream），
        //close() 为空操作，关闭后 reset/write 与 getByteCode 均不受影响
        try (ByteArrayOutputStream outputStream = (ByteArrayOutputStream) byteCode.openOutputStream()) {
            outputStream.reset();
            outputStream.writeBytes(guarded);
        } catch (IOException e) {
            //ByteArrayOutputStream.close() 不抛异常；万一出现说明产物已不可用，fail-closed 拒绝定义
            throw new ScriptSecurityException("沙箱守卫回写字节码失败[" + byteCode.getClassName() + "]", e);
        }
        return super.defineClass(byteCode);
    }
}
