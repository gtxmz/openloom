package com.openloom.core.script.analysis;

import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.dto.ScriptAnalyzeResultDTO;
import com.openloom.core.script.dto.ScriptCompletionDTO;
import com.openloom.core.script.dto.ScriptDiagnosticDTO;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LineMap;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import org.noear.liquor.PackageInternalsFinder;
import org.noear.liquor.eval.CodeSpec;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 脚本静态分析器：用 JDK 自带 javac 对脚本片段做不执行、不出字节码的解析与语义分析。
 * <p>输出两类结果：诊断（行号列号已映射回用户原文）与补全候选（来自真实符号表）。
 * 分析失败一律降级为空结果，不向调用方抛异常，不影响脚本保存与执行链路。</p>
 */
public final class ScriptAnalyzer {
    /**
     * 平台自带编译器；为空表示当前运行环境不含 JDK（仅 JRE）
     */
    private static final JavaCompiler COMPILER = ToolProvider.getSystemJavaCompiler();
    /**
     * 合成编译单元的虚拟 URI，须与合成类名一致
     */
    private static final String SOURCE_URI = "string:///__OpenloomAnalysis.java";
    /**
     * 编译选项：禁止注解处理、关闭 lint，避免噪声与额外开销
     */
    private static final List<String> COMPILE_OPTIONS = List.of("-proc:none", "-Xlint:none");
    /**
     * 补全候选上限
     */
    private static final int MAX_COMPLETIONS = 200;
    /**
     * 类路径不可枚举时视为噪声的诊断编码前缀（符号无法解析均由类路径缺失引起）
     */
    private static final List<String> CLASSPATH_ERROR_PREFIXES = List.of(
            "compiler.err.cant.resolve",
            "compiler.err.doesnt.exist",
            "compiler.err.package.not.visible",
            "compiler.err.cant.access");
    /**
     * 类路径是否可被当前类加载器枚举：fat jar 下由 ClassLoader 驱动的文件管理器负责解析平台类
     */
    private static final boolean CLASSPATH_READABLE = probeClassPath();
    /**
     * 分析文件管理器对象池：标准文件管理器与类路径枚举器创建成本高，按并发上限复用
     */
    private static final Queue<AnalysisFileManager> FILE_MANAGER_POOL = new ConcurrentLinkedQueue<>();
    /**
     * 文件管理器池容量，与分析并发许可同量级
     */
    private static final int FILE_MANAGER_POOL_SIZE = Math.max(2, Runtime.getRuntime().availableProcessors());

    private ScriptAnalyzer() {
    }

    /**
     * 判断当前运行环境是否支持静态分析
     *
     * @return 是否支持
     */
    public static boolean isSupported() {
        return COMPILER != null;
    }

