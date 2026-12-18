package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import org.noear.solon.expression.Expression;
import org.noear.solon.expression.snel.SnEL;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据流文本模板渲染：与 SQL 模板同口径的 {@code {{ SnEL表达式 }}}（注意不是 Solon 的 {@code ${}} 语义）。
 * <p>用于 API 节点的 URL/请求头/请求体模板；null 求值结果渲染为空串。
 * 模板首次渲染时切分为「文本段 + 预编译表达式」并缓存（有界 LRU），后续渲染只做求值。</p>
 *
 * @since 0.0.1
 */
public final class Templates {
    /**
     * 预编译缓存容量（模板来自流配置，数量有限；设上限防止运行期动态模板无限增长）
     */
    private static final int MAX_CACHE = 512;
    /**
     * 预编译缓存（按访问序淘汰）
     */
    private static final Map<String, Compiled> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Compiled> eldest) {
            return size() > MAX_CACHE;
        }
    };

    private Templates() {
    }

    /**
     * 渲染模板中的全部 {@code {{ }}} 表达式
     *
     * @param template 模板文本，可空
     * @param vars     变量通道（SnEL 求值上下文）
     * @return 渲染结果（无占位时原样返回）
     * @throws BusinessException 占位未闭合或表达式求值失败时抛出
     */
    public static String render(String template, Map<String, Object> vars) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        if (template.indexOf("{{") < 0) {
            return template;
        }
        Compiled compiled;
        synchronized (CACHE) {
            compiled = CACHE.get(template);
            if (compiled == null) {
                compiled = compile(template);
                CACHE.put(template, compiled);
            }
        }
        return compiled.render(vars);
    }

    /**
     * 编译模板：切分为文本段与预编译表达式段（占位未闭合或表达式语法错误在选择时机即报错）
     *
     * @param template 模板文本
     * @return 编译产物
     */
    private static Compiled compile(String template) {
        List<Segment> segments = new ArrayList<>();
        int start = template.indexOf("{{");
        int cursor = 0;
        while (start >= 0) {
            if (start > cursor) {
                segments.add(new Segment(template.substring(cursor, start), null));
            }
            int end = template.indexOf("}}", start + 2);
            if (end < 0) {
                throw new BusinessException("模板占位未闭合：缺少 }}");
            }
            String expression = template.substring(start + 2, end).trim();
            Expression<?> compiled;
            try {
                compiled = SnEL.parse(expression);
            } catch (RuntimeException e) {
                throw new BusinessException("模板表达式求值失败[" + expression + "]：" + e.getMessage());
            }
            segments.add(new Segment(expression, compiled));
            cursor = end + 2;
            start = template.indexOf("{{", cursor);
        }
        if (cursor < template.length()) {
            segments.add(new Segment(template.substring(cursor), null));
        }
        return new Compiled(template.length(), List.copyOf(segments));
    }

    /**
     * 模板片段：文本段（expression 为空）或表达式段（text 保存表达式原文用于报错）
     *
     * @param text       文本原文
     * @param expression 预编译表达式，文本段为 null
     */
    private record Segment(String text, Expression<?> expression) {
    }

    /**
     * 已编译模板
     */
    static final class Compiled {
        /**
         * 原模板长度（StringBuilder 初始容量）
         */
        private final int templateLength;
        /**
         * 片段清单（文本段与表达式段交替）
         */
        private final List<Segment> segments;

        /**
         * 构造已编译模板
         *
         * @param templateLength 原模板长度
         * @param segments       片段清单
         */
        private Compiled(int templateLength, List<Segment> segments) {
            this.templateLength = templateLength;
            this.segments = segments;
        }

        /**
         * 按变量渲染
         *
         * @param vars 变量通道
         * @return 渲染结果
         */
        private String render(Map<String, Object> vars) {
            StringBuilder builder = new StringBuilder(templateLength + 32);
            for (Segment segment : segments) {
                if (segment.expression() == null) {
                    builder.append(segment.text());
                    continue;
                }
                Object value;
                try {
                    value = segment.expression().eval(vars::get);
                } catch (RuntimeException e) {
                    throw new BusinessException("模板表达式求值失败[" + segment.text() + "]：" + e.getMessage());
                }
                if (value != null) {
                    builder.append(value);
                }
            }
            return builder.toString();
        }
    }
}
