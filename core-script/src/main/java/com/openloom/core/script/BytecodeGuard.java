package com.openloom.core.script;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.RecordComponentVisitor;
import org.objectweb.asm.Type;
import org.objectweb.asm.TypePath;
import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * 脚本字节码沙箱守卫：在 defineClass 之前对 javac 编译产物做两件事。
 * <p>
 * <b>其一：语义引用点白名单扫描（fail-closed）。</b>按"运行期会解析的类型引用"逐点排查
 * （超类、接口、字段/方法描述符、泛型签名、异常表、局部变量表、注解、record 组件、nest/permitted 属性、
 * 常量池中的类/方法句柄/常量动态、栈映射帧），命中类白名单之外的引用即抛 {@link ScriptSecurityException}；
 * 另附指令级硬拒绝规则（java.lang.Class 任意方法、Object 等待唤醒、并行流开关、System 危险方法），
 * 封堵"配置追加放行某类后带出危险能力"的路径。
 * <p>
 * <b>其二：超时检查点插桩。</b>对每个方法在入口（跳过 {@code <init>}/{@code <clinit>}，其循环回边仍插）
 * 与所有回边跳转（循环）前插入 {@code ScriptDeadline.check()} 调用，使脚本无法以长循环挂起线程；
 * 插桩为栈中性操作，不改动栈映射帧。
 * <p>
 * 实现说明：全程使用 ASM Core API（两遍遍历：先扫描后插桩），ClassWriter 使用 COMPUTE_MAXS
 * 且禁用 COMPUTE_FRAMES（其 getCommonSuperClass 会触发父加载器加载类型，与沙箱冲突）；
 * 本类不缓存、不持有状态，线程安全性由调用方（类加载器）保证。
 */
public final class BytecodeGuard {
    /**
     * 插桩目标方法所属类（内部名）
     */
    private static final String DEADLINE_INTERNAL_NAME = "com/openloom/core/script/ScriptDeadline";
    /**
     * 插桩目标方法名（与 ScriptDeadline.check 绑定，改名须同步）
     */
    private static final String CHECK_METHOD_NAME = "check";
    /**
     * 插桩目标方法描述符
     */
    private static final String CHECK_METHOD_DESC = "()V";
    /**
     * System 类指令级禁用的方法（防配置追加放行 System 后带出危险能力）
     */
    private static final Set<String> SYSTEM_DENY_METHODS = Set.of(
            "exit", "halt", "load", "loadLibrary", "setSecurityManager", "setIn", "setOut", "setErr");

    private BytecodeGuard() {
    }

    /**
     * 校验并插桩类字节码
     *
     * @param bytecode  javac 编译产物原始字节码
     * @param selfNames 本次编译产物类名集合（点分名；由本加载器本次定义，扫描时跳过白名单判定）
     * @return 插桩后的字节码
     * @throws ScriptSecurityException 引用白名单之外的类或方法时；或扫描/插桩过程发生任何异常时（fail-closed，绝不返回原始字节码）
     */
    public static byte[] guard(byte[] bytecode, Collection<String> selfNames) {
        return guard(bytecode, selfNames, Set.of());
    }

    /**
     * 校验并插桩类字节码（带场景禁用规则）
     *
     * @param bytecode  javac 编译产物原始字节码
     * @param selfNames 本次编译产物类名集合（点分名；由本加载器本次定义，扫描时跳过白名单判定）
     * @param denyRules 场景禁用规则集合（空集合表示不额外禁用）
     * @return 插桩后的字节码
     * @throws ScriptSecurityException 引用禁用规则命中的类或方法时；或扫描/插桩过程发生任何异常时（fail-closed，绝不返回原始字节码）
     */
    public static byte[] guard(byte[] bytecode, Collection<String> selfNames, Set<String> denyRules) {
        try {
            ClassReader reader = new ClassReader(bytecode);
            //第一遍：只读扫描全部语义引用点
            reader.accept(new ScanClassVisitor(selfNames, denyRules), 0);
            //第二遍：插桩（入口与回边检查点），其余部分原样转发
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            reader.accept(new CheckpointClassVisitor(writer), 0);
            return writer.toByteArray();
        } catch (ScriptSecurityException e) {
            throw e;
        } catch (Throwable e) {
            throw new ScriptSecurityException("脚本字节码沙箱校验失败（fail-closed）: " + e, e);
        }
    }

