package com.openloom.core.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.node.builtin.Props;
import com.openloom.dataflow.engine.node.builtin.Templates;
import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.kernel.http.HttpResult;
import com.openloom.dataflow.spi.DataflowHttpRequest;
import org.noear.solon.annotation.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * API输入节点：按模板 URL 请求外部接口，用 JSONPath 取行数据（支持页码分页），转成数据集。
 * <p>URL/请求头/请求体模板使用与 SQL 同口径的 {@code {{ SnEL表达式 }}}；结果整体物化，受物化预算约束。</p>
 *
 * @since 0.0.1
 */
@Component
public class ApiReadNode implements NodeHandler {
    /**
     * 预览回传文本截断上限（字符）
     */
    private static final int PREVIEW_TEXT_LIMIT = 64 * 1024;
    /**
     * 预览附加信息键：原始响应体
     */
    private static final String PREVIEW_RAW_KEY = "rawBody";
    /**
     * 预览附加信息键：JSONPath 提取结果
     */
    private static final String PREVIEW_EXTRACTED_KEY = "extractedJson";

    @Override
    public String type() {
        return "builtin:apiRead";
    }

    @Override
    public String displayName() {
        return "API输入";
    }

    @Override
    public String group() {
        return "read";
    }

    @Override
    public String description() {
        return "请求外部 HTTP 接口并按 JSONPath 解析为数据行，支持页码分页；URL/请求体用 {{ 表达式 }} 模板";
    }

    @Override
    public int inputArity() {
        return 0;
    }

    @Override
    public int outputArity() {
        return 1;
    }

    @Override
    public boolean previewable() {
        return true;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("url", "请求地址", "string", true, List.of(), null,
                        "https://host/api/items?page={{ page }}", "支持 {{ 表达式 }} 占位（变量通道）"),
                PropertyField.select("method", "请求方法", List.of(
                        new PropertyField.PropertyOption("GET", "GET"),
                        new PropertyField.PropertyOption("POST", "POST"),
                        new PropertyField.PropertyOption("PUT", "PUT"))),
                new PropertyField("headers", "请求头", "kv-list", false, List.of(), null,
                        "{\"Authorization\":\"Bearer {{ token }}\"}", "键值对配置，值支持 {{ 表达式 }}"),
                new PropertyField("bodyTemplate", "请求体模板", "json-template", false, List.of(), null,
                        "{\"page\":{{ page }}}", "非 GET 使用；默认为字段行编辑，可切换 JSON 编辑"),
                PropertyField.select("pagination", "分页方式", List.of(
                        new PropertyField.PropertyOption("NONE", "不分页"),
                        new PropertyField.PropertyOption("PAGE_NO", "页码分页"))),
                PropertyField.number("pageSize", "每页条数", 100),
                PropertyField.number("maxPages", "最大页数", 20),
                new PropertyField("rowsPath", "数据 JSONPath", "string", false, List.of(), null,
                        "$.data.list", "为空表示响应根即数据（数组或单个对象）"),
                new PropertyField("fieldMapping", "字段映射", "field-mapping", false, List.of(), null,
                        "[{\"source\":\"itemName\",\"target\":\"name\"}]", "源字段→输出列名，行为输出列序；为空按响应对象键序取列"),
                PropertyField.number("timeoutSeconds", "超时（秒）", 30)
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        Map<String, Object> vars = ctx.evalVars();
        String method = ctx.str("method").isBlank() ? "GET" : ctx.str("method").toUpperCase();
        String pagination = ctx.str("pagination").isBlank() ? "NONE" : ctx.str("pagination").toUpperCase();
        String rowsPath = ctx.str("rowsPath");
        int pageSize = Math.max(1, ctx.intOf("pageSize", 100));
        int maxPages = Math.max(1, ctx.intOf("maxPages", 20));
        long maxTotal;
        if (ctx.intOf("maxRows", 0) > 0) {
            maxTotal = Math.min(ctx.intOf("maxRows", 0), ctx.budget().maxRows());
        } else {
            maxTotal = ctx.budget().maxRows();
        }
        List<Map<String, Object>> records = new ArrayList<>();
        int page = 1;
        int pageLimit = ctx.preview() ? 1 : maxPages;
        while (page <= pageLimit) {
            Map<String, Object> pageVars = new LinkedHashMap<>(vars);
            if ("PAGE_NO".equals(pagination)) {
                pageVars.put("page", page);
                pageVars.put("pageSize", pageSize);
            }
            List<Map<String, Object>> pageRecords = fetch(ctx, pageVars, method, rowsPath, page, pageSize, pagination);
            records.addAll(pageRecords);
            if (records.size() > maxTotal) {
                if (ctx.preview()) {
                    records = new ArrayList<>(records.subList(0, (int) maxTotal));
                    break;
                }
                throw new BusinessException("API输入节点行数超过上限 " + maxTotal + "，请缩小分页范围或改用 DB 表输入");
            }
            if (!"PAGE_NO".equals(pagination) || pageRecords.size() < pageSize) {
                break;
            }
            page++;
            if (ctx.isCanceled()) {
                break;
            }
        }
        List<Map<String, Object>> fieldMapping = Props.objectList(ctx.properties().get("fieldMapping"));
        List<Map<String, Object>> effectiveMapping = new ArrayList<>();
        for (Map<String, Object> mapping : fieldMapping) {
            if (mapping.get("target") != null && !String.valueOf(mapping.get("target")).isBlank()) {
                effectiveMapping.add(mapping);
            }
        }
        List<String> columns = new ArrayList<>();
        if (!effectiveMapping.isEmpty()) {
            for (Map<String, Object> mapping : effectiveMapping) {
                columns.add(String.valueOf(mapping.get("target")));
            }
        } else if (!records.isEmpty()) {
            columns.addAll(records.getFirst().keySet());
        }
        List<ColumnSchema> outputColumns = new ArrayList<>(columns.size());
        for (String column : columns) {
            outputColumns.add(ColumnSchema.of(column));
        }
        List<Row> rows = new ArrayList<>(records.size());
        for (Map<String, Object> record : records) {
            Object[] values = new Object[columns.size()];
            for (int i = 0; i < columns.size(); i++) {
                String source = effectiveMapping.isEmpty() ? columns.get(i)
                        : String.valueOf(effectiveMapping.get(i).get("source"));
                values[i] = record.get(source);
            }
            rows.add(new Row(values));
        }
        ctx.log("API读取完成：请求 " + page + " 页，共 " + rows.size() + " 行");
        ctx.reportRows(0, rows.size());
        return new DataSet[]{DataSet.of(outputColumns, rows)};
    }

