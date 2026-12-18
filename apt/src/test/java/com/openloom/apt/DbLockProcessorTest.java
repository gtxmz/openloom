package com.openloom.apt;

import org.junit.jupiter.api.Test;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @DbLock 编译期校验处理器测试：用 JDK 编译器 API 编译内存源码，不依赖 common/core 模块
 */
class DbLockProcessorTest {
    private static final String DB_LOCK_STUB =
            "package com.openloom.common.annotation;\n"
                    + "import java.lang.annotation.*;\n"
                    + "@Retention(RetentionPolicy.RUNTIME)\n"
                    + "@Target(ElementType.METHOD)\n"
                    + "public @interface DbLock {\n"
                    + "    String value();\n"
                    + "    String name() default \"\";\n"
                    + "    int time() default 5;\n"
                    + "}\n";

    private static final String LOCK_STUB =
            "package com.openloom.common.annotation;\n"
                    + "import java.lang.annotation.*;\n"
                    + "@Retention(RetentionPolicy.RUNTIME)\n"
                    + "@Target({ElementType.TYPE, ElementType.METHOD})\n"
                    + "public @interface Lock {\n"
                    + "    String value() default \"\";\n"
                    + "}\n";

    private static final String TRAN_POLICY_STUB =
            "package org.noear.solon.data.tran;\n"
                    + "public enum TranPolicy { required, requires_new, nested, mandatory, supports, not_supported, never }\n";

    private static final String TRANSACTION_STUB =
            "package org.noear.solon.data.annotation;\n"
                    + "import java.lang.annotation.*;\n"
                    + "import org.noear.solon.data.tran.TranPolicy;\n"
                    + "@Retention(RetentionPolicy.RUNTIME)\n"
                    + "@Target({ElementType.METHOD, ElementType.TYPE})\n"
                    + "public @interface Transaction {\n"
                    + "    TranPolicy policy() default TranPolicy.required;\n"
                    + "}\n";