    /**
     * 分析脚本内容：解析 + 语义分析，按需解析光标处补全候选
     *
     * @param codeSpec           代码声明（含声明集与返回类型）
     * @param cursorLine         光标行号（1 基），为空表示只做诊断
     * @param cursorColumn       光标列号（1 基），为空表示只做诊断
     * @param includeCompletions 是否需要补全候选
     * @return 分析结果（诊断已映射回原文）
     */
    public static ScriptAnalyzeResultDTO analyze(CodeSpec codeSpec, Integer cursorLine, Integer cursorColumn,
                                                 boolean includeCompletions) {
        ScriptAnalyzeResultDTO result = new ScriptAnalyzeResultDTO();
        if (COMPILER == null) {
            result.setDegraded("UNSUPPORTED");
            return result;
        }
        if (!CLASSPATH_READABLE) {
            result.setDegraded("CLASSPATH");
        }
        boolean memberCompletion = includeCompletions && cursorLine != null && cursorColumn != null
                && isMemberCompletion(codeSpec.getCode(), cursorLine, cursorColumn);
        ComposedSource composed = SourceComposer.compose(codeSpec,
                memberCompletion ? cursorLine : null, memberCompletion ? cursorColumn : null);
        String source = composed.getSource();
        int userLineCount = countLines(codeSpec.getCode());
        DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
        JavaFileObject unit = new StringSource(source);
        CompilationUnitTree unitTree = null;
        JavacTask task = null;
        AnalysisFileManager fileManager = acquireFileManager();
        try {
            //fileManager 为空时由编译器使用默认文件管理器，仅能解析 JDK 类
            task = (JavacTask) COMPILER.getTask(null, fileManager, collector,
                    COMPILE_OPTIONS, null, List.of(unit));
            unitTree = parse(task);
            if (unitTree != null) {
                analyze(task);
            }
        } catch (Throwable ignored) {
            //解析器不可用或源码极端畸形：保留已收集诊断，按降级处理
        } finally {
            releaseFileManager(fileManager);
        }
        collectDiagnostics(collector, unit, unitTree, composed, userLineCount, result);
        if (memberCompletion) {
            //占位标识符必然无法解析，它引发的诊断对用户没有意义
            result.getDiagnostics().removeIf(d -> d.getMessage() != null
                    && d.getMessage().contains(SourceComposer.PLACEHOLDER));
        }
        if (includeCompletions && task != null && unitTree != null
                && cursorLine != null && cursorColumn != null && cursorLine > 0 && cursorColumn > 0) {
            try {
                result.setCompletions(resolveCompletions(task, unitTree, source, composed, cursorLine, cursorColumn,
                        userLineCount));
            } catch (Throwable ignored) {
                //补全失败不影响诊断结果
            }
        }
        return result;
    }

    /**
     * 触发语法解析
     *
     * @param task 编译任务
     * @return 编译单元；解析失败返回 null
     */
    private static CompilationUnitTree parse(JavacTask task) throws java.io.IOException {
        var units = task.parse().iterator();
        return units.hasNext() ? units.next() : null;
    }

    /**
     * 触发语义分析（迭代结果才会真正执行归因）
     *
     * @param task 编译任务
     */
    private static void analyze(JavacTask task) {
        try {
            for (Element ignored : task.analyze()) {
                //归因结果不需要，迭代只为驱动分析
            }
        } catch (Throwable ignored) {
            //存在语法错误时归因可能提前终止，诊断已由收集器记录
        }
    }

    /**
     * 收集并映射诊断位置
     *
     * @param collector     诊断收集器
     * @param unit          合成编译单元
     * @param unitTree      语法树（可为空）
     * @param composed      位置映射
     * @param userLineCount 用户原文行数
     * @param result        分析结果
     */
    private static void collectDiagnostics(DiagnosticCollector<JavaFileObject> collector, JavaFileObject unit,
                                           CompilationUnitTree unitTree, ComposedSource composed, int userLineCount,
                                           ScriptAnalyzeResultDTO result) {
        LineMap lineMap = unitTree == null ? null : unitTree.getLineMap();
        for (Diagnostic<? extends JavaFileObject> diagnostic : collector.getDiagnostics()) {
            String severity = severityOf(diagnostic.getKind());
            if (severity == null) {
                continue;
            }
            if (diagnostic.getSource() != null && diagnostic.getSource() != unit) {
                continue;
            }
            if (!CLASSPATH_READABLE && isClassPathError(diagnostic.getCode())) {
                continue;
            }
            long rawLine = diagnostic.getLineNumber();
            long rawColumn = diagnostic.getColumnNumber();
            if (rawLine < 1 && lineMap != null && diagnostic.getStartPosition() >= 0) {
                rawLine = lineMap.getLineNumber(diagnostic.getStartPosition());
                rawColumn = lineMap.getColumnNumber(diagnostic.getStartPosition());
            }
            if (rawLine < 1) {
                continue;
            }
            int wrappedLine = (int) rawLine;
            int userLine = composed.toUserLine(wrappedLine);
            if (userLine < 0) {
                //模板头部行（import/类壳/参数绑定）不属于用户代码，直接丢弃
                continue;
            }
            int userColumn = composed.toUserColumn(wrappedLine, (int) Math.max(1, rawColumn));
            if (userLine > userLineCount) {
                //文件尾错误（缺右括号等）夹到最后一条用户行
                userLine = Math.max(1, userLineCount);
                userColumn = 1;
            }
            int[] end = mapEnd(diagnostic, unitTree, composed, userLine, userColumn, userLineCount);
            ScriptDiagnosticDTO item = new ScriptDiagnosticDTO();
            item.setStartLine(userLine);
            item.setStartColumn(userColumn);
            item.setEndLine(end[0]);
            item.setEndColumn(end[1]);
            item.setSeverity(severity);
            item.setMessage(diagnostic.getMessage(null));
            item.setCode(diagnostic.getCode());
            result.getDiagnostics().add(item);
        }
    }

