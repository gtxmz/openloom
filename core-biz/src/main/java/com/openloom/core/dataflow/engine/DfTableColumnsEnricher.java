package com.openloom.core.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.dataflow.engine.node.builtin.TableRefs;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 设计态列结构富化：把「数据库输入（选表模式）」与「数据库输出（已存在表模式）」节点的表真实列结构
 * 固化到节点配置 {@code tableColumns}（真实大小写、物理列序），运行时直接按快照构建 SQL 与列映射，
 * 不再查询数据库元数据。
 * <p>按 JSON 树操作（不经强类型实体往返），保留前端展示字段（位置/尺寸等）与未知属性；
 * 循环容器的内部流程（properties.subFlow，对象或 JSON 文本）递归处理。</p>
 *
 * @since 0.0.1
 */
@Slf4j
public final class DfTableColumnsEnricher {
    /**
     * 节点配置中的列结构快照键
     */
    public static final String PROP_TABLE_COLUMNS = "tableColumns";
    /**
     * 自动建表节点继承的源表列结构键（列名/语义类型/长度/精度/非空/注释/主键）
     */
    public static final String PROP_CREATE_COLUMNS = "createColumns";
    /**
     * 自动建表节点继承的源表索引键（名称/唯一性/列清单）
     */
    public static final String PROP_CREATE_INDEXES = "createIndexes";
    /**
     * 自动建表节点继承的源表定位键（数据源/目录/模式/表）
     */
    public static final String PROP_SOURCE_TABLE_REF = "sourceTableRef";
    /**
     * 数据库输入节点类型
     */
    private static final String TYPE_DB_READ = "builtin:dbRead";
    /**
     * 数据库输出节点类型
     */
    private static final String TYPE_DB_WRITE = "builtin:dbWrite";
    /**
     * 循环容器内部流程键
     */
    private static final String PROP_SUB_FLOW = "subFlow";

    private DfTableColumnsEnricher() {
    }

    /**
     * 富化结果
     *
     * @param flowJson     富化后的定义 JSON（入参为空时原样返回）
     * @param failures     富化失败明细（节点名: 原因），失败节点保留旧快照
     * @param missingNodes 无可用快照的目标节点名（未选表或从未成功固化）
     */
    public record Result(String flowJson, List<String> failures, List<String> missingNodes) {
    }

    /**
     * 富化数据处理流定义
     *
     * @param flowJson 流定义 JSON（nodes/edges 结构）
     * @return 富化结果
     * @throws BusinessException 定义不是合法 JSON 时抛出
     */
    public static Result enrich(String flowJson) {
        var failures = new ArrayList<String>();
        var missingNodes = new ArrayList<String>();
        if (StringUtils.isEmpty(flowJson)) {
            return new Result(flowJson, failures, missingNodes);
        }
        Map<String, Object> root;
        try {
            root = JsonUtils.deserialize(flowJson);
        } catch (Exception e) {
            throw new BusinessException("数据处理流定义解析失败：" + e.getMessage());
        }
        if (root == null) {
            return new Result(flowJson, failures, missingNodes);
        }
        enrichDefinition(root, failures, missingNodes);
        return new Result(JsonUtils.serialize(root), failures, missingNodes);
    }

    /**
     * 仅富化单个节点的配置（节点级预览等场景直接传 properties）
     *
     * @param type       节点类型
     * @param nodeName   节点名（报错用）
     * @param properties 节点配置（就地写回 tableColumns）
     * @return 富化结果（flowJson 为 null）
     */
    public static Result enrichNodeProperties(String type, String nodeName, Map<String, Object> properties) {
        var failures = new ArrayList<String>();
        var missingNodes = new ArrayList<String>();
        enrichNode(type, nodeName, properties, failures, missingNodes);
        return new Result(null, failures, missingNodes);
    }