    /**
     * 引用点扫描访问器：不修改字节码，仅校验
     */
    private static final class ScanClassVisitor extends ClassVisitor {
        /**
         * 本次编译产物类名集合（点分名）
         */
        private final Collection<String> selfNames;
        /**
         * 场景禁用规则集合
         */
        private final Set<String> denyRules;

        private ScanClassVisitor(Collection<String> selfNames, Set<String> denyRules) {
            super(Opcodes.ASM9);
            this.selfNames = selfNames;
            this.denyRules = denyRules == null ? Set.of() : denyRules;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            checkTypeInternal(superName);
            if (interfaces != null) {
                for (String itf : interfaces) {
                    checkTypeInternal(itf);
                }
            }
            checkDeclarationSignature(signature);
        }

        @Override
        public void visitOuterClass(String owner, String name, String descriptor) {
            checkTypeInternal(owner);
            checkDesc(descriptor);
        }

        @Override
        public void visitNestHost(String nestHost) {
            checkTypeInternal(nestHost);
        }

        @Override
        public void visitNestMember(String nestMember) {
            checkTypeInternal(nestMember);
        }

        @Override
        public void visitPermittedSubclass(String permittedSubclass) {
            checkTypeInternal(permittedSubclass);
        }

        @Override
        public void visitInnerClass(String name, String outerName, String innerName, int access) {
            //仅判 name：InnerClasses 属性的 outerName 条目不触发运行期类解析（javac 实测），
            //据此可放行"白名单类的内嵌类"而不放行其外层类
            checkTypeInternal(name);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            checkDesc(descriptor);
            return new AnnotationScanVisitor(this);
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            checkDesc(descriptor);
            return new AnnotationScanVisitor(this);
        }

        @Override
        public RecordComponentVisitor visitRecordComponent(String name, String descriptor, String signature) {
            checkDesc(descriptor);
            checkTypeSignature(signature);
            return new RecordComponentScanVisitor(this);
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            checkDesc(descriptor);
            checkTypeSignature(signature);
            checkConstant(value);
            return new FieldScanVisitor(this);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            checkDesc(descriptor);
            checkDeclarationSignature(signature);
            if (exceptions != null) {
                for (String ex : exceptions) {
                    checkTypeInternal(ex);
                }
            }
            return new ScanMethodVisitor(this);
        }

        /**
         * 判定内部名或描述符形式的类型引用（如 {@code java/io/File}、{@code [Ljava/io/File;}）
         *
         * @param nameOrDesc 内部名或数组描述符
         */
        private void checkTypeInternal(String nameOrDesc) {
            if (nameOrDesc == null || nameOrDesc.isEmpty()) {
                return;
            }
            if (nameOrDesc.charAt(0) == '[') {
                checkDesc(nameOrDesc);
                return;
            }
            String dotted = nameOrDesc.replace('/', '.');
            if (selfNames.contains(dotted)) {
                return;
            }
            if (ScriptSandbox.isDenied(dotted, denyRules)) {
                throw new ScriptSecurityException("脚本沙箱拒绝：当前场景禁止访问类[" + dotted + "]");
            }
            if (!ScriptSandbox.isAllowed(dotted)) {
                throw new ScriptSecurityException("脚本沙箱拒绝：脚本引用了类访问白名单之外的类[" + dotted + "]"
                        + "，如确需使用请在参数配置的追加白名单项中配置（仅可追加放行）");
            }
        }

