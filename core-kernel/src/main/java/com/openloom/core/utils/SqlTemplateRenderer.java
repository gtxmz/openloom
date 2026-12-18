package com.openloom.core.utils;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.sql.SqlClassifier;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.jspecify.annotations.Nullable;
import org.noear.solon.expression.snel.SnEL;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SQL 模板工具：{@code {{ SnEL表达式 }}} 扫描、安全校验、参数化渲染与只读分类。
 * <p>模板中代码区域（跳过字符串字面量、引用标识符与注释）内的 {@code {{ 表达式 }}} 由调用方提供的
 * SnEL 上下文求值后替换为 JDBC {@code ?} 占位符，值按序收集为参数清单——值永不拼入 SQL 文本。
 * 扫描口径按数据库方言放宽（SQL Server 的 {@code [...]}、PG 族的 {@code $$...$$}、MySQL 的 {@code #} 注释等），
 * 注释与字符串字面量内的 {@code {{ }}} 保持原文。
 * <p>动态 API（dyapi）与数据处理流（dataflow）共用本工具，保证变量语法与校验口径一致。
 *
 * @since 0.0.1
 */
public final class SqlTemplateRenderer {
    /**
     * SnEL 字面量（不参与缺失变量判定）
     */
    private static final Set<String> SNEL_LITERALS = Set.of("true", "false", "null");

    /**
     * 工具类禁止实例化
     */
    private SqlTemplateRenderer() {
    }

    /**
     * 渲染 SQL 模板（通用方言口径）
     *
     * @param template SQL 模板
     * @param context  SnEL 求值上下文
     * @return 渲染结果（参数化 SQL + 按占位符顺序排列的参数值）
     * @throws ArgumentException 表达式为空、缺少结束标记或求值失败时抛出
     */
    public static RenderedSql render(String template, Map<String, Object> context) {
        return render(template, context, ScanSyntax.COMMON);
    }

    /**
     * 渲染 SQL 模板（按方言语法扫描代码区域）
     *
     * @param template SQL 模板
     * @param context  SnEL 求值上下文
     * @param syntax   方言语法开关
     * @return 渲染结果（参数化 SQL + 按占位符顺序排列的参数值）
     * @throws ArgumentException 表达式为空、缺少结束标记或求值失败时抛出
     */
    public static RenderedSql render(String template, Map<String, Object> context, ScanSyntax syntax) {
        var sql = new StringBuilder(template.length());
        var params = new ArrayList<>();
        var index = 0;
        for (var span : scanSpans(template, syntax)) {
            sql.append(template, index, span.open());
            var expr = template.substring(span.open() + 2, span.close()).trim();
            AssertUtils.notEmpty(expr, "SQL参数表达式[{{ }}]不能为空");
            Object value;
            try {
                value = SnEL.eval(expr, context);
            } catch (Exception e) {
                throw new ArgumentException("SQL参数[" + expr + "]求值失败：" + e.getMessage());
            }
            sql.append("?");
            params.add(value);
            index = span.close() + 2;
        }
        sql.append(template, index, template.length());
        return new RenderedSql(sql.toString(), params);
    }

    /**
     * 渲染 SQL 模板（预览口径）：简单路径表达式引用的变量在上下文中不存在时绑定 NULL 并记录缺失项，
     * 其余表达式按常规求值（语法错误、函数调用内缺变量仍抛出）。
     * <p>用于设计器节点预览：预览时用户尚未提供全部入参，缺变量以 NULL 绑定并在响应中回告，
     * 正式运行与试运行不走本方法，缺失变量仍严格报错。</p>
     *
     * @param template     SQL 模板
     * @param context      SnEL 求值上下文
     * @param syntax       方言语法开关
     * @param missingExprs 缺失变量记录（按出现顺序追加缺失的表达式原文），不可为 null
     * @return 渲染结果（参数化 SQL + 按占位符顺序排列的参数值）
     * @throws ArgumentException 表达式为空、缺少结束标记或非缺失类求值失败时抛出
     */
    public static RenderedSql renderWithNullParams(String template, Map<String, Object> context,
                                                   ScanSyntax syntax, List<String> missingExprs) {
        var sql = new StringBuilder(template.length());
        var params = new ArrayList<>();
        var index = 0;
        for (var span : scanSpans(template, syntax)) {
            sql.append(template, index, span.open());
            var expr = template.substring(span.open() + 2, span.close()).trim();
            AssertUtils.notEmpty(expr, "SQL参数表达式[{{ }}]不能为空");
            var root = rootIdentifierOf(expr);
            Object value = null;
            if (root != null && !context.containsKey(root)) {
                missingExprs.add(expr);
            } else {
                try {
                    value = SnEL.eval(expr, context);
                } catch (Exception e) {
                    throw new ArgumentException("SQL参数[" + expr + "]求值失败：" + e.getMessage());
                }
            }
            sql.append("?");
            params.add(value);
            index = span.close() + 2;
        }
        sql.append(template, index, template.length());
        return new RenderedSql(sql.toString(), params);
    }

    /**
     * 提取简单路径表达式的根标识符（如 {@code query.id} → {@code query}、{@code a['b']} → {@code a}）。
     * 表达式含运算符、函数调用或其它非路径语法时返回 null（此类表达式不做缺失判定，按常规求值）
     *
     * @param expr 表达式原文
     * @return 根标识符；非简单路径返回 null
     */
    private static String rootIdentifierOf(String expr) {
        var text = expr == null ? "" : expr.trim();
        if (text.isEmpty() || !isIdentifierStart(text.charAt(0))) {
            return null;
        }
        var index = 0;
        while (index < text.length() && isIdentifierPart(text.charAt(index))) {
            index++;
        }
        var root = text.substring(0, index);
        if (SNEL_LITERALS.contains(root)) {
            return null;
        }
        while (index < text.length()) {
            var c = text.charAt(index);
            if (c == '.') {
                index++;
                if (index >= text.length() || !isIdentifierStart(text.charAt(index))) {
                    return null;
                }
                while (index < text.length() && isIdentifierPart(text.charAt(index))) {
                    index++;
                }
            } else if (c == '[') {
                var close = text.indexOf(']', index + 1);
                if (close < 0) {
                    return null;
                }
                index = close + 1;
            } else {
                return null;
            }
        }
        return root;
    }

    /**
     * 标识符起始字符（字母/下划线/美元符）
     *
     * @param c 字符
     * @return true=可作为标识符起始
     */
    private static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '$';
    }

    /**
     * 标识符后续字符（字母/数字/下划线/美元符）
     *
     * @param c 字符
     * @return true=可作为标识符组成
     */
    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    /**
     * SQL 文本校验（通用方言口径）：代码区域的 {{ }} 表达式逐个过安全校验、代码区域内单语句
     *
     * @param sql SQL 模板
     * @throws ArgumentException 校验不通过时抛出
     */
    public static void validateText(String sql) {
        validateText(sql, ScanSyntax.COMMON);
    }

    /**
     * SQL 文本校验（按方言语法扫描）：
     * 代码区域的 {{ }} 表达式逐个过安全校验（注释与字符串字面量内不参与）、代码区域内分号仅允许末尾一个（单语句）
     *
     * @param sql    SQL 模板
     * @param syntax 方言语法开关
     * @throws ArgumentException 校验不通过时抛出
     */
    public static void validateText(String sql, ScanSyntax syntax) {
        for (var span : scanSpans(sql, syntax)) {
            var expr = sql.substring(span.open() + 2, span.close()).trim();
            AssertUtils.notEmpty(expr, "SQL参数表达式[{{ }}]不能为空");
            ConditionExprValidator.assertValid(expr, "SQL参数[" + expr + "]");
        }
        AssertUtils.isFalse(hasMultipleStatements(sql, syntax), "SQL只能包含一条语句，不允许出现分号");
    }

    /**
     * 只读判定：按方言屏蔽字符串/注释/引用标识符后，用 {@link SqlClassifier} 逐条分类（fail-safe）
     * <p>不看 SQL 首关键字：WITH 内 DML、SELECT INTO、FOR UPDATE、多语句、无法判定的语句一律按写处理</p>
     *
     * @param sql    SQL 文本（渲染后或保存期模板）
     * @param syntax 方言语法开关（屏蔽该方言特有的字符串/注释形态）
     * @return true=全部语句均为只读查询
     */
    public static boolean isReadOnly(String sql, ScanSyntax syntax) {
        //多语句与匿名块（块内分号）、括号未闭合一律拒绝
        if (hasMultipleStatements(sql, syntax)) {
            return false;
        }
        var masked = maskNonCode(sql, syntax);
        if (!balancedParentheses(masked)) {
            return false;
        }
        var statements = SqlClassifier.classify(masked);
        return !statements.isEmpty() && statements.stream().allMatch(SqlClassifier.Statement::query);
    }

    /**
     * 按方言选择扫描语法：只放宽该方言特有的引号/注释形态，其余维持通用口径
     * （每次调用重新解析，不缓存：方言随数据源变化）
     *
     * @param dialect 方言；null 表示无方言信息
     * @return 扫描语法
     */
    public static ScanSyntax syntaxOf(@Nullable DynamicDatabase dialect) {
        return dialect == null ? ScanSyntax.COMMON : dialect.scanSyntax();
    }

    /**
     * 扫描 SQL 模板中的 {{ }} 表达式区间（渲染与保存校验共用的同一扫描口径）
     * <p>跳过字符串字面量、引用标识符与注释（行注释、块注释）：其内部的 {{ }} 按普通文本对待，
     * 不求值、不校验、不替换。需跳过的形态随方言变化（见 {@link ScanSyntax}）：
     * SQL Server 的 {@code [...]}、PG 族的 {@code $$...$$}、MySQL 的 {@code #} 注释与单引号内反斜杠转义，
     * 若不识别会把其中的 {{ }} 误当表达式、把其中的 ; 误判为多语句。</p>
     *
     * @param sql    SQL 模板
     * @param syntax 方言语法开关
     * @return 表达式区间清单（按出现顺序）
     * @throws ArgumentException 表达式缺少结束标记时抛出
     */
    private static List<ExprSpan> scanSpans(String sql, ScanSyntax syntax) {
        var spans = new ArrayList<ExprSpan>();
        var length = sql.length();
        var index = 0;
        while (index < length) {
            var skip = skipNonCode(sql, index, syntax);
            if (skip >= 0) {
                index = skip;
            } else if (sql.charAt(index) == '{' && index + 1 < length && sql.charAt(index + 1) == '{') {
                var close = sql.indexOf("}}", index + 2);
                if (close < 0) {
                    throw new ArgumentException("SQL参数表达式缺少结束标记}}");
                }
                spans.add(new ExprSpan(index, close));
                index = close + 2;
            } else {
                index++;
            }
        }
        return spans;
    }

    /**
     * 若当前位置是字符串字面量/引用标识符/注释/美元引用串的起点，返回其结束后的位置；否则返回 -1。
     * 所有扫描函数共用此单一判定，避免各函数各自维护引号规则而口径漂移
     *
     * @param sql    SQL 文本
     * @param index  当前位置
     * @param syntax 方言语法开关
     * @return 跳过后的位置；当前位置是普通代码字符时为 -1
     */
    private static int skipNonCode(String sql, int index, ScanSyntax syntax) {
        var length = sql.length();
        var c = sql.charAt(index);
        if (c == '\'' || c == '"' || c == '`') {
            return skipQuoted(sql, index, c, syntax);
        }
        if (c == '[' && syntax.bracketIdentifier()) {
            return skipBracketIdentifier(sql, index);
        }
        if (c == '$' && syntax.dollarQuoted()) {
            return skipDollarQuoted(sql, index);
        }
        if (c == '-' && index + 1 < length && sql.charAt(index + 1) == '-') {
            return skipLineComment(sql, index, 2);
        }
        if (c == '#' && syntax.hashComment()) {
            return skipLineComment(sql, index, 1);
        }
        if (c == '/' && index + 1 < length && sql.charAt(index + 1) == '*') {
            return skipBlockComment(sql, index);
        }
        return -1;
    }

    /**
     * 跳过字符串字面量/引用标识符（起始引号至配对引号，双写引号视为转义；未闭合时跳到文本末尾）
     *
     * @param sql    SQL 模板
     * @param from   起始引号位置
     * @param quote  引号字符（单引号/双引号/反引号）
     * @param syntax 方言语法开关（单引号内反斜杠转义）
     * @return 跳过后的位置（配对引号之后）
     */
    private static int skipQuoted(String sql, int from, char quote, ScanSyntax syntax) {
        var length = sql.length();
        var index = from + 1;
        while (index < length) {
            var c = sql.charAt(index);
            if (c == '\\' && quote == '\'' && syntax.backslashEscape()) {
                index += 2;
                continue;
            }
            if (c == quote) {
                if (index + 1 < length && sql.charAt(index + 1) == quote) {
                    index += 2;
                    continue;
                }
                return index + 1;
            }
            index++;
        }
        return length;
    }

    /**
     * 跳过方括号引用标识符（SQL Server：{@code [name]}，{@code ]]} 为转义；未闭合时跳到文本末尾）
     *
     * @param sql  SQL 模板
     * @param from 左方括号位置
     * @return 跳过后的位置（配对右方括号之后）
     */
    private static int skipBracketIdentifier(String sql, int from) {
        var length = sql.length();
        var index = from + 1;
        while (index < length) {
            if (sql.charAt(index) == ']') {
                if (index + 1 < length && sql.charAt(index + 1) == ']') {
                    index += 2;
                    continue;
                }
                return index + 1;
            }
            index++;
        }
        return length;
    }

    /**
     * 跳过美元引用串（PG 族：{@code $$...$$} 或 {@code $tag$...$tag$}）
     *
     * @param sql  SQL 模板
     * @param from 起始美元符位置
     * @return 跳过后的位置；不是合法的美元引用起始（如位置参数 {@code $1}）时返回 -1
     */
    private static int skipDollarQuoted(String sql, int from) {
        var length = sql.length();
        var tagEnd = from + 1;
        while (tagEnd < length && isDollarTagChar(sql.charAt(tagEnd))) {
            tagEnd++;
        }
        if (tagEnd >= length || sql.charAt(tagEnd) != '$') {
            return -1;
        }
        //PG 的标签不能以数字开头（$1 是位置参数），否则会把普通参数误吞成引用串
        if (tagEnd > from + 1 && Character.isDigit(sql.charAt(from + 1))) {
            return -1;
        }
        var delimiter = sql.substring(from, tagEnd + 1);
        var close = sql.indexOf(delimiter, tagEnd + 1);
        return close < 0 ? length : close + delimiter.length();
    }

    /**
     * 判定字符是否可出现在美元引用标签中（字母/数字/下划线）
     *
     * @param c 字符
     * @return true=标签字符
     */
    private static boolean isDollarTagChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * 跳过行注释（至换行符之后；无换行时到文本末尾）
     *
     * @param sql          SQL 模板
     * @param from         注释起点（标记首字符位置）
     * @param markerLength 注释起始标记长度（{@code --} 为 2，{@code #} 为 1）
     * @return 跳过后的位置
     */
    private static int skipLineComment(String sql, int from, int markerLength) {
        var newline = sql.indexOf('\n', from + markerLength);
        return newline < 0 ? sql.length() : newline + 1;
    }

    /**
     * 跳过块注释（至结束标记之后；未闭合时到文本末尾）
     *
     * @param sql  SQL 模板
     * @param from 注释起点（斜杠星号位置）
     * @return 跳过后的位置
     */
    private static int skipBlockComment(String sql, int from) {
        var end = sql.indexOf("*/", from + 2);
        return end < 0 ? sql.length() : end + 2;
    }

    /**
     * 判断括号是否平衡（字符串与注释内容已屏蔽，仅统计代码区域；未闭合或右括号多余视为结构不可识别）
     *
     * @param masked 已屏蔽非代码内容的 SQL
     * @return true=括号平衡
     */
    private static boolean balancedParentheses(String masked) {
        var depth = 0;
        for (var i = 0; i < masked.length(); i++) {
            var c = masked.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth < 0) {
                    return false;
                }
            }
        }
        return depth == 0;
    }

    /**
     * 按方言把字符串内容、注释与美元引用串替换为空格（保留换行与引用标识符的引号），
     * 使通用分类器不受方言特有形态干扰：SQL Server 的 {@code [a;b]}、PG 的 {@code $$...$$}、
     * MySQL 的 {@code #} 注释不会让分类器误判多语句或误认关键字
     *
     * @param sql    SQL 文本
     * @param syntax 方言语法开关
     * @return 屏蔽后的 SQL（长度与原文本一致）
     */
    private static String maskNonCode(String sql, ScanSyntax syntax) {
        var chars = sql.toCharArray();
        var length = chars.length;
        var index = 0;
        while (index < length) {
            var c = chars[index];
            if (c == '\'' || c == '"' || c == '`' || (c == '[' && syntax.bracketIdentifier())) {
                //引用标识符保留首尾引号、内容置空：分类器仍识别为标识符，内部关键字与分号不参与判定
                var skip = c == '[' ? skipBracketIdentifier(sql, index) : skipQuoted(sql, index, c, syntax);
                blank(chars, index + 1, skip - 1);
                index = skip;
            } else if (c == '$' && syntax.dollarQuoted()) {
                var skip = skipDollarQuoted(sql, index);
                if (skip > index) {
                    blank(chars, index, skip);
                    index = skip;
                } else {
                    index++;
                }
            } else if (c == '-' && index + 1 < length && sql.charAt(index + 1) == '-') {
                var skip = skipLineComment(sql, index, 2);
                blank(chars, index, skip);
                index = skip;
            } else if (c == '#' && syntax.hashComment()) {
                var skip = skipLineComment(sql, index, 1);
                blank(chars, index, skip);
                index = skip;
            } else if (c == '/' && index + 1 < length && sql.charAt(index + 1) == '*') {
                var skip = skipBlockComment(sql, index);
                blank(chars, index, skip);
                index = skip;
            } else {
                index++;
            }
        }
        return new String(chars);
    }

    /**
     * 把区间内字符置为空格（保留换行，便于分类器按行处理注释残留）
     *
     * @param chars 字符数组
     * @param from  起始下标（含）
     * @param to    结束下标（不含）
     */
    private static void blank(char[] chars, int from, int to) {
        for (var i = Math.max(from, 0); i < Math.min(to, chars.length); i++) {
            if (chars[i] != '\n') {
                chars[i] = ' ';
            }
        }
    }

    /**
     * 跳过空白与注释（行/块），返回第一个实质字符位置
     *
     * @param sql    SQL 文本
     * @param from   起始位置
     * @param syntax 方言语法开关
     * @return 跳过后的位置（到文本末尾时为文本长度）
     */
    private static int skipWhitespaceAndComments(String sql, int from, ScanSyntax syntax) {
        var length = sql.length();
        var index = from;
        while (index < length) {
            var c = sql.charAt(index);
            if (Character.isWhitespace(c)) {
                index++;
            } else if (c == '-' && index + 1 < length && sql.charAt(index + 1) == '-') {
                index = skipLineComment(sql, index, 2);
            } else if (c == '#' && syntax.hashComment()) {
                index = skipLineComment(sql, index, 1);
            } else if (c == '/' && index + 1 < length && sql.charAt(index + 1) == '*') {
                index = skipBlockComment(sql, index);
            } else {
                return index;
            }
        }
        return length;
    }

    /**
     * 判断是否存在多条语句（感知扫描：字符串/注释内分号不计数；代码区域出现分号后若跳过空白与注释仍有内容即为多语句，
     * 末尾单个分号允许）
     *
     * @param sql    SQL 文本
     * @param syntax 方言语法开关
     * @return true=多语句
     */
    private static boolean hasMultipleStatements(String sql, ScanSyntax syntax) {
        var length = sql.length();
        var index = 0;
        while (index < length) {
            var skip = skipNonCode(sql, index, syntax);
            if (skip >= 0) {
                index = skip;
            } else if (sql.charAt(index) == ';') {
                return skipWhitespaceAndComments(sql, index + 1, syntax) < length;
            } else {
                index++;
            }
        }
        return false;
    }

    /**
     * 方言扫描语法开关：控制扫描时需要跳过的引号/注释形态
     *
     * @param bracketIdentifier true=方括号引用标识符 {@code [...]}（SQL Server）
     * @param dollarQuoted      true=美元引用串 {@code $$...$$}、{@code $tag$...$tag$}（PG 族）
     * @param hashComment       true={@code #} 行注释（MySQL/ClickHouse）
     * @param backslashEscape   true=单引号内反斜杠转义下一个字符（MySQL/ClickHouse）
     */
    public record ScanSyntax(boolean bracketIdentifier, boolean dollarQuoted, boolean hashComment,
                             boolean backslashEscape) {
        /**
         * 通用语法（无方言信息时的默认口径，与历史行为一致）
         */
        public static final ScanSyntax COMMON = new ScanSyntax(false, false, false, false);
    }

    /**
     * 表达式区间（模板中的位置）
     *
     * @param open  {{ 起点下标
     * @param close }} 起点下标
     */
    private record ExprSpan(int open, int close) {
    }

    /**
     * 渲染结果
     *
     * @param sql    参数化 SQL（{{ }} 已替换为 ?）
     * @param params 按占位符顺序排列的参数值
     */
    public record RenderedSql(String sql, List<Object> params) {
    }
}