    /**
     * 富化定义内的节点（含嵌套子流程）
     *
     * @param definition   定义树
     * @param failures     失败清单（累积）
     * @param missingNodes 缺快照节点清单（累积）
     */
    private static void enrichDefinition(Map<String, Object> definition, List<String> failures,
                                         List<String> missingNodes) {
        if (!(definition.get("nodes") instanceof List<?> nodes)) {
            return;
        }
        for (Object item : nodes) {
            if (!(item instanceof Map<?, ?> rawNode)) {
                continue;
            }
            Map<String, Object> node = asMap(rawNode);
            if (!(node.get("properties") instanceof Map<?, ?> rawProps)) {
                continue;
            }
            Map<String, Object> properties = asMap(rawProps);
            enrichNode(textOf(node.get("type")), nodeName(node), properties, failures, missingNodes);
            Object subFlow = properties.get(PROP_SUB_FLOW);
            if (subFlow != null) {
                enrichSubFlow(properties, subFlow, failures, missingNodes);
            }
        }
        enrichCreateNodes(definition, failures);
    }

    /**
     * 图级继承：自动建表节点若唯一上游为「选表读取」节点，固化其表结构（列+索引）供运行期建表继承
     * <p>多源（join/union）不继承并清除旧属性；无上游不继承；读取失败记入 failures 并保留旧属性，
     * 不静默产出半份结构。</p>
     *
     * @param definition 图定义（nodes/edges）
     * @param failures   失败清单（累积）
     */
    private static void enrichCreateNodes(Map<String, Object> definition, List<String> failures) {
        if (!(definition.get("nodes") instanceof List<?> nodes)) {
            return;
        }
        var byId = new LinkedHashMap<String, Map<String, Object>>();
        for (Object item : nodes) {
            if (!(item instanceof Map<?, ?> rawNode)) {
                continue;
            }
            var node = asMap(rawNode);
            var id = textOf(node.get("id"));
            if (!id.isEmpty()) {
                byId.putIfAbsent(id, node);
            }
        }
        if (byId.isEmpty()) {
            return;
        }
        var upstream = new HashMap<String, List<String>>();
        if (definition.get("edges") instanceof List<?> edges) {
            for (Object item : edges) {
                if (!(item instanceof Map<?, ?> rawEdge)) {
                    continue;
                }
                var edge = asMap(rawEdge);
                var source = textOf(edge.get("source"));
                var target = textOf(edge.get("target"));
                if (!source.isEmpty() && !target.isEmpty()) {
                    upstream.computeIfAbsent(target, key -> new ArrayList<>()).add(source);
                }
            }
        }
        for (var entry : byId.entrySet()) {
            var node = entry.getValue();
            if (!TYPE_DB_WRITE.equals(textOf(node.get("type")))
                    || !(node.get("properties") instanceof Map<?, ?> rawProps)) {
                continue;
            }
            var properties = asMap(rawProps);
            if (!TableRefs.MODE_CREATE.equalsIgnoreCase(textOf(properties.get("tableMode")))) {
                continue;
            }
            var reads = upstreamReads(entry.getKey(), byId, upstream);
            if (reads.size() != 1) {
                clearInherited(properties);
                if (reads.size() > 1) {
                    log.info("自动建表节点[{}]存在多个上游选表读取，按上游列结构建表，不继承单表约束与索引", nodeName(node));
                }
                continue;
            }
            var readNode = reads.getFirst();
            var readProps = readNode.get("properties") instanceof Map<?, ?> rawRead
                    ? asMap(rawRead) : Map.<String, Object>of();
            var dsRef = textOf(readProps.get("dsRef"));
            var ref = TableRefs.parseQuiet(readProps.get("tableRef"));
            if (ref.empty()) {
                clearInherited(properties);
                continue;
            }
            try {
                var spec = DynamicTableFacade.importTableSpec(dsRef.isEmpty() ? null : dsRef,
                        ref.catalog(), ref.schema(), ref.table());
                properties.put(PROP_CREATE_COLUMNS, createColumnsOf(spec.columns()));
                properties.put(PROP_CREATE_INDEXES, createIndexesOf(spec.indexes()));
                properties.put(PROP_SOURCE_TABLE_REF, sourceRefOf(dsRef, ref));
            } catch (Exception e) {
                log.warn("自动建表节点[{}]继承上游表[{}]结构失败，保留旧属性：{}", nodeName(node), ref.table(),
                        e.getMessage());
                failures.add("节点[" + nodeName(node) + "]继承上游表结构失败: " + e.getMessage());
            }
        }
    }