        /**
         * 判定类型描述符中引用的全部对象类型（对象、数组、方法）
         *
         * @param desc 类型描述符（字段、方法或数组）
         */
        private void checkDesc(String desc) {
            if (desc == null) {
                return;
            }
            checkType(Type.getType(desc));
        }

        /**
         * 递归判定 ASM 类型常量引用的全部对象类型
         *
         * @param type ASM 类型常量
         */
        private void checkType(Type type) {
            switch (type.getSort()) {
                case Type.ARRAY -> checkType(type.getElementType());
                case Type.OBJECT -> checkTypeInternal(type.getInternalName());
                case Type.METHOD -> {
                    for (Type arg : type.getArgumentTypes()) {
                        checkType(arg);
                    }
                    checkType(type.getReturnType());
                }
                default -> {
                    //基元类型无类引用
                }
            }
        }

        /**
         * 判定类签名或方法签名（{@code <TypeParams>(Args)Ret^Throws}）引用的全部类型
         *
         * @param signature 签名，可为null
         */
        private void checkDeclarationSignature(String signature) {
            if (signature == null) {
                return;
            }
            new SignatureReader(signature).accept(newSignatureScanVisitor());
        }

        /**
         * 判定类型签名（字段、局部变量、record 组件的泛型类型）引用的全部类型
         *
         * @param signature 签名，可为null
         */
        private void checkTypeSignature(String signature) {
            if (signature == null) {
                return;
            }
            new SignatureReader(signature).acceptType(newSignatureScanVisitor());
        }

        /**
         * 创建签名扫描器（每层内嵌类型逐级拼接后判定，防外层放行带出内层）
         *
         * @return 签名访问器
         */
        private SignatureVisitor newSignatureScanVisitor() {
            return new SignatureVisitor(Opcodes.ASM9) {
                /**
                 * 当前最内层类内部名（内嵌类型逐级拼接）
                 */
                private String lastClass;

                @Override
                public void visitClassType(String name) {
                    lastClass = name;
                    checkTypeInternal(name);
                }

                @Override
                public void visitInnerClassType(String name) {
                    lastClass = lastClass + "$" + name;
                    checkTypeInternal(lastClass);
                }
            };
        }

        /**
         * 判定常量池常量（LDC、注解值、indy 引导参数）引用的类型
         *
         * @param value 常量值
         */
        private void checkConstant(Object value) {
            if (value instanceof Type type) {
                checkType(type);
            } else if (value instanceof Handle handle) {
                checkHandle(handle);
            } else if (value instanceof ConstantDynamic dynamic) {
                checkDesc(dynamic.getDescriptor());
                checkHandle(dynamic.getBootstrapMethod());
                for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                    checkConstant(dynamic.getBootstrapMethodArgument(i));
                }
            }
        }

        /**
         * 判定方法句柄（owner + 描述符）
         *
         * @param handle 方法句柄
         */
        private void checkHandle(Handle handle) {
            checkTypeInternal(handle.getOwner());
            checkDesc(handle.getDesc());
        }