    /**
     * 映射诊断结束位置；不可用时退化为起始位置右移一列
     *
     * @param diagnostic    诊断
     * @param unitTree      语法树（可为空）
     * @param composed      位置映射
     * @param startLine     用户起始行
     * @param startColumn   用户起始列
     * @param userLineCount 用户原文行数
     * @return 结束行列（下标 0 为行、1 为列）
     */
    private static int[] mapEnd(Diagnostic<?> diagnostic, CompilationUnitTree unitTree, ComposedSource composed,
                                int startLine, int startColumn, int userLineCount) {
        long start = diagnostic.getStartPosition();
        long end = diagnostic.getEndPosition();
        if (unitTree != null && start >= 0 && end > start) {
            LineMap lineMap = unitTree.getLineMap();
            int endWrappedLine = (int) lineMap.getLineNumber(end - 1);
            int endWrappedColumn = (int) lineMap.getColumnNumber(end);
            int endUserLine = composed.toUserLine(endWrappedLine);
            int endUserColumn = composed.toUserColumn(endWrappedLine, endWrappedColumn);
            if (endUserLine < 0) {
                endUserLine = startLine;
            }
            if (endUserLine > userLineCount) {
                endUserLine = Math.max(1, userLineCount);
                endUserColumn = startColumn + 1;
            }
            boolean valid = endUserLine > startLine
                    || (endUserLine == startLine && endUserColumn > startColumn);
            if (valid) {
                return new int[]{endUserLine, endUserColumn};
            }
        }
        return new int[]{startLine, startColumn + 1};
    }

    /**
     * 诊断级别映射：只保留错误与警告
     *
     * @param kind 诊断类型
     * @return ERROR / WARNING；其他返回 null
     */
    private static String severityOf(Diagnostic.Kind kind) {
        return switch (kind) {
            case ERROR -> "ERROR";
            case WARNING, MANDATORY_WARNING -> "WARNING";
            default -> null;
        };
    }