    @Test
    void validUsageCompiles() {
        assertCompiles("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class ValidService {
                    @DbLock(value = "biz:edit:${id}", name = "业务单据[${id}]", time = 3)
                    public String edit(Long id) {
                        return null;
                    }
                }
                """);
        assertCompiles("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                import org.noear.solon.data.annotation.Transaction;
                public class ValidNestedPlaceholder {
                    @DbLock(value = "biz:${user.id}", name = "${bizName}")
                    @Transaction
                    public void handle(Object user, String bizName) {
                    }
                }
                """);
    }

    @Test
    void nonPublicMethodRejected() {
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock("k")
                    private void run() {
                    }
                }
                """, "method must be public");
    }

    @Test
    void staticAndFinalMethodsRejected() {
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock("k")
                    public static void run() {
                    }
                }
                """, "method must not be static");
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock("k")
                    public final void run() {
                    }
                }
                """, "method must not be static, final");
    }

    @Test
    void finalClassAndInterfaceRejected() {
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public final class T {
                    @DbLock("k")
                    public void run() {
                    }
                }
                """, "enclosing class must not be final");
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public interface T {
                    @DbLock("k")
                    void run();
                }
                """, "cannot be used on methods of interface");
    }

    @Test
    void lockCoexistenceRejected() {
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                import com.openloom.common.annotation.Lock;
                public class T {
                    @Lock("k")
                    @DbLock("k")
                    public void run() {
                    }
                }
                """, "must not be used together with @Lock");
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                import com.openloom.common.annotation.Lock;
                @Lock("k")
                public class T {
                    @DbLock("k")
                    public void run() {
                    }
                }
                """, "must not be used together with @Lock");
    }

    @Test
    void forbiddenTransactionPolicyRejected() {
        for (String policy : List.of("requires_new", "not_supported", "never")) {
            assertCompileError("""
                    package demo;
                    import com.openloom.common.annotation.DbLock;
                    import org.noear.solon.data.annotation.Transaction;
                    import org.noear.solon.data.tran.TranPolicy;
                    public class T {
                        @DbLock("k")
                        @Transaction(policy = TranPolicy.%s)
                        public void run() {
                        }
                    }
                    """.formatted(policy), "policy must not be");
        }
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                import org.noear.solon.data.annotation.Transaction;
                import org.noear.solon.data.tran.TranPolicy;
                @Transaction(policy = TranPolicy.requires_new)
                public class T {
                    @DbLock("k")
                    public void run() {
                    }
                }
                """, "policy must not be");
    }

    @Test
    void invalidAttributesRejected() {
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock(" ")
                    public void run() {
                    }
                }
                """, "value must not be blank");
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock("%s")
                    public void run() {
                    }
                }
                """.formatted("a".repeat(201)), "value length must not exceed 200");
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock(value = "k", name = "%s")
                    public void run() {
                    }
                }
                """.formatted("n".repeat(129)), "name length must not exceed 128");
    }

    @Test
    void invalidPlaceholdersRejected() {
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock("biz:${user-id}")
                    public void run() {
                    }
                }
                """, "placeholder");
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock("biz:${id")
                    public void run() {
                    }
                }
                """, "is not closed");
        assertCompileError("""
                package demo;
                import com.openloom.common.annotation.DbLock;
                public class T {
                    @DbLock(value = "k", name = "name:${bad name}")
                    public void run() {
                    }
                }
                """, "name placeholder");
    }

    private static void assertCompiles(String source) {
        CompileResult result = compile(source);
        assertTrue(result.success(), "期望编译通过，实际错误：" + result.messages());
    }

    private static void assertCompileError(String source, String expectedMessage) {
        CompileResult result = compile(source);
        assertFalse(result.success(), "期望编译失败（" + expectedMessage + "）");
        assertTrue(result.messages().contains(expectedMessage),
                "期望错误信息包含[" + expectedMessage + "]，实际：" + result.messages());
    }

    private static CompileResult compile(String source) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager standardManager =
                     compiler.getStandardFileManager(diagnostics, Locale.ROOT, null)) {
            List<JavaFileObject> units = new ArrayList<>();
            units.add(sourceFile("com.openloom.common.annotation.DbLock", DB_LOCK_STUB));
            units.add(sourceFile("com.openloom.common.annotation.Lock", LOCK_STUB));
            units.add(sourceFile("org.noear.solon.data.tran.TranPolicy", TRAN_POLICY_STUB));
            units.add(sourceFile("org.noear.solon.data.annotation.Transaction", TRANSACTION_STUB));
            units.add(sourceFile("demo." + publicTypeName(source), source));
            InMemoryFileManager manager = new InMemoryFileManager(standardManager);
            JavaCompiler.CompilationTask task = compiler.getTask(null, manager, diagnostics,
                    List.of("-proc:full"), null, units);
            task.setProcessors(List.of(new DbLockProcessor()));
            boolean success = Boolean.TRUE.equals(task.call());
            StringBuilder messages = new StringBuilder();
            for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
                messages.append('[').append(diagnostic.getKind()).append("] ")
                        .append(diagnostic.getMessage(Locale.ROOT)).append('\n');
            }
            return new CompileResult(success, messages.toString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final Pattern PUBLIC_TYPE = Pattern.compile(
            "public\\s+(?:final\\s+|abstract\\s+)?(?:class|interface|enum|@interface)\\s+(\\w+)");

    private static String publicTypeName(String source) {
        Matcher matcher = PUBLIC_TYPE.matcher(source);
        return matcher.find() ? matcher.group(1) : "DemoSource";
    }

    private static JavaFileObject sourceFile(String qualifiedName, String content) {
        return new SimpleJavaFileObject(
                URI.create("string:///" + qualifiedName.replace('.', '/') + ".java"),
                JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return content;
            }
        };
    }

    private record CompileResult(boolean success, String messages) {
    }

    private static final class InMemoryFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
        private InMemoryFileManager(StandardJavaFileManager fileManager) {
            super(fileManager);
        }

        @Override
        public JavaFileObject getJavaFileForOutput(Location location, String className,
                                                   JavaFileObject.Kind kind, FileObject sibling) {
            return new SimpleJavaFileObject(
                    URI.create("mem:///" + className.replace('.', '/') + kind.extension), kind) {
                @Override
                public OutputStream openOutputStream() {
                    return new ByteArrayOutputStream();
                }
            };
        }
    }
}
