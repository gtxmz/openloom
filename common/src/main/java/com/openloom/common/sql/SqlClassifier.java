package com.openloom.common.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * SQL 语句分类器：剥离注释与字符串后按分号拆句，取首关键字判定查询/写，并给出语句类型、影响对象与风险提示
 * 无法确定的语句一律按写处理（fail-safe），写操作是否走审批由闸门决定，分类器不承担安全职责
 */
public final class SqlClassifier {

    /**
     * 只读语句的首关键字
     */
    private static final Set<String> QUERY_LEADING = Set.of("select", "show", "desc", "describe", "explain",
            "pragma", "values", "table");

    /**
     * 存储过程类定义的首关键字（右兄弟），整段不按分号拆分
     */
    private static final Set<String> ROUTINE_WORDS = Set.of("procedure", "function", "trigger", "package", "event");

    /**
     * 块级语句（批处理/匿名块）中的写关键字：块内出现即按写处理
     */
    private static final Set<String> BLOCK_WRITE_WORDS = Set.of("insert", "update", "delete", "merge", "replace",
            "create", "drop", "alter", "truncate", "rename", "comment", "grant", "revoke",
            "exec", "execute", "call");

    /**
     * BEGIN 之后的这些词说明是事务语句而不是块开始（T-SQL 的 BEGIN TRANSACTION 等）
     */
    private static final Set<String> TRANSACTION_HINTS = Set.of("transaction", "tran", "distributed", "dialog",
            "conversation");

    /**
     * DDL 中出现在对象名之前的修饰词与对象类型词（取影响对象时需跳过）
     */
    private static final Set<String> OBJECT_WORDS = Set.of("table", "view", "index", "schema", "database",
            "column", "constraint", "sequence", "procedure", "function", "trigger", "package", "event",
            "synonym", "user", "role", "tablespace", "type", "or", "replace", "temporary", "temp",
            "unique", "fulltext", "spatial", "global", "local", "if", "exists", "on");

    private SqlClassifier() {
    }

    /**
     * 一条被拆分并分类后的语句
     *
     * @param sql          语句原文（含内部注释与字符串，已去首尾空白）
     * @param query        是否为只读查询
     * @param stmtType     语句类型（见 SqlStmtType）
     * @param targetObject 影响对象（表/视图名，可能带 schema 前缀；无法识别时为空串）
     * @param riskTip      风险提示（无风险时为空串）
     */
    public record Statement(String sql, boolean query, String stmtType, String targetObject, String riskTip) {
    }

    /**
     * 拆分并逐条分类
     *
     * @param script 用户提交的 SQL 脚本（可含多条语句）
     * @return 语句列表
     */
    public static List<Statement> classify(String script) {
        var result = new ArrayList<Statement>();
        for (String one : split(script)) {
            result.add(classifySingle(one));
        }
        return result;
    }

    /**
     * 是否存在写语句
     *
     * @param statements 分类结果
     * @return 任一条为写返回 true
     */
    public static boolean hasWrite(List<Statement> statements) {
        return statements.stream().anyMatch(s -> !s.query());
    }

    /**
     * 判断单条语句是否只有注释（去掉注释后没有可执行词元）
     * <p>数据传输任务的审批内容包含“数据同步说明”注释块，执行时须跳过，避免把注释当语句下发数据库。</p>
     *
     * @param sql 单条语句文本
     * @return 纯注释或空白返回 true
     */
    public static boolean commentOnly(String sql) {
        return sql == null || tokens(sql).isEmpty();
    }

