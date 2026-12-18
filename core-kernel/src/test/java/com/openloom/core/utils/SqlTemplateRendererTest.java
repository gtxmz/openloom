package com.openloom.core.utils;

import com.openloom.common.exception.ArgumentException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 手写SQL接口的三处纯逻辑测试：{@code {{ }}} 模板渲染为 JDBC 参数（{@link SqlTemplateRenderer#render}）、
 * SQL 文本校验（{@link SqlTemplateRenderer#validateText}）、只读判定（{@link SqlTemplateRenderer#isReadOnly}）。
 *
 * <p>这三处决定「配置者写的 SQL 会变成什么语句、带了哪些参数、还能不能过保存」：渲染错了会把参数漏绑或错绑，
 * 单语句判别错了会放过第二条语句，表达式安全校验漏了会放进方法调用（RCE 面）。
 * 它们都不需要数据库，语义必须在不连库的情况下钉死；数据库那一侧只是按渲染结果 prepareStatement。</p>
 */
class SqlTemplateRendererTest {

    // ===================== {{ }} 模板渲染 =====================

    @Test
    void templateWithoutExpressionStaysIntact() {
        var rendered = SqlTemplateRenderer.render("select * from sys_user", Map.of());
        assertEquals("select * from sys_user", rendered.sql());
        assertTrue(rendered.params().isEmpty(), "无表达式不应产生参数");
    }

    @Test
    void expressionBecomesQuestionMarkAndParameter() {
        Map<String, Object> context = Map.of("query", Map.of("name", "A"));
        var rendered = SqlTemplateRenderer.render("select * from sys_user where name = {{ query.name }}", context);
        assertEquals("select * from sys_user where name = ?", rendered.sql());
        assertEquals(List.of("A"), rendered.params());
    }

    @Test
    void expressionsKeepOrderAndRepeatEvaluation() {
        //同一个表达式出现两次要占两个占位符，参数按出现顺序排列
        Map<String, Object> context = Map.of("query", Map.of("a", "1", "b", "2"));
        var rendered = SqlTemplateRenderer.render("where a = {{ query.a }} and b = {{ query.b }} and c = {{ query.a }}", context);
        assertEquals("where a = ? and b = ? and c = ?", rendered.sql());
        assertEquals(List.of("1", "2", "1"), rendered.params());
    }

    @Test
    void nestedJsonBodyPropertyIsEvaluated() {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("jsonBody", Map.of("id", 42L));
        var rendered = SqlTemplateRenderer.render("select * from t where id = {{ jsonBody.id }}", context);
        assertEquals("select * from t where id = ?", rendered.sql());
        assertEquals(42L, rendered.params().get(0));
    }

    @Test
    void missingValueRendersNullParameter() {
        //变量不存在求值为 null：以 SQL NULL 绑定，而不是把 null 文本拼进 SQL
        Map<String, Object> context = Map.of("query", Map.of());
        var rendered = SqlTemplateRenderer.render("where comp_id = {{ query.miss }}", context);
        assertEquals("where comp_id = ?", rendered.sql());
        assertEquals(1, rendered.params().size());
        assertNull(rendered.params().get(0));
    }

    @Test
    void emptyExpressionRejected() {
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.render("where a = {{ }}", Map.of()));
        assertTrue(e.getMessage().contains("不能为空"));
    }

    @Test
    void missingCloseMarkerRejected() {
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.render("where a = {{ query.id", Map.of()));
        assertTrue(e.getMessage().contains("缺少结束标记"));
    }

    @Test
    void evaluationFailureWrappedWithExpression() {
        //null 参与算术会抛求值异常：包装为「SQL参数[表达式]求值失败」，而不是裸异常漏给调用方
        Map<String, Object> context = Map.of("query", Map.of());
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.render("where a = {{ query.miss + 1 }}", context));
        assertTrue(e.getMessage().contains("求值失败"));
    }

    // ===================== 保存校验（validateText） =====================

    @Test
    void validSelectPassesValidation() {
        SqlTemplateRenderer.validateText("select * from t where id = {{ query.id }}");
    }

    @Test
    void methodCallExpressionRejected() {
        //SnEL 方法调用无沙箱：{{ }} 表达式必须过安全校验（防经反射链触达任意类）
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.validateText("select * from t where a = {{ 'x'.getClass() }}"));
        assertTrue(e.getMessage().contains("不支持方法调用"));
    }

    @Test
    void beanReferenceRejected() {
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.validateText("select * from t where id = {{ @myBean }}"));
        assertTrue(e.getMessage().contains("@bean"));
    }

    @Test
    void emptyExpressionRejectedInValidation() {
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.validateText("select * from t where a = {{ }}"));
        assertTrue(e.getMessage().contains("不能为空"));
    }

    @Test
    void multipleStatementsRejected() {
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.validateText("select 1; select 2"));
        assertTrue(e.getMessage().contains("不允许出现分号"));
    }

    @Test
    void trailingSemicolonAllowed() {
        //配置者常以分号结尾书写 SQL：仅末尾一个分号可去
        SqlTemplateRenderer.validateText("select * from t where id = 1;");
    }

    @Test
    void semicolonInCommentIgnored() {
        SqlTemplateRenderer.validateText("select * from t -- 说明;分号不影响单语句校验");
    }

    @Test
    void semicolonInsideStringLiteralAllowed() {
        //字符串字面量内的分号是普通文本：旧「去注释后查分号」口径会把 'a;b' 误判为多语句
        SqlTemplateRenderer.validateText("select * from t where code = 'a;b'");
    }

    @Test
    void semicolonInsideBlockCommentIgnored() {
        SqlTemplateRenderer.validateText("select 1 /* a;b */");
    }

    @Test
    void trailingSemicolonWithLineCommentAllowed() {
        //分号后的注释不构成第二条语句
        SqlTemplateRenderer.validateText("select 1; -- 注释");
    }

    @Test
    void secondStatementAfterSemicolonRejected() {
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.validateText("select 1; -- x\nselect 2"));
        assertTrue(e.getMessage().contains("不允许出现分号"));
    }

    @Test
    void emptyBracesInsideCommentIgnored() {
        //预设 SQL 模板的说明注释含 {{ }} 字面量：注释内不参与扫描，不报错、不替换
        var sql = "-- 参数注入：{{ }} 内为 SnEL 表达式\nselect * from t where comp_id = {{ compId }}";
        var rendered = SqlTemplateRenderer.render(sql, Map.of("compId", 7L));
        assertEquals("-- 参数注入：{{ }} 内为 SnEL 表达式\nselect * from t where comp_id = ?", rendered.sql());
        assertEquals(List.of(7L), rendered.params());
        SqlTemplateRenderer.validateText(sql);
    }

    @Test
    void expressionInsideLineCommentLeftUntouched() {
        var sql = "select 1 -- {{ query.a }}\n";
        var rendered = SqlTemplateRenderer.render(sql, Map.of("query", Map.of("a", "x")));
        assertEquals(sql, rendered.sql());
        assertTrue(rendered.params().isEmpty());
    }

    @Test
    void expressionInsideBlockCommentLeftUntouched() {
        var sql = "/* {{ query.a }} */ select 1";
        var rendered = SqlTemplateRenderer.render(sql, Map.of());
        assertEquals(sql, rendered.sql());
        assertTrue(rendered.params().isEmpty());
        SqlTemplateRenderer.validateText(sql);
    }

    @Test
    void expressionInsideStringLiteralLeftUntouched() {
        //字符串字面量内的 {{ }} 是普通文本（如查询演示值），不替换为占位符
        var sql = "select '{{ demo }}' as text, id from t where id = {{ query.id }}";
        var rendered = SqlTemplateRenderer.render(sql, Map.of("query", Map.of("id", 1L)));
        assertEquals("select '{{ demo }}' as text, id from t where id = ?", rendered.sql());
        assertEquals(List.of(1L), rendered.params());
    }

    @Test
    void escapedQuoteInsideStringLiteralKeptInString() {
        //双写引号为转义：字符串在此处不结束，后续 {{ }} 仍是字符串内容
        var sql = "select 'it''s {{ demo }}' from t";
        var rendered = SqlTemplateRenderer.render(sql, Map.of());
        assertEquals(sql, rendered.sql());
        assertTrue(rendered.params().isEmpty());
    }

    @Test
    void unsafeExpressionInsideCommentNotRejected() {
        //注释里写什么都被忽略：安全校验只针对代码区域的表达式
        SqlTemplateRenderer.validateText("select 1 -- {{ 'x'.getClass() }}");
    }

    // ===================== 只读判定（分类器） =====================

    @Test
    void selectAndWithDetectedAsReadOnly() {
        assertTrue(SqlTemplateRenderer.isReadOnly("select * from t", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertTrue(SqlTemplateRenderer.isReadOnly("  SELECT 1", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertTrue(SqlTemplateRenderer.isReadOnly("with x as (select 1) select * from x", SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void leadingCommentIgnoredWhenDetecting() {
        assertTrue(SqlTemplateRenderer.isReadOnly("-- 查询\nselect 1", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertTrue(SqlTemplateRenderer.isReadOnly("/* 查询 */ select 1", SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void updateInsertDeleteAreNotReadOnly() {
        assertFalse(SqlTemplateRenderer.isReadOnly("update t set a = 1", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertFalse(SqlTemplateRenderer.isReadOnly("insert into t(a) values (1)", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertFalse(SqlTemplateRenderer.isReadOnly("delete from t", SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void withWriteStatementsRejected() {
        //WITH 写语句（PostgreSQL/SQL Server/MySQL 8 支持）：主操作是写，按查询放行会在写已生效后报「无结果集」
        assertFalse(SqlTemplateRenderer.isReadOnly("with x as (select 1) update t set a = 1", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertFalse(SqlTemplateRenderer.isReadOnly("with x as (select 1) insert into t select * from x", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertFalse(SqlTemplateRenderer.isReadOnly("with x as (select 1) delete from t", SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void hiddenWriteInQueryRejected() {
        //查询中暗含写操作：SELECT INTO 建表/导出、加锁读、EXPLAIN ANALYZE 实际执行
        for (String sql : List.of("select * into t2 from t",
                "select * from t for update",
                "select * from t into outfile '/tmp/a.csv'",
                "explain analyze update t set a = 1")) {
            assertFalse(SqlTemplateRenderer.isReadOnly(sql, SqlTemplateRenderer.ScanSyntax.COMMON), sql);
        }
    }

    @Test
    void multipleStatementsRejectedAsReadOnly() {
        assertFalse(SqlTemplateRenderer.isReadOnly("select 1; select 2", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertTrue(SqlTemplateRenderer.isReadOnly("select 1;", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertTrue(SqlTemplateRenderer.isReadOnly("select 1; -- 注释", SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void anonymousBlockRejectedAsReadOnly() {
        //批处理/匿名块（块内带分号）无法静态确认只读，一律拒绝
        assertFalse(SqlTemplateRenderer.isReadOnly("DECLARE @x INT; SELECT @x", SqlTemplateRenderer.ScanSyntax.COMMON));
        assertFalse(SqlTemplateRenderer.isReadOnly("BEGIN UPDATE t SET a = 1; END", SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void unbalancedParenthesesRejected() {
        //括号未闭合无法识别结构：保守拒绝
        assertFalse(SqlTemplateRenderer.isReadOnly("with x as (select 1", SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void withRecursiveSelectDetected() {
        assertTrue(SqlTemplateRenderer.isReadOnly(
                "with recursive t(n) as (select 1 union all select n + 1 from t where n < 100) select n from t",
                SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void multipleCteDefinitionsDetected() {
        assertTrue(SqlTemplateRenderer.isReadOnly("with a as (select 1), b as (select 2) select * from a, b",
                SqlTemplateRenderer.ScanSyntax.COMMON));
        assertFalse(SqlTemplateRenderer.isReadOnly("with a as (select 1), b as (select 2) update t set x = 1",
                SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void materializedModifiersDetected() {
        assertTrue(SqlTemplateRenderer.isReadOnly("with x as materialized (select 1) select * from x",
                SqlTemplateRenderer.ScanSyntax.COMMON));
        assertTrue(SqlTemplateRenderer.isReadOnly("with x as not materialized (select 1) select * from x",
                SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void cteColumnListDetected() {
        assertTrue(SqlTemplateRenderer.isReadOnly("with x(a, b) as (select 1, 2) select * from x",
                SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void parenthesesInsideStringOrCommentNotCounted() {
        //括号配对必须感知字符串与注释区域：其中的括号不参与计数
        assertTrue(SqlTemplateRenderer.isReadOnly("with x as (select '(' as c) select * from x",
                SqlTemplateRenderer.ScanSyntax.COMMON));
        assertTrue(SqlTemplateRenderer.isReadOnly("with x as (select /* ) */ 1) select * from x",
                SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void doubleDashInsideStringNotComment() {
        //字符串内的 -- 不是注释：先屏蔽字符串内容再交分类器，不会吞掉后续文本
        assertTrue(SqlTemplateRenderer.isReadOnly("with x as (select '--' as c) select * from x",
                SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void nestedCteDetected() {
        assertTrue(SqlTemplateRenderer.isReadOnly("with a as (with b as (select 1) select * from b) select * from a",
                SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    // ===================== 方言引号/注释形态 =====================

    /**
     * SQL Server 语法：方括号引用标识符
     */
    private static final SqlTemplateRenderer.ScanSyntax SQLSERVER =
            new SqlTemplateRenderer.ScanSyntax(true, false, false, false);
    /**
     * PG 族语法：美元引用串
     */
    private static final SqlTemplateRenderer.ScanSyntax PG =
            new SqlTemplateRenderer.ScanSyntax(false, true, false, false);
    /**
     * MySQL 语法：# 行注释 + 单引号内反斜杠转义
     */
    private static final SqlTemplateRenderer.ScanSyntax MYSQL =
            new SqlTemplateRenderer.ScanSyntax(false, false, true, true);

    @Test
    void sqlServerBracketIdentifierNotTreatedAsCommentOrStatement() {
        //[a--b] 不是行注释、[a;b] 不是两条语句：把方括号当普通字符会分别吞掉后续文本与误判多语句
        var sql = "select [a--b], [c;d] from t where id = {{ query.id }}";
        SqlTemplateRenderer.validateText(sql, SQLSERVER);
        var rendered = SqlTemplateRenderer.render(sql, Map.of("query", Map.of("id", 1L)), SQLSERVER);
        assertEquals("select [a--b], [c;d] from t where id = ?", rendered.sql());
        assertEquals(List.of(1L), rendered.params());
    }

    @Test
    void sqlServerExpressionInsideBracketIdentifierLeftUntouched() {
        var sql = "select [a{{ demo }}] from t";
        var rendered = SqlTemplateRenderer.render(sql, Map.of(), SQLSERVER);
        assertEquals(sql, rendered.sql());
        assertTrue(rendered.params().isEmpty());
    }

    @Test
    void bracketIdentifierWithoutDialectStillTreatedAsPlainText() {
        //无方言信息时保持历史口径：方括号不识别，; 判为多语句
        var e = assertThrows(ArgumentException.class,
                () -> SqlTemplateRenderer.validateText("select [a;b] from t"));
        assertTrue(e.getMessage().contains("不允许出现分号"));
    }

    @Test
    void sqlServerBracketedCteNameRecognized() {
        assertTrue(SqlTemplateRenderer.isReadOnly("with [x] as (select 1) select * from [x]", SQLSERVER));
        //无方言信息时方括号不入扫描范围，但内容不含写语句：仍判只读，语法错误交数据库判定
        assertTrue(SqlTemplateRenderer.isReadOnly("with [x] as (select 1) select * from [x]",
                SqlTemplateRenderer.ScanSyntax.COMMON));
    }

    @Test
    void postgresDollarQuotedBodyLeftUntouched() {
        var sql = "select $$ {{ query.a }} ; $$ as body from t";
        var rendered = SqlTemplateRenderer.render(sql, Map.of(), PG);
        assertEquals(sql, rendered.sql());
        assertTrue(rendered.params().isEmpty());
        SqlTemplateRenderer.validateText(sql, PG);
    }

    @Test
    void postgresTaggedDollarQuotedBodyLeftUntouched() {
        var sql = "select $tag$ {{ query.a }} ; $tag$ as body from t";
        var rendered = SqlTemplateRenderer.render(sql, Map.of(), PG);
        assertEquals(sql, rendered.sql());
        assertTrue(rendered.params().isEmpty());
    }

    @Test
    void postgresPositionalParameterNotSwallowedAsDollarQuote() {
        //$1 是位置参数，不是美元引用起点：后续的表达式仍要正常替换
        var sql = "select $1 from t where id = {{ query.id }}";
        var rendered = SqlTemplateRenderer.render(sql, Map.of("query", Map.of("id", 2L)), PG);
        assertEquals("select $1 from t where id = ?", rendered.sql());
        assertEquals(List.of(2L), rendered.params());
    }

    @Test
    void mysqlBackslashEscapedQuoteKeepsExpressionInsideString() {
        //'it\'s {{ x }}' 中 \" 转义后字符串不结束，{{ }} 仍是字符串内容
        var sql = "select 'it\\'s {{ query.a }}' from t";
        var rendered = SqlTemplateRenderer.render(sql, Map.of(), MYSQL);
        assertEquals(sql, rendered.sql());
        assertTrue(rendered.params().isEmpty());
    }

    @Test
    void mysqlHashCommentIgnored() {
        var sql = "select 1 # {{ query.a }}\n";
        var rendered = SqlTemplateRenderer.render(sql, Map.of(), MYSQL);
        assertEquals(sql, rendered.sql());
        assertTrue(rendered.params().isEmpty());
        SqlTemplateRenderer.validateText(sql, MYSQL);
    }

    @Test
    void mysqlHashNotCommentWithoutDialect() {
        //无方言信息时 # 不是注释：其中的 {{ }} 仍会被求值（保持历史行为）
        var sql = "select 1 # {{ query.a }}\n";
        var rendered = SqlTemplateRenderer.render(sql, Map.of("query", Map.of("a", "x")));
        assertEquals("select 1 # ?\n", rendered.sql());
    }

    // ===================== 预览口径：缺失变量按 NULL 绑定并回告 =====================

    @Test
    void previewMissingSimplePathBindsNullAndRecords() {
        var missing = new ArrayList<String>();
        var rendered = SqlTemplateRenderer.renderWithNullParams(
                "select * from t where comp_id = {{ query.miss }} and id = {{ id }}",
                Map.of("id", 7L), SqlTemplateRenderer.ScanSyntax.COMMON, missing);
        assertEquals("select * from t where comp_id = ? and id = ?", rendered.sql());
        assertEquals(2, rendered.params().size());
        assertNull(rendered.params().get(0));
        assertEquals(7L, rendered.params().get(1));
        assertEquals(List.of("query.miss"), missing);
    }

    @Test
    void previewExistingRootWithMissingMemberEvaluatesNormally() {
        //根变量存在时按常规求值（成员缺失由 SnEL 返回 null），不算作"缺失变量"
        var missing = new ArrayList<String>();
        var rendered = SqlTemplateRenderer.renderWithNullParams(
                "where comp_id = {{ query.miss }}", Map.of("query", Map.of()),
                SqlTemplateRenderer.ScanSyntax.COMMON, missing);
        assertEquals("where comp_id = ?", rendered.sql());
        assertTrue(missing.isEmpty());
    }

    @Test
    void previewIndexedPathUsesRootVariable() {
        var missing = new ArrayList<String>();
        var rendered = SqlTemplateRenderer.renderWithNullParams(
                "where a = {{ query['miss'] }}", Map.of(),
                SqlTemplateRenderer.ScanSyntax.COMMON, missing);
        assertEquals("where a = ?", rendered.sql());
        assertEquals(List.of("query['miss']"), missing);
    }

    @Test
    void previewComplexExpressionStillFailsWhenRootMissing() {
        //非简单路径表达式（函数/运算符）不做缺失判定，仍严格求值报错，避免掩盖表达式错误
        var missing = new ArrayList<String>();
        assertThrows(ArgumentException.class, () -> SqlTemplateRenderer.renderWithNullParams(
                "where a = {{ query.miss + 1 }}", Map.of(),
                SqlTemplateRenderer.ScanSyntax.COMMON, missing));
        assertTrue(missing.isEmpty());
    }

    @Test
    void previewLiteralExpressionEvaluatesNormally() {
        var missing = new ArrayList<String>();
        var rendered = SqlTemplateRenderer.renderWithNullParams(
                "where a = {{ true }} and b = {{ null }}", Map.of(),
                SqlTemplateRenderer.ScanSyntax.COMMON, missing);
        assertEquals("where a = ? and b = ?", rendered.sql());
        assertEquals(Boolean.TRUE, rendered.params().get(0));
        assertNull(rendered.params().get(1));
        assertTrue(missing.isEmpty());
    }
}
