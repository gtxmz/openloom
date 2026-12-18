package com.openloom.core.script.analysis;

import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.ParamSpec;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 分析源码合成器：镜像 liquor 运行时的包装语义，生成供 javac 静态分析的完整编译单元。
 * <p>与 {@code SandboxEvaluator#addSource} 保持一致的三点：全局 import、行首 import 提取、
 * 无分号表达式按返回类型前置 {@code return } 或补分号；区别仅在于模板不加缩进（列号与用户原文一致），
 * 提取的 import 行在原位置留空行（行号与用户原文一一对应）。</p>
 */
public final class SourceComposer {
    /**
     * 与 liquor 运行时一致的全局 import
     */
    private static final List<String> GLOBAL_IMPORTS = List.of(
            "java.util.Map",
            "org.noear.liquor.eval.Execable",
            "org.noear.liquor.eval.ExecuteException");
    /**
     * 分析用类名，仅用于合成编译单元，不会落盘或加载
     */
    private static final String CLASS_NAME = "__OpenloomAnalysis";
    /**
     * 表达式模式前置的 return 前缀
     */
    private static final String RETURN_PREFIX = "return ";
    /**
     * 成员补全占位标识符：仅用于让不完整源码语法完整，不落盘、不执行
     */
    public static final String PLACEHOLDER = "__openloom_completion__";
    /**
     * 占位调用：字段访问单独成句不是合法语句（javac 报 not a statement 并把整句替换为错误节点），
     * 必须以方法调用形式出现，成员选择节点才会保留在语法树中
     */
    private static final String PLACEHOLDER_CALL = PLACEHOLDER + "()";

    private SourceComposer() {
    }

    /**
     * 按代码声明合成可直接交给 javac 分析的源码
     *
     * @param codeSpec 代码声明（声明集单一事实源）
     * @return 合成源码及位置映射
     */
    public static ComposedSource compose(CodeSpec codeSpec) {
        return compose(codeSpec, null, null);
    }

    /**
     * 按代码声明合成分析源码，可在光标处插入成员补全占位符。
     * <p>光标紧跟点号时源码语法不完整（如 {@code data.}），javac 归因会提前终止导致接收者类型不可得；
     * 在点号后插入占位标识符可让语法完整，从而拿到接收者的真实类型。</p>
     *
     * @param codeSpec          代码声明
     * @param placeholderLine   占位符所在用户行号（1 基），为空不插入
     * @param placeholderColumn 占位符所在用户列号（1 基），为空不插入
     * @return 合成源码及位置映射
     */
    public static ComposedSource compose(CodeSpec codeSpec, Integer placeholderLine, Integer placeholderColumn) {
        String code = codeSpec.getCode() == null ? "" : codeSpec.getCode();
        code = code.replace("\r\n", "\n").replace('\r', '\n');
        String[] rawLines = code.split("\n", -1);
        boolean expressionMode = code.indexOf(';') < 0;

        List<String> userImports = new ArrayList<>();
        List<Integer> userImportLines = new ArrayList<>();
        List<String> bodyLines = new ArrayList<>();
        if (expressionMode) {
            //表达式模式与 liquor 一致：整段原文直接进入方法体，不提取 import
            bodyLines.addAll(List.of(rawLines));
        } else {
            for (int i = 0; i < rawLines.length; i++) {
                String line = rawLines[i];
                if (line.trim().startsWith("import ")) {
                    userImports.add(line.trim());
                    userImportLines.add(i + 1);
                    bodyLines.add("");
                } else {
                    bodyLines.add(line);
                }
            }
        }
        insertPlaceholder(bodyLines, placeholderLine, placeholderColumn);

        StringBuilder head = new StringBuilder();
        int nextLine = 1;
        Map<Integer, Integer> headLineToUserLine = new HashMap<>();
        for (String imp : GLOBAL_IMPORTS) {
            head.append("import ").append(imp).append(";\n");
            nextLine++;
        }
        if (codeSpec.getImports() != null) {
            for (String imp : codeSpec.getImports()) {
                head.append("import ").append(imp).append(";\n");
                nextLine++;
            }
        }
        for (int i = 0; i < userImports.size(); i++) {
            headLineToUserLine.put(nextLine, userImportLines.get(i));
            head.append(userImports.get(i)).append('\n');
            nextLine++;
        }
        head.append('\n');
        nextLine++;
        head.append("public class ").append(CLASS_NAME).append(" {\n");
        nextLine++;
        String returnType = codeSpec.getReturnType() == null
                ? "void" : codeSpec.getReturnType().getTypeName();
        head.append("public ").append(returnType)
                .append(" execDo(Map<String, Object> _$$) throws Throwable\n");
        nextLine++;
        head.append("{\n");
        nextLine++;
        if (codeSpec.getParameters() != null) {
            for (ParamSpec param : codeSpec.getParameters()) {
                head.append(param.getTypeName()).append(' ').append(param.getName())
                        .append(" = (").append(param.getTypeName()).append(")_$$.get(\"")
                        .append(param.getName()).append("\");\n");
                nextLine++;
            }
        }

        int userStartLine = nextLine;
        StringBuilder source = new StringBuilder(head);
        boolean returnPrefix = expressionMode && codeSpec.getReturnType() != null;
        if (expressionMode) {
            //与 liquor 一致：表达式原文整体拼接，有返回类型时前置 return，末尾补分号
            String body = String.join("\n", bodyLines);
            source.append(returnPrefix ? RETURN_PREFIX : "").append(body).append(";\n");
        } else {
            for (String line : bodyLines) {
                source.append(line).append('\n');
            }
        }
        source.append("}\n}\n");

        return new ComposedSource(source.toString(), userStartLine,
                returnPrefix ? RETURN_PREFIX.length() : 0, headLineToUserLine);
    }

    /**
     * 在指定用户行插入成员补全占位调用
     * <p>插入点先跳过光标后紧邻的标识符字符，避免把用户已输入的成员名与占位符拼成一个非法标识符。</p>
     *
     * @param lines  用户代码各行
     * @param line   用户行号（1 基），为空不插入
     * @param column 用户列号（1 基），为空不插入
     */
    private static void insertPlaceholder(List<String> lines, Integer line, Integer column) {
        if (line == null || column == null || line < 1 || line > lines.size()) {
            return;
        }
        String text = lines.get(line - 1);
        int index = Math.min(Math.max(column - 1, 0), text.length());
        while (index < text.length() && Character.isJavaIdentifierPart(text.charAt(index))) {
            index++;
        }
        lines.set(line - 1, text.substring(0, index) + PLACEHOLDER_CALL + text.substring(index));
    }
}