    /**
     * 反向遍历上游，收集「选表读取」节点（穿过中间节点，按节点 id 去重；遇读取节点不再向上）
     *
     * @param nodeId   起点节点
     * @param byId     节点 id → 节点
     * @param upstream 目标节点 → 直接上游节点 id 清单
     * @return 上游选表读取节点清单
     */
    private static List<Map<String, Object>> upstreamReads(String nodeId,
                                                           Map<String, Map<String, Object>> byId,
                                                           Map<String, List<String>> upstream) {
        var reads = new ArrayList<Map<String, Object>>();
        var visited = new LinkedHashSet<String>();
        var queue = new ArrayDeque<>(upstream.getOrDefault(nodeId, List.of()));
        while (!queue.isEmpty()) {
            var id = queue.poll();
            if (!visited.add(id)) {
                continue;
            }
            var node = byId.get(id);
            if (node == null) {
                continue;
            }
            if (TYPE_DB_READ.equals(textOf(node.get("type")))) {
                var props = node.get("properties") instanceof Map<?, ?> raw
                        ? asMap(raw) : Map.<String, Object>of();
                if (DbReadSqlBuilder.MODE_TABLE.equalsIgnoreCase(textOf(props.get("mode")))
                        && !TableRefs.parseQuiet(props.get("tableRef")).empty()) {
                    reads.add(node);
                }
                continue;
            }
            queue.addAll(upstream.getOrDefault(id, List.of()));
        }
        return reads;
    }

    /**
     * 清除继承属性（上游变化后旧继承结构不得残留）
     *
     * @param properties 节点配置
     */
    private static void clearInherited(Map<String, Object> properties) {
        properties.remove(PROP_CREATE_COLUMNS);
        properties.remove(PROP_CREATE_INDEXES);
        properties.remove(PROP_SOURCE_TABLE_REF);
    }

    /**
     * 列规格转 JSON 结构（null 字段保留为 null，运行期按缺失处理）
     *
     * @param specs 列规格
     * @return JSON 结构
     */
    private static List<Map<String, Object>> createColumnsOf(List<DynamicTableFacade.TableColumnSpec> specs) {
        var columns = new ArrayList<Map<String, Object>>(specs.size());
        for (var spec : specs) {
            var column = new LinkedHashMap<String, Object>();
            column.put("name", spec.name());
            column.put("kind", spec.kind() == null ? null : spec.kind().name());
            column.put("length", spec.length());
            column.put("scale", spec.scale());
            column.put("notNull", spec.notNull());
            column.put("comment", spec.comment());
            column.put("primaryKey", spec.primaryKey());
            columns.add(column);
        }
        return columns;
    }

    /**
     * 索引规格转 JSON 结构
     *
     * @param specs 索引规格
     * @return JSON 结构
     */
    private static List<Map<String, Object>> createIndexesOf(List<DynamicTableFacade.TableIndexSpec> specs) {
        var indexes = new ArrayList<Map<String, Object>>(specs.size());
        for (var spec : specs) {
            var index = new LinkedHashMap<String, Object>();
            index.put("name", spec.name());
            index.put("unique", spec.unique());
            index.put("columns", new ArrayList<>(spec.columns()));
            indexes.add(index);
        }
        return indexes;
    }

    /**
     * 源表定位转 JSON 结构（溯源与日志用）
     *
     * @param dsRef 数据源名
     * @param ref   表定位
     * @return JSON 结构
     */
    private static Map<String, Object> sourceRefOf(String dsRef, TableRefs.TableRef ref) {
        var sourceRef = new LinkedHashMap<String, Object>();
        sourceRef.put("dsRef", dsRef == null ? "" : dsRef);
        sourceRef.put("catalog", ref.catalog());
        sourceRef.put("schema", ref.schema());
        sourceRef.put("table", ref.table());
        return sourceRef;
    }