    /**
     * 请求一页数据
     *
     * @param ctx        节点上下文
     * @param pageVars   本页求值变量（已含分页变量）
     * @param method     请求方法
     * @param rowsPath   数据 JSONPath
     * @param page       页码
     * @param pageSize   每页条数
     * @param pagination 分页方式
     * @return 行对象清单
     */
    private List<Map<String, Object>> fetch(NodeContext ctx, Map<String, Object> pageVars, String method,
                                            String rowsPath, int page, int pageSize, String pagination) {
        String url = Templates.render(ctx.str("url"), pageVars);
        DataflowHttpRequest request = ctx.http(url, HttpMethodEnum.valueOf(method));
        Map<String, String> headers = Props.stringMap(ctx.properties().get("headers"));
        headers.forEach((name, value) -> request.header(name, Templates.render(value, pageVars)));
        String bodyTemplate = ctx.str("bodyTemplate");
        if (!bodyTemplate.isBlank() && !"GET".equals(method)) {
            request.jsonBody(Templates.render(bodyTemplate, pageVars));
        }
        if ("PAGE_NO".equals(pagination)) {
            if (!url.contains("page=")) {
                request.addQueryParam("page", String.valueOf(page));
            }
            if (!url.contains("size=") && !url.contains("pageSize=")) {
                request.addQueryParam("size", String.valueOf(pageSize));
            }
        }
        int timeout = Math.max(1, ctx.intOf("timeoutSeconds", 30));
        request.client(builder -> builder
                .connectTimeout(timeout, TimeUnit.SECONDS)
                .readTimeout(timeout, TimeUnit.SECONDS)
                .callTimeout(timeout, TimeUnit.SECONDS));
        HttpResult result;
        try {
            result = request.executeResult();
        } catch (RuntimeException e) {
            throw new BusinessException("API读取请求失败：" + e.getMessage());
        }
        if (!result.successful()) {
            String text = result.bodyText() == null ? "" : result.bodyText();
            throw new BusinessException("API读取请求失败：HTTP " + result.statusCode() + "，响应："
                    + (text.length() > 200 ? text.substring(0, 200) : text));
        }
        String body = result.bodyText();
        if (body == null || body.isBlank()) {
            return List.of();
        }
        Object data;
        try {
            data = rowsPath.isBlank() ? JsonUtils.deserialize(body) : JsonUtils.selectObj(body, rowsPath);
        } catch (RuntimeException e) {
            throw new BusinessException("API读取响应解析失败（JSONPath=" + rowsPath + "）：" + e.getMessage());
        }
        if (ctx.preview()) {
            ctx.previewAttr(PREVIEW_RAW_KEY, truncate(body));
            try {
                ctx.previewAttr(PREVIEW_EXTRACTED_KEY, truncate(JsonUtils.serialize(data)));
            } catch (RuntimeException ignored) {
                // 提取结果无法序列化时仅缺少该预览信息，不影响节点执行
            }
        }
        List<Map<String, Object>> records = new ArrayList<>();
        if (data instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    records.add(toMap(map));
                }
            }
        } else if (data instanceof Map<?, ?> map) {
            records.add(toMap(map));
        }
        return records;
    }

    /**
     * 截断预览回传文本
     *
     * @param text 原始文本
     * @return 截断后的文本
     */
    private static String truncate(String text) {
        if (text == null || text.length() <= PREVIEW_TEXT_LIMIT) {
            return text;
        }
        return text.substring(0, PREVIEW_TEXT_LIMIT) + "\n……（已截断，原文 " + text.length() + " 字符）";
    }

    /**
     * 响应对象转为有序 Map
     *
     * @param map 原始 Map
     * @return 有序 Map
     */
    private static Map<String, Object> toMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }
}