        /**
         * 指令级硬拒绝规则：拦截"类级放行但方法能力危险"的调用点
         *
         * @param owner      方法所属类内部名
         * @param methodName 方法名
         * @param descriptor 方法描述符
         */
        private void checkInvocationRule(String owner, String methodName, String descriptor) {
            if ("java/lang/Class".equals(owner)) {
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用 java.lang.Class 的反射方法[" + methodName
                        + "]（反射为沙箱逃逸入口，已整体封禁）");
            }
            if ("java/lang/Object".equals(owner)
                    && ("wait".equals(methodName) || "notify".equals(methodName) || "notifyAll".equals(methodName))) {
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用 Object." + methodName + "（可挂起/唤醒线程）");
            }
            if ("java/lang/Thread".equals(owner)
                    && ("sleep".equals(methodName) || "join".equals(methodName))) {
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用 Thread." + methodName + "（阻塞期间无法执行超时检查点）");
            }
            if ("java/util/concurrent/TimeUnit".equals(owner) && "sleep".equals(methodName)) {
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用 TimeUnit.sleep（阻塞期间无法执行超时检查点）");
            }
            if ("java/util/concurrent/locks/LockSupport".equals(owner)
                    && ("park".equals(methodName) || "parkNanos".equals(methodName) || "parkUntil".equals(methodName))) {
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用 LockSupport." + methodName + "（阻塞期间无法执行超时检查点）");
            }
            if ("parallelStream".equals(methodName) && "()Ljava/util/stream/Stream;".equals(descriptor)) {
                //Collection.parallelStream 按静态类型分发（List/Set/Collection 等 owner 各异），按方法名+描述符整体封禁
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用 parallelStream（公共 ForkJoin 池执行，绕过超时检查点）");
            }
            if ("java/util/Arrays".equals(owner) && "parallelSort".equals(methodName)) {
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用 Arrays.parallelSort（公共 ForkJoin 池执行，绕过超时检查点）");
            }
            if (owner != null && owner.startsWith("java/util/stream/") && "parallel".equals(methodName)) {
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用[" + owner.replace('/', '.') + "." + methodName
                        + "]（并行流走公共 ForkJoin 池，绕过超时检查点）");
            }
            if ("java/lang/System".equals(owner) && SYSTEM_DENY_METHODS.contains(methodName)) {
                throw new ScriptSecurityException("脚本沙箱拒绝：禁止调用 System." + methodName + "（危险系统方法）");
            }
            if (!denyRules.isEmpty()
                    && ("java/lang/invoke/MethodHandles".equals(owner)
                    || "java/lang/invoke/MethodHandles$Lookup".equals(owner))) {
                throw new ScriptSecurityException("脚本沙箱拒绝：当前场景禁止直接使用 MethodHandles（沙箱逃逸入口）");
            }
        }
    }

    /**
     * 方法体引用点扫描访问器
     */
    private static final class ScanMethodVisitor extends MethodVisitor {
        /**
         * 所属类扫描器（提供全部判定方法）
         */
        private final ScanClassVisitor scanner;

        private ScanMethodVisitor(ScanClassVisitor scanner) {
            super(Opcodes.ASM9);
            this.scanner = scanner;
        }

        @Override
        public AnnotationVisitor visitAnnotationDefault() {
            return new AnnotationScanVisitor(scanner);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }

        @Override
        public AnnotationVisitor visitParameterAnnotation(int parameter, String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }

        @Override
        public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stack) {
            checkFrameTypes(local);
            checkFrameTypes(stack);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            scanner.checkTypeInternal(owner);
            scanner.checkDesc(descriptor);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            scanner.checkTypeInternal(owner);
            scanner.checkDesc(descriptor);
            scanner.checkInvocationRule(owner, name, descriptor);
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrapMethodHandle, Object... bootstrapMethodArguments) {
            scanner.checkDesc(descriptor);
            scanner.checkHandle(bootstrapMethodHandle);
            if (bootstrapMethodArguments != null) {
                for (Object arg : bootstrapMethodArguments) {
                    scanner.checkConstant(arg);
                }
            }
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            scanner.checkTypeInternal(type);
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            scanner.checkDesc(descriptor);
        }

        @Override
        public void visitLdcInsn(Object value) {
            scanner.checkConstant(value);
        }

        @Override
        public void visitLocalVariable(String name, String descriptor, String signature, Label start, Label end, int index) {
            scanner.checkDesc(descriptor);
            scanner.checkTypeSignature(signature);
        }

        @Override
        public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
            scanner.checkTypeInternal(type);
        }

        @Override
        public AnnotationVisitor visitInsnAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }

        @Override
        public AnnotationVisitor visitTryCatchAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }

        @Override
        public AnnotationVisitor visitLocalVariableAnnotation(int typeRef, TypePath typePath, Label[] start, Label[] end,
                                                             int[] index, String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }

        /**
         * 判定栈映射帧中的类型条目（String 为内部名或数组描述符，其余为基元/Label 标记）
         *
         * @param types 帧类型条目数组，可为null
         */
        private void checkFrameTypes(Object[] types) {
            if (types == null) {
                return;
            }
            for (Object item : types) {
                if (item instanceof String typeName) {
                    scanner.checkTypeInternal(typeName);
                }
            }
        }
    }

    /**
     * 字段扫描访问器：仅检查注解
     */
    private static final class FieldScanVisitor extends FieldVisitor {
        /**
         * 所属类扫描器
         */
        private final ScanClassVisitor scanner;

        private FieldScanVisitor(ScanClassVisitor scanner) {
            super(Opcodes.ASM9);
            this.scanner = scanner;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }
    }

    /**
     * record 组件扫描访问器：仅检查注解
     */
    private static final class RecordComponentScanVisitor extends RecordComponentVisitor {
        /**
         * 所属类扫描器
         */
        private final ScanClassVisitor scanner;

        private RecordComponentScanVisitor(ScanClassVisitor scanner) {
            super(Opcodes.ASM9);
            this.scanner = scanner;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            scanner.checkDesc(descriptor);
            return new AnnotationScanVisitor(scanner);
        }
    }

    /**
     * 注解值扫描访问器：注解值中可出现类型常量与枚举类型
     */
    private static final class AnnotationScanVisitor extends AnnotationVisitor {
        /**
         * 所属类扫描器
         */
        private final ScanClassVisitor scanner;

        private AnnotationScanVisitor(ScanClassVisitor scanner) {
            super(Opcodes.ASM9);
            this.scanner = scanner;
        }

        @Override
        public void visit(String name, Object value) {
            scanner.checkConstant(value);
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            scanner.checkDesc(descriptor);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String name, String descriptor) {
            scanner.checkDesc(descriptor);
            return this;
        }

        @Override
        public AnnotationVisitor visitArray(String name) {
            return this;
        }
    }

    /**
     * 检查点插桩访问器：方法入口与循环回边处插入 ScriptDeadline.check() 调用
     */
    private static final class CheckpointClassVisitor extends ClassVisitor {
        private CheckpointClassVisitor(ClassVisitor delegate) {
            super(Opcodes.ASM9, delegate);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (delegate == null) {
                return null;
            }
            boolean constructorLike = "<init>".equals(name) || "<clinit>".equals(name);
            return new CheckpointMethodVisitor(delegate, constructorLike);
        }
    }

    /**
     * 检查点插桩方法访问器：跟踪标签出现顺序，跳转目标已在访问过的标签即可判定为回边
     */
    private static final class CheckpointMethodVisitor extends MethodVisitor {
        /**
         * 是否跳过入口检查点（构造器与静态初始化块入口不宜插入）
         */
        private final boolean skipEntryCheckpoint;
        /**
         * 已访问过的标签集合（visited 表示标签位置在当前指令之前）
         */
        private final Set<Label> visitedLabels = Collections.newSetFromMap(new IdentityHashMap<>());

        private CheckpointMethodVisitor(MethodVisitor delegate, boolean skipEntryCheckpoint) {
            super(Opcodes.ASM9, delegate);
            this.skipEntryCheckpoint = skipEntryCheckpoint;
        }

        @Override
        public void visitCode() {
            super.visitCode();
            if (!skipEntryCheckpoint) {
                super.visitMethodInsn(Opcodes.INVOKESTATIC, DEADLINE_INTERNAL_NAME,
                        CHECK_METHOD_NAME, CHECK_METHOD_DESC, false);
            }
        }

        @Override
        public void visitLabel(Label label) {
            visitedLabels.add(label);
            super.visitLabel(label);
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            if (visitedLabels.contains(label)) {
                //回边（循环）：跳转前插入检查点
                super.visitMethodInsn(Opcodes.INVOKESTATIC, DEADLINE_INTERNAL_NAME,
                        CHECK_METHOD_NAME, CHECK_METHOD_DESC, false);
            }
            super.visitJumpInsn(opcode, label);
        }
    }
}