    /**
     * 富化单个节点：数据库输入选表模式、数据库输出已存在表模式固化列结构
     *
     * @param type         节点类型
     * @param nodeName     节点名（报错用）
     * @param properties   节点配置
     * @param failures     失败清单（累积）
     * @param missingNodes 缺快照节点清单（累积）
     */
    private static void enrichNode(String type, String nodeName, Map<String, Object> properties,
                                   List<String> failures, List<String> missingNodes) {
        List<String> columns;
        String dsRef = textOf(properties.get("dsRef"));
        if (TYPE_DB_READ.equals(type)) {
            String mode = textOf(properties.get("mode")).toUpperCase(Locale.ROOT);
            if (!DbReadSqlBuilder.MODE_TABLE.equals(mode)) {
                return;
            }
            var ref = TableRefs.parse(properties.get("tableRef"));
            columns = fetchColumns(dsRef, ref, nodeName, failures);
        } else if (TYPE_DB_WRITE.equals(type)) {
            String tableMode = textOf(properties.get("tableMode")).toUpperCase(Locale.ROOT);
            if (TableRefs.MODE_CREATE.equals(tableMode)) {
                return;
            }
            columns = fetchColumns(dsRef, TableRefs.ofForWrite(properties), nodeName, failures);
        } else {
            return;
        }
        if (columns != null) {
            properties.put(PROP_TABLE_COLUMNS, columns);
            return;
        }
        Object old = properties.get(PROP_TABLE_COLUMNS);
        if (!(old instanceof List<?> oldColumns) || oldColumns.isEmpty()) {
            missingNodes.add(nodeName);
        }
    }

    /**
     * 递归富化循环容器的内部流程（对象写回对象，JSON 文本写回文本）
     *
     * @param properties   容器节点配置
     * @param subFlow      内部流程原始值
     * @param failures     失败清单（累积）
     * @param missingNodes 缺快照节点清单（累积）
     */
    private static void enrichSubFlow(Map<String, Object> properties, Object subFlow, List<String> failures,
                                      List<String> missingNodes) {
        if (subFlow instanceof Map<?, ?> rawSub) {
            Map<String, Object> subDefinition = asMap(rawSub);
            enrichDefinition(subDefinition, failures, missingNodes);
            return;
        }
        String text = String.valueOf(subFlow).trim();
        if (text.isEmpty() || !text.startsWith("{")) {
            return;
        }
        try {
            Map<String, Object> subDefinition = JsonUtils.deserialize(text);
            if (subDefinition == null) {
                return;
            }
            enrichDefinition(subDefinition, failures, missingNodes);
            properties.put(PROP_SUB_FLOW, JsonUtils.serialize(subDefinition));
        } catch (Exception e) {
            failures.add("循环容器内部流程: " + e.getMessage());
        }
    }

    /**
     * 读取表真实列名（物理列序），失败返回 null 并记入失败清单
     *
     * @param dsRef    数据源名（空=默认数据源）
     * @param ref      表定位
     * @param nodeName 节点名
     * @param failures 失败清单（累积）
     * @return 列名清单或 null
     */
    private static List<String> fetchColumns(String dsRef, TableRefs.TableRef ref, String nodeName,
                                             List<String> failures) {
        if (ref == null || ref.empty()) {
            return null;
        }
        try {
            List<PhysicalTableColumn> columns = DynamicTableFacade.importColumns(
                    dsRef.isEmpty() ? null : dsRef, ref.catalog(), ref.schema(), ref.table());
            return columns.stream().map(PhysicalTableColumn::name).toList();
        } catch (Exception e) {
            log.warn("列结构固化失败，节点[{}]保留旧快照：{}", nodeName, e.getMessage());
            failures.add("节点[" + nodeName + "]: " + e.getMessage());
            return null;
        }
    }

    /**
     * 节点展示名（缺省回退节点ID）
     *
     * @param node 节点树
     * @return 展示名
     */
    private static String nodeName(Map<String, Object> node) {
        Object name = node.get("name");
        if (name != null && !String.valueOf(name).isBlank()) {
            return String.valueOf(name);
        }
        Object id = node.get("id");
        return id == null ? "未命名节点" : String.valueOf(id);
    }

    /**
     * 配置值转去空白文本（null → 空串）
     *
     * @param value 配置值
     * @return 文本
     */
    private static String textOf(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    /**
     * JSON 树节点转键为 String 的 Map（Jackson 反序列化结果本身即 String 键）
     *
     * @param raw 原始 Map
     * @return 转换后的 Map
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object raw) {
        return (Map<String, Object>) raw;
    }
}