    /**
     * 判断诊断是否由类路径缺失导致
     *
     * @param code 诊断编码
     * @return 是否属于类路径错误
     */
    private static boolean isClassPathError(String code) {
        if (code == null) {
            return false;
        }
        for (String prefix : CLASSPATH_ERROR_PREFIXES) {
            if (code.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析光标处补全候选：优先成员补全，接收者类型不可解析时回退作用域补全
     *
     * @param task          编译任务
     * @param unitTree      语法树
     * @param source        合成源码
     * @param composed      位置映射
     * @param userLine      光标用户行号
     * @param userColumn    光标用户列号
     * @param userLineCount 用户原文行数
     * @return 补全候选
     */
    private static List<ScriptCompletionDTO> resolveCompletions(JavacTask task, CompilationUnitTree unitTree,
                                                                String source, ComposedSource composed, int userLine,
                                                                int userColumn, int userLineCount) {
        if (userLine > userLineCount) {
            return List.of();
        }
        Trees trees = Trees.instance(task);
        SourcePositions positions = trees.getSourcePositions();
        int offset = composed.toWrappedOffset(userLine, userColumn);
        TreePath path = findDeepestPath(trees, unitTree, positions, offset);
        if (path == null) {
            path = new TreePath(unitTree);
        }
        String prefix = identifierPrefix(source, offset);
        int dotPosition = dotBefore(source, offset);
        if (dotPosition >= 0) {
            TypeMirror receiver = findReceiverType(trees, unitTree, positions, path, dotPosition);
            if (receiver instanceof DeclaredType declared && declared.getKind() != TypeKind.ERROR) {
                List<ScriptCompletionDTO> members = memberCompletions(task.getElements(), declared, prefix);
                if (!members.isEmpty()) {
                    return members;
                }
            }
        }
        return scopeCompletions(trees, path, prefix);
    }

    /**
     * 查找包含指定 offset 的最深语法树节点
     *
     * @param trees     语法树工具
     * @param unitTree  编译单元
     * @param positions 位置服务
     * @param offset    合成源码 offset
     * @return 最深节点路径；未找到返回 null
     */
    private static TreePath findDeepestPath(Trees trees, CompilationUnitTree unitTree, SourcePositions positions,
                                            int offset) {
        DeepestFinder finder = new DeepestFinder(unitTree, positions, offset);
        finder.scan(new TreePath(unitTree), null);
        return finder.getBest();
    }

    /**
     * 查找成员补全的接收者类型
     * <p>优先按成员选择表达式精确定位：光标位于 {@code 接收者.前缀} 时，接收者不是光标节点的祖先，
     * 只能靠「表达式结束位置恰在点号处」的成员选择节点反查；取不到时再退回从光标节点向上找。</p>
     *
     * @param trees        语法树工具
     * @param unitTree     编译单元
     * @param positions    位置服务
     * @param path         光标节点路径
     * @param dotPosition  点号在合成源码中的 offset
     * @return 接收者类型；无法解析返回 null
     */
    private static TypeMirror findReceiverType(Trees trees, CompilationUnitTree unitTree, SourcePositions positions,
                                               TreePath path, int dotPosition) {
        TreePath expressionPath = findMemberSelectExpression(unitTree, positions, dotPosition);
        if (expressionPath != null) {
            TypeMirror precise = trees.getTypeMirror(expressionPath);
            if (precise instanceof DeclaredType && precise.getKind() != TypeKind.ERROR) {
                return precise;
            }
        }
        for (TreePath current = path; current != null; current = current.getParentPath()) {
            Tree leaf = current.getLeaf();
            if (!(leaf instanceof ExpressionTree)) {
                continue;
            }
            long end = positions.getEndPosition(unitTree, leaf);
            if (end < 0 || end > dotPosition) {
                continue;
            }
            TypeMirror type = trees.getTypeMirror(current);
            if (type instanceof DeclaredType) {
                return type;
            }
        }
        return null;
    }

    /**
     * 查找点号左侧表达式的语法树路径（用于取接收者类型）
     *
     * @param unitTree    编译单元
     * @param positions   位置服务
     * @param dotPosition 点号在合成源码中的 offset
     * @return 接收者表达式路径；未找到返回 null
     */
    private static TreePath findMemberSelectExpression(CompilationUnitTree unitTree, SourcePositions positions,
                                                       int dotPosition) {
        MemberSelectFinder finder = new MemberSelectFinder(unitTree, positions, dotPosition);
        finder.scan(new TreePath(unitTree), null);
        return finder.getExpressionPath();
    }

    /**
     * 解析类型成员补全候选
     *
     * @param elements 元素工具
     * @param declared 接收者声明类型
     * @param prefix   已输入前缀
     * @return 补全候选
     */
    private static List<ScriptCompletionDTO> memberCompletions(Elements elements, DeclaredType declared,
                                                               String prefix) {
        if (!(declared.asElement() instanceof TypeElement typeElement)) {
            return List.of();
        }
        Map<String, ScriptCompletionDTO> unique = new LinkedHashMap<>();
        for (Element member : elements.getAllMembers(typeElement)) {
            if (member.getKind() == ElementKind.CONSTRUCTOR || member.getKind() == ElementKind.STATIC_INIT
                    || member.getKind() == ElementKind.INSTANCE_INIT) {
                continue;
            }
            if (member.getModifiers().contains(Modifier.PRIVATE)) {
                continue;
            }
            ScriptCompletionDTO completion = toCompletion(member, prefix);
            if (completion == null) {
                continue;
            }
            unique.putIfAbsent(completion.getLabel(), completion);
            if (unique.size() >= MAX_COMPLETIONS) {
                break;
            }
        }
        return new ArrayList<>(unique.values());
    }

    /**
     * 解析作用域内可见符号补全候选（参数、局部变量、字段、方法、导入类型）
     *
     * @param trees  语法树工具
     * @param path   光标节点路径
     * @param prefix 已输入前缀
     * @return 补全候选
     */
    private static List<ScriptCompletionDTO> scopeCompletions(Trees trees, TreePath path, String prefix) {
        Map<String, ScriptCompletionDTO> unique = new LinkedHashMap<>();
        try {
            var scope = trees.getScope(path);
            int guard = 0;
            while (scope != null && guard++ < 8) {
                for (Element element : scope.getLocalElements()) {
                    ScriptCompletionDTO completion = toCompletion(element, prefix);
                    if (completion != null) {
                        unique.putIfAbsent(completion.getLabel(), completion);
                    }
                }
                if (scope.getEnclosingMethod() == null && scope.getEnclosingClass() == null) {
                    break;
                }
                scope = scope.getEnclosingScope();
            }
        } catch (Throwable ignored) {
            //语义分析未完成时作用域不可用，返回已收集结果
        }
        return new ArrayList<>(unique.values());
    }

    /**
     * 元素转补全候选项
     *
     * @param element 符号元素
     * @param prefix  已输入前缀
     * @return 候选项；不支持的符号或前缀不匹配返回 null
     */
    private static ScriptCompletionDTO toCompletion(Element element, String prefix) {
        String name = element.getSimpleName().toString();
        if (name.isEmpty() || "_$$".equals(name) || !matchesPrefix(name, prefix)) {
            return null;
        }
        String kind = kindOf(element.getKind());
        if (kind == null) {
            return null;
        }
        ScriptCompletionDTO completion = new ScriptCompletionDTO();
        completion.setLabel(name);
        completion.setKind(kind);
        completion.setDetail(element.asType().toString());
        completion.setInsertText(name);
        completion.setSortText(sortOrder(element.getKind()) + name);
        return completion;
    }

    /**
     * 元素类型映射为前端候选类型
     *
     * @param kind 元素类型
     * @return 候选类型；不在补全范围返回 null
     */
    private static String kindOf(ElementKind kind) {
        return switch (kind) {
            case PARAMETER, LOCAL_VARIABLE -> "variable";
            case FIELD, ENUM_CONSTANT -> "field";
            case METHOD -> "method";
            case INTERFACE, ANNOTATION_TYPE -> "interface";
            case ENUM -> "enum";
            case CLASS, RECORD -> "class";
            default -> null;
        };
    }

    /**
     * 候选排序权重：局部符号优先于成员，成员优先于类型
     *
     * @param kind 元素类型
     * @return 排序前缀
     */
    private static String sortOrder(ElementKind kind) {
        return switch (kind) {
            case PARAMETER, LOCAL_VARIABLE -> "0";
            case FIELD, ENUM_CONSTANT -> "1";
            case METHOD -> "2";
            default -> "3";
        };
    }

    /**
     * 前缀匹配（忽略大小写，避免服务端过滤漏掉候选）
     *
     * @param name   候选名
     * @param prefix 已输入前缀
     * @return 是否匹配
     */
    private static boolean matchesPrefix(String name, String prefix) {
        return prefix.isEmpty() || name.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    /**
     * 读取光标前的标识符前缀
     *
     * @param source 合成源码
     * @param offset 光标 offset
     * @return 前缀（可能为空）
     */
    private static String identifierPrefix(String source, int offset) {
        int start = offset;
        while (start > 0 && Character.isJavaIdentifierPart(source.charAt(start - 1))) {
            start--;
        }
        return source.substring(start, offset);
    }

    /**
     * 定位成员访问的点号：先跳过光标前已输入的标识符前缀与空白
     *
     * @param source 合成源码
     * @param offset 光标 offset
     * @return 点号 offset；不是成员补全返回 -1
     */
    private static int dotBefore(String source, int offset) {
        int index = offset - 1;
        while (index >= 0 && Character.isJavaIdentifierPart(source.charAt(index))) {
            index--;
        }
        while (index >= 0 && Character.isWhitespace(source.charAt(index))) {
            index--;
        }
        return index >= 0 && source.charAt(index) == '.' ? index : -1;
    }

    /**
     * 判断光标处是否为成员补全：向光标前跳过已输入的标识符前缀与空白，看点号
     *
     * @param code   脚本原文
     * @param line   光标行号（1 基）
     * @param column 光标列号（1 基）
     * @return 是否成员补全
     */
    private static boolean isMemberCompletion(String code, int line, int column) {
        String normalized = code == null ? "" : code.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        if (line < 1 || line > lines.length) {
            return false;
        }
        String text = lines[line - 1];
        int index = Math.min(column - 2, text.length() - 1);
        while (index >= 0 && Character.isJavaIdentifierPart(text.charAt(index))) {
            index--;
        }
        while (index >= 0 && Character.isWhitespace(text.charAt(index))) {
            index--;
        }
        return index >= 0 && text.charAt(index) == '.';
    }

    /**
     * 统计脚本原文行数（与合成器一致地按 LF 规范化）
     *
     * @param code 脚本原文
     * @return 行数（至少 1）
     */
    private static int countLines(String code) {
        String normalized = code == null ? "" : code.replace("\r\n", "\n").replace('\r', '\n');
        return normalized.split("\n", -1).length;
    }

    /**
     * 探测类路径是否可被当前类加载器枚举（决定是否启用符号解析诊断）
     *
     * @return 是否可枚举
     */
    private static boolean probeClassPath() {
        ClassLoader classLoader = ScriptAnalyzer.class.getClassLoader();
        if (classLoader == null) {
            return false;
        }
        try {
            PackageInternalsFinder finder = new PackageInternalsFinder(classLoader);
            for (JavaFileObject file : finder.find("com.openloom.core.script")) {
                if (file.toUri().toString().contains(OpenloomScripts.class.getSimpleName())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            //类加载器不支持枚举时降级为只解析 JDK 类
        }
        return false;
    }

    /**
     * 取一个分析文件管理器：优先复用池中实例，池空时新建
     *
     * @return 文件管理器；创建失败返回 null（由编译器使用默认文件管理器）
     */
    private static AnalysisFileManager acquireFileManager() {
        AnalysisFileManager pooled = FILE_MANAGER_POOL.poll();
        if (pooled != null) {
            return pooled;
        }
        try {
            StandardJavaFileManager standard = COMPILER.getStandardFileManager(null, null, StandardCharsets.UTF_8);
            return new AnalysisFileManager(standard, ScriptAnalyzer.class.getClassLoader());
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 归还分析文件管理器：池未满则复用，池满则关闭，避免无限增长
     *
     * @param fileManager 文件管理器
     */
    private static void releaseFileManager(AnalysisFileManager fileManager) {
        if (fileManager == null) {
            return;
        }
        if (FILE_MANAGER_POOL.size() >= FILE_MANAGER_POOL_SIZE) {
            closeQuietly(fileManager);
            return;
        }
        FILE_MANAGER_POOL.offer(fileManager);
    }

    /**
     * 安静关闭资源
     *
     * @param closeable 可关闭对象
     */
    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            //关闭失败无需处理
        }
    }

    /**
     * 合成源码的字符串实现，只读取不落盘
     */
    private static final class StringSource extends SimpleJavaFileObject {
        /**
         * 合成源码
         */
        private final String code;

        /**
         * @param code 合成源码
         */
        private StringSource(String code) {
            super(URI.create(SOURCE_URI), Kind.SOURCE);
            this.code = code;
        }

        /**
         * 提供源码文本
         *
         * @param ignoreEncodingErrors 是否忽略编码错误
         * @return 源码
         */
        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return code;
        }
    }

    /**
     * 查找表达式结束位置恰在指定点号处的成员选择节点，并记录其接收者表达式路径
     */
    private static final class MemberSelectFinder extends TreePathScanner<Void, Void> {
        /**
         * 编译单元
         */
        private final CompilationUnitTree unitTree;
        /**
         * 位置服务
         */
        private final SourcePositions positions;
        /**
         * 点号 offset
         */
        private final int dotPosition;
        /**
         * 命中表达式路径
         */
        private TreePath expressionPath;
        /**
         * 命中表达式的结束位置
         */
        private long bestEnd = -1;

        /**
         * @param unitTree    编译单元
         * @param positions   位置服务
         * @param dotPosition 点号 offset
         */
        private MemberSelectFinder(CompilationUnitTree unitTree, SourcePositions positions, int dotPosition) {
            this.unitTree = unitTree;
            this.positions = positions;
            this.dotPosition = dotPosition;
        }

        /**
         * 记录接收者表达式紧邻点号的成员选择节点
         *
         * @param node   成员选择节点
         * @param unused 无用参数
         * @return 空
         */
        @Override
        public Void visitMemberSelect(MemberSelectTree node, Void unused) {
            TreePath current = getCurrentPath();
            if (current != null) {
                long end = positions.getEndPosition(unitTree, node.getExpression());
                if (end == dotPosition && end > bestEnd) {
                    bestEnd = end;
                    expressionPath = new TreePath(current, node.getExpression());
                }
            }
            return super.visitMemberSelect(node, unused);
        }

        /**
         * 获取接收者表达式路径
         *
         * @return 接收者表达式路径；未命中返回 null
         */
        private TreePath getExpressionPath() {
            return expressionPath;
        }
    }

    /**
     * 查找包含指定 offset 的最深语法树节点
     */
    private static final class DeepestFinder extends TreePathScanner<Void, Void> {
        /**
         * 编译单元
         */
        private final CompilationUnitTree unitTree;
        /**
         * 位置服务
         */
        private final SourcePositions positions;
        /**
         * 目标 offset
         */
        private final int offset;
        /**
         * 当前最深路径
         */
        private TreePath best;
        /**
         * 当前最深路径深度
         */
        private int bestDepth = -1;

        /**
         * @param unitTree  编译单元
         * @param positions 位置服务
         * @param offset    目标 offset
         */
        private DeepestFinder(CompilationUnitTree unitTree, SourcePositions positions, int offset) {
            this.unitTree = unitTree;
            this.positions = positions;
            this.offset = offset;
        }

        /**
         * 扫描节点并记录最深包含 offset 的路径
         *
         * @param tree   节点
         * @param unused 无用参数
         * @return 空
         */
        @Override
        public Void scan(Tree tree, Void unused) {
            if (tree == null) {
                return null;
            }
            long start = positions.getStartPosition(unitTree, tree);
            long end = positions.getEndPosition(unitTree, tree);
            if (start >= 0 && end >= 0 && offset >= start && offset <= end) {
                TreePath parent = getCurrentPath();
                TreePath path = parent == null ? new TreePath(unitTree) : new TreePath(parent, tree);
                int depth = 0;
                for (TreePath current = path; current != null; current = current.getParentPath()) {
                    depth++;
                }
                if (depth > bestDepth) {
                    bestDepth = depth;
                    best = path;
                }
            }
            return super.scan(tree, unused);
        }

        /**
         * 获取最深路径
         *
         * @return 最深路径
         */
        private TreePath getBest() {
            return best;
        }
    }
}