    /**
     * 按分号拆分语句，忽略字符串、引号标识符与注释内部的分号
     * 存储过程/函数/触发器/匿名块整段作为一条返回，避免内部语句分隔符被误拆
     *
     * @param script 原始脚本
     * @return 拆分后的语句文本（已去首尾空白，空语句丢弃）
     */
    public static List<String> split(String script) {
        if (script == null || script.isBlank()) {
            return List.of();
        }
        var trimmed = script.strip();
        if (isRoutineDefinition(trimmed)) {
            return List.of(trimmed);
        }
        var out = new ArrayList<String>();
        var buf = new StringBuilder();
        int depth = 0;
        //BEGIN...END 块与 CASE...END 的嵌套深度：块内分号不是语句分隔符
        int blockDepth = 0;
        int caseDepth = 0;
        //BEGIN 之后还需再看一个词，区分 BEGIN TRANSACTION（事务语句）与 BEGIN ... END（块）
        int pendingBegin = 0;
        int i = 0;
        int n = script.length();
        while (i < n) {
            char c = script.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                i = copyQuoted(script, i, buf);
                continue;
            }
            if (c == '[') {
                int end = script.indexOf(']', i + 1);
                end = end < 0 ? n : end + 1;
                buf.append(script, i, end);
                i = end;
                continue;
            }
            if (c == '-' && i + 1 < n && script.charAt(i + 1) == '-') {
                int end = lineEnd(script, i);
                buf.append(script, i, end);
                i = end;
                continue;
            }
            if (c == '#') {
                int end = lineEnd(script, i);
                buf.append(script, i, end);
                i = end;
                continue;
            }
            if (c == '/' && i + 1 < n && script.charAt(i + 1) == '*') {
                int end = script.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                buf.append(script, i, end);
                i = end;
                continue;
            }
            if (Character.isLetter(c)) {
                int start = i;
                while (i < n && isWordChar(script.charAt(i))) {
                    i++;
                }
                var word = script.substring(start, i).toLowerCase(Locale.ROOT);
                buf.append(script, start, i);
                if (pendingBegin > 0) {
                    if (TRANSACTION_HINTS.contains(word)) {
                        blockDepth = Math.max(0, blockDepth - 1);
                        pendingBegin = 0;
                    } else {
                        pendingBegin = pendingBegin < 2 ? pendingBegin + 1 : 0;
                    }
                }
                switch (word) {
                    case "begin" -> {
                        blockDepth++;
                        pendingBegin = 1;
                    }
                    case "end" -> {
                        if (caseDepth > 0) {
                            caseDepth--;
                        } else {
                            blockDepth = Math.max(0, blockDepth - 1);
                        }
                    }
                    case "case" -> caseDepth++;
                }
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            }
            if (c == ';' && pendingBegin > 0) {
                //BEGIN; 这种不带块体的写法是 MySQL 的事务开始，不是块
                blockDepth = Math.max(0, blockDepth - 1);
                pendingBegin = 0;
            }
            if (c == ';' && depth == 0 && blockDepth == 0 && caseDepth == 0) {
                addIfPresent(out, buf);
                i++;
                continue;
            }
            buf.append(c);
            i++;
        }
        addIfPresent(out, buf);
        mergeFromBlockStart(out);
        return out;
    }

    /**
     * DECLARE 声明及其后续语句共享同一批次（T-SQL 变量作用域按批次），声明出现在脚本中段时须与后续合并
     * <p>整段以 declare/begin 开头的情况由 isRoutineDefinition 处理；这里只补中段声明。
     * 仅当 BEGIN 段内确实有配对的 END 才合并，MySQL 顶层 BEGIN（事务开始、无 END）保持逐条执行。</p>
     *
     * @param out 拆分结果（原地修改）
     */
    private static void mergeFromBlockStart(List<String> out) {
        for (int i = 0; i < out.size(); i++) {
            var words = firstWords(out.get(i), 1);
            if (words.isEmpty()) {
                continue;
            }
            var head = words.getFirst();
            var merge = "declare".equals(head)
                    || ("begin".equals(head) && tokens(out.get(i)).stream()
                    .anyMatch(t -> t.depth() == 0 && "end".equalsIgnoreCase(t.text())));
            if (!merge) {
                continue;
            }
            if (i == out.size() - 1) {
                return;
            }
            var merged = new StringBuilder(out.get(i));
            for (int j = i + 1; j < out.size(); j++) {
                merged.append(";\n").append(out.get(j));
            }
            out.subList(i + 1, out.size()).clear();
            out.set(i, merged.toString());
            return;
        }
    }

    /**
     * 分类单条语句
     *
     * @param sql 单条语句
     * @return 分类结果
     */
    public static Statement classifySingle(String sql) {
        var tokens = tokens(sql);
        if (tokens.isEmpty()) {
            //纯注释没有可执行语句，也不构成写操作
            return new Statement(sql, true, SqlStmtType.OTHER, "", "");
        }
        var head = tokens.getFirst().text().toLowerCase(Locale.ROOT);
        if ("with".equals(head)) {
            if (containsWrite(tokens)) {
                return new Statement(sql, false, SqlStmtType.OTHER, "", "包含数据修改的公共表表达式语句");
            }
            var hidden = queryHiddenWriteTip(tokens);
            if (!hidden.isEmpty()) {
                return new Statement(sql, false, SqlStmtType.OTHER,
                        afterKeyword(tokens, "from", 0, Set.of()), hidden);
            }
            return new Statement(sql, true, SqlStmtType.SELECT, afterKeyword(tokens, "from", 0, Set.of()), "");
        }
        if (QUERY_LEADING.contains(head)) {
            var hidden = queryHiddenWriteTip(tokens);
            if (!hidden.isEmpty()) {
                return new Statement(sql, false, SqlStmtType.OTHER, queryTarget(head, tokens), hidden);
            }
            return new Statement(sql, true, SqlStmtType.SELECT, queryTarget(head, tokens), "");
        }
        boolean hasWhere = tokens.stream().anyMatch(t -> t.depth() == 0 && "where".equalsIgnoreCase(t.text()));
        return switch (head) {
            case "insert", "replace" -> new Statement(sql, false, SqlStmtType.INSERT,
                    afterKeyword(tokens, "into", 0, Set.of()), "写入表数据");
            case "update" -> new Statement(sql, false, SqlStmtType.UPDATE,
                    identifierAt(tokens, 1), hasWhere ? "修改表数据" : "更新整表数据且未带条件，影响全部行");
            case "delete" -> new Statement(sql, false, SqlStmtType.DELETE,
                    afterKeyword(tokens, "from", 0, Set.of()), hasWhere ? "删除表数据"
                    : "删除整表数据且未带条件，影响全部行");
            case "merge" -> new Statement(sql, false, SqlStmtType.OTHER,
                    afterKeyword(tokens, "into", 0, Set.of()), "按条件合并表数据");
            case "truncate" -> new Statement(sql, false, SqlStmtType.DDL,
                    afterKeyword(tokens, "truncate", 0, OBJECT_WORDS), "清空表全部数据，不可恢复");
            case "drop" -> new Statement(sql, false, SqlStmtType.DDL,
                    afterKeyword(tokens, "drop", 0, OBJECT_WORDS), "删除对象及其数据，不可恢复");
            case "alter" -> new Statement(sql, false, SqlStmtType.DDL,
                    afterKeyword(tokens, "alter", 0, OBJECT_WORDS), "修改对象结构，可能影响现有数据");
            case "create" -> new Statement(sql, false, SqlStmtType.DDL,
                    afterKeyword(tokens, "create", 0, OBJECT_WORDS), "创建对象");
            case "rename" -> new Statement(sql, false, SqlStmtType.DDL,
                    afterKeyword(tokens, "rename", 0, OBJECT_WORDS), "重命名对象");
            case "comment" -> new Statement(sql, false, SqlStmtType.DDL,
                    afterKeyword(tokens, "comment", 0, OBJECT_WORDS), "修改对象注释");
            case "declare", "begin" -> classifyBlock(sql, tokens);
            case "set" -> classifySet(sql, tokens);
            case "use" -> new Statement(sql, true, SqlStmtType.OTHER, identifierAt(tokens, 1), "");
            default -> new Statement(sql, false, SqlStmtType.OTHER,
                    identifierAt(tokens, 1), "未识别的语句，按写操作处理");
        };
    }

    /**
     * 批处理/匿名块分类：只有查询与变量声明时按只读处理，出现数据修改、DDL 或过程调用一律按写处理
     * <p>SQL Server 的 DECLARE 与后续语句同属一批（变量作用域按批次），Oracle 的 DECLARE/BEGIN 匿名块同理，
     * 因此 split 不按分号拆分整段；块内是否含写语句按顶层词元判断。</p>
     *
     * @param sql    整段语句
     * @param tokens 词元
     * @return 分类结果
     */
    private static Statement classifyBlock(String sql, List<Token> tokens) {
        var hasBegin = tokens.stream().anyMatch(t -> t.depth() == 0 && "begin".equalsIgnoreCase(t.text()));
        for (Token token : tokens) {
            if (token.depth() != 0) {
                continue;
            }
            var word = token.text().toLowerCase(Locale.ROOT);
            //T-SQL 批处理里的 SELECT ... INTO 会新建表；含 begin 的块内 INTO 是变量赋值（Oracle 常见），不按写处理
            if (!hasBegin && "into".equals(word)) {
                return new Statement(sql, false, SqlStmtType.OTHER, "",
                        "批处理中包含 SELECT INTO 建表语句，按写操作处理");
            }
            if (BLOCK_WRITE_WORDS.contains(word)) {
                return new Statement(sql, false, SqlStmtType.OTHER, "",
                        "批处理/匿名块中包含数据修改语句，按写操作处理");
            }
        }
        return new Statement(sql, true, SqlStmtType.SELECT, afterKeyword(tokens, "from", 0, Set.of()), "");
    }

    /**
     * 查询语句中暗含写操作的结构：SELECT INTO 建表/写服务器文件、FOR UPDATE 等加锁、EXPLAIN ANALYZE 实际执行
     *
     * @param tokens 整条语句的词元
     * @return 风险提示；没有隐式写返回空串
     */
    private static String queryHiddenWriteTip(List<Token> tokens) {
        var top = new ArrayList<String>();
        for (Token token : tokens) {
            if (token.depth() == 0 && token.word()) {
                top.add(token.text().toLowerCase(Locale.ROOT));
            }
        }
        if (!top.isEmpty() && "explain".equals(top.getFirst())
                && tokens.stream().anyMatch(t -> "analyze".equalsIgnoreCase(t.text()))) {
            for (String word : top) {
                if (BLOCK_WRITE_WORDS.contains(word)) {
                    return "EXPLAIN ANALYZE 会实际执行其中的修改语句";
                }
            }
        }
        for (int i = 0; i < top.size(); i++) {
            var word = top.get(i);
            if ("into".equals(word) && i + 1 < top.size()) {
                var next = top.get(i + 1);
                if ("outfile".equals(next) || "dumpfile".equals(next)) {
                    return "将查询结果写入数据库服务器文件";
                }
                //MySQL 的 SELECT ... INTO @变量 只赋值，不落库
                if (!next.startsWith("@")) {
                    return "SELECT INTO 会新建表";
                }
            }
            if ("for".equals(word) && i + 1 < top.size()) {
                var next = top.get(i + 1);
                if ("update".equals(next) || "share".equals(next)
                        || ("no".equals(next) && i + 3 < top.size() && "key".equals(top.get(i + 2))
                        && "update".equals(top.get(i + 3)))
                        || ("key".equals(next) && i + 2 < top.size() && "share".equals(top.get(i + 2)))) {
                    return "按条件锁定数据行（FOR UPDATE / FOR SHARE）";
                }
            }
            if ("lock".equals(word) && i + 3 < top.size() && "in".equals(top.get(i + 1))
                    && "share".equals(top.get(i + 2)) && "mode".equals(top.get(i + 3))) {
                return "按条件锁定数据行（LOCK IN SHARE MODE）";
            }
        }
        return "";
    }

    /**
     * SET 语句分类：修改全局/PERSIST 配置按写处理，其余会话设置不构成写操作
     *
     * @param sql    语句
     * @param tokens 词元
     * @return 分类结果
     */
    private static Statement classifySet(String sql, List<Token> tokens) {
        for (Token token : tokens) {
            if (token.depth() != 0 || !token.word()) {
                continue;
            }
            var word = token.text().toLowerCase(Locale.ROOT);
            //MySQL 的 SET GLOBAL / SET PERSIST 与 @@global.、@@persist. 写法改的是持久配置
            if ("global".equals(word) || "persist".equals(word) || "persist_only".equals(word)
                    || word.startsWith("@@global.") || word.startsWith("@@persist.")) {
                return new Statement(sql, false, SqlStmtType.OTHER, "", "修改数据库全局配置");
            }
        }
        return new Statement(sql, true, SqlStmtType.OTHER, "", "");
    }

    /**
     * 只读语句的影响对象：优先取 from 之后的表名
     *
     * @param head   首关键字
     * @param tokens 词元
     * @return 对象名，无法识别时为空串
     */
    private static String queryTarget(String head, List<Token> tokens) {
        if ("show".equals(head) || "desc".equals(head) || "describe".equals(head) || "explain".equals(head)) {
            return identifierAt(tokens, 1);
        }
        return afterKeyword(tokens, "from", 0, Set.of());
    }

    /**
     * 公共表表达式中是否存在数据修改关键字（顶层）
     *
     * @param tokens 词元
     * @return 存在返回 true
     */
    private static boolean containsWrite(List<Token> tokens) {
        return tokens.stream().anyMatch(t -> t.depth() == 0
                && Set.of("insert", "update", "delete", "merge", "replace").contains(t.text().toLowerCase(Locale.ROOT)));
    }

    /**
     * 取指定关键字之后第一个标识符
     *
     * @param tokens    词元
     * @param keyword   关键字（大小写不敏感）
     * @param startFrom 起始下标
     * @param skip      需跳过的词（小写）
     * @return 标识符文本，未找到为空串
     */
    private static String afterKeyword(List<Token> tokens, String keyword, int startFrom, Set<String> skip) {
        for (int i = startFrom; i < tokens.size(); i++) {
            if (!keyword.equalsIgnoreCase(tokens.get(i).text())) {
                continue;
            }
            for (int j = i + 1; j < tokens.size(); j++) {
                var candidate = tokens.get(j);
                if (skip.contains(candidate.text().toLowerCase(Locale.ROOT))) {
                    continue;
                }
                if (candidate.word()) {
                    return candidate.text();
                }
                if (!candidate.sign()) {
                    return "";
                }
                break;
            }
            return "";
        }
        return "";
    }

    /**
     * 取指定下标处（跳过符号与括号）的标识符
     *
     * @param tokens 词元
     * @param index  起始下标
     * @return 标识符文本，未找到为空串
     */
    private static String identifierAt(List<Token> tokens, int index) {
        for (int i = index; i < tokens.size(); i++) {
            if (tokens.get(i).word()) {
                return tokens.get(i).text();
            }
            if (!tokens.get(i).sign()) {
                return "";
            }
        }
        return "";
    }

    /**
     * 是否为存储过程类定义（整段不拆分）
     *
     * @param sql 已去首尾空白的脚本
     * @return 是返回 true
     */
    private static boolean isRoutineDefinition(String sql) {
        var head = firstWords(sql, 4);
        if (head.isEmpty()) {
            return false;
        }
        var first = head.getFirst();
        if ("declare".equals(first)) {
            return true;
        }
        if ("begin".equals(first)) {
            //BEGIN...END 匿名块整段执行；MySQL 的 BEGIN（事务开始）没有配对 END，仍按分号拆分
            return tokens(sql).stream().anyMatch(t -> "end".equalsIgnoreCase(t.text()));
        }
        if (!"create".equals(first)) {
            return false;
        }
        if (head.size() > 2 && "or".equals(head.get(1)) && "replace".equals(head.get(2))) {
            return head.size() > 3 && ROUTINE_WORDS.contains(head.get(3));
        }
        return head.size() > 1 && ROUTINE_WORDS.contains(head.get(1));
    }

    /**
     * 取剥离注释后的前 n 个词（小写）
     *
     * @param sql 语句
     * @param n   词数
     * @return 词列表
     */
    private static List<String> firstWords(String sql, int n) {
        var out = new ArrayList<String>(n);
        for (Token token : tokens(sql)) {
            if (token.sign()) {
                continue;
            }
            if (token.word()) {
                out.add(token.text().toLowerCase(Locale.ROOT));
            }
            if (out.size() >= n) {
                break;
            }
        }
        return out;
    }

    /**
     * 词元：裸标识符/关键字（word）、引号标识符（quoted）、字符串字面量（string）、符号（sign）
     *
     * @param text  文本（引号标识符已去引号）
     * @param depth 所在括号深度
     * @param kind  种类：0=word、1=quoted、2=string、3=sign
     */
    private record Token(String text, int depth, int kind) {

        boolean word() {
            return kind == 0 || kind == 1;
        }

        boolean sign() {
            return kind == 3;
        }
    }

    /**
     * 扫描词元，跳过注释；深度跟踪仅在顶层语句内有效
     *
     * @param sql 语句
     * @return 词元列表
     */
    private static List<Token> tokens(String sql) {
        var out = new ArrayList<Token>();
        int depth = 0;
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                i = lineEnd(sql, i);
                continue;
            }
            if (c == '#') {
                i = lineEnd(sql, i);
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                continue;
            }
            if (c == '\'') {
                int end = skipQuoted(sql, i);
                out.add(new Token(sql.substring(i + 1, Math.max(i + 1, end - 1)), depth, 2));
                i = end;
                continue;
            }
            if (c == '"' || c == '`' || c == '[') {
                char close = c == '[' ? ']' : c;
                int end = sql.indexOf(close, i + 1);
                end = end < 0 ? n : end + 1;
                out.add(new Token(sql.substring(i + 1, Math.max(i + 1, end - 1)), depth, 1));
                i = end;
                continue;
            }
            if (c == '(') {
                out.add(new Token(String.valueOf(c), depth, 3));
                depth++;
                i++;
                continue;
            }
            if (c == ')' || c == ']') {
                depth = Math.max(0, depth - 1);
                out.add(new Token(String.valueOf(c), depth, 3));
                i++;
                continue;
            }
            if (isWordChar(c)) {
                int start = i;
                while (i < n && isWordChar(sql.charAt(i))) {
                    i++;
                }
                out.add(new Token(sql.substring(start, i), depth, 0));
                continue;
            }
            out.add(new Token(String.valueOf(c), depth, 3));
            i++;
        }
        return out;
    }

    /**
     * 标识符字符：字母、数字、下划线、美元符、点、@
     *
     * @param c 字符
     * @return 属于标识符返回 true
     */
    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '.' || c == '@';
    }

    /**
     * 复制引号包裹的内容（含转义），返回结束下标
     *
     * @param s   文本
     * @param from 起始引号位置
     * @param buf 目标缓冲
     * @return 结束下标
     */
    private static int copyQuoted(String s, int from, StringBuilder buf) {
        int end = skipQuoted(s, from);
        buf.append(s, from, end);
        return end;
    }

    /**
     * 跳过引号包裹内容（支持反斜杠与双引号转义），返回结束下标
     *
     * @param s    文本
     * @param from 起始引号位置
     * @return 结束下标（不含）
     */
    private static int skipQuoted(String s, int from) {
        char quote = s.charAt(from);
        int i = from + 1;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\\' && quote != '[' && i + 1 < n) {
                i += 2;
                continue;
            }
            if (c == quote) {
                if (i + 1 < n && s.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return n;
    }

    /**
     * 行尾下标
     *
     * @param s 文本
     * @param i 起始位置
     * @return 行尾下标
     */
    private static int lineEnd(String s, int i) {
        int end = s.indexOf('\n', i);
        return end < 0 ? s.length() : end;
    }

    /**
     * 语句非空时加入结果
     *
     * @param out 结果集
     * @param buf 当前语句缓冲
     */
    private static void addIfPresent(List<String> out, StringBuilder buf) {
        var one = buf.toString().strip();
        if (!one.isEmpty()) {
            out.add(one);
        }
        buf.setLength(0);
    }
}
