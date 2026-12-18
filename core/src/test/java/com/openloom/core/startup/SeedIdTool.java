package com.openloom.core.startup;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.IdFormat;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 种子 ID 生成与校验工具（测试源，不进生产包）。
 *
 * <p>两个子命令：</p>
 * <ul>
 *   <li>{@code gen [数量] [机器ID]}：按 {@link IdFormat} 的雪花结构批量生成合规 ID，写种子文件时以此为准；</li>
 *   <li>{@code check [种子目录]}：校验种子清单内全部文件——显式 ID 与引用字段必须符合本系统雪花结构，
 *       主键不得重复，引用（parentId/ancestors/dictId/modelId/clientId/compId 等）必须闭合。
 *       由 openloom-core 的 exec-maven-plugin 在 {@code test-compile} 阶段调用，校验失败即中断构建。</li>
 * </ul>
 *
 * <p>未显式传入种子目录时，通过 classpath 资源 {@code seed/manifest.json} 定位——
 * exec:java 的工作目录是执行 mvn 的目录而非模块根，不能用相对路径。</p>
 */
public final class SeedIdTool {
    /**
     * 种子清单的 classpath 相对路径（process-resources 已复制到 target/classes）
     */
    private static final String MANIFEST_RESOURCE = "seed/manifest.json";
    /**
     * 种子清单文件名
     */
    private static final String MANIFEST_FILE = "manifest.json";
    /**
     * 显式雪花 ID 的识别规则：15~19 位纯数字
     */
    private static final Pattern SNOWFLAKE = Pattern.compile("^\\d{15,19}$");
    /**
     * 引用属性名后缀：以 id 结尾（忽略大小写）的字符串字段视为 ID 引用
     */
    private static final String ID_SUFFIX = "id";
    /**
     * 祖先串属性名
     */
    private static final String ANCESTORS = "ancestors";
    /**
     * 多租户字段：任何表内 compId 都引用 sys_comp
     */
    private static final String COMP_ID = "compId";
    /**
     * 种子表登记的条件引用（与 SeedDataInitializer 的 allowedTables 登记保持一致）
     */
    private static final Map<String, Map<String, String>> REFERENCES = Map.of(
            "sys_menu", Map.of("parentId", "sys_menu"),
            "sys_business", Map.of("moduleId", "sys_biz_module"),
            "sys_dict", Map.of("compId", "sys_comp"),
            "sys_dict_item", Map.of("dictId", "sys_dict"),
            "sys_biz_data_model", Map.of("businessId", "sys_business"),
            "sys_biz_data_model_field", Map.of("modelId", "sys_biz_data_model", "dictId", "sys_dict"),
            "sys_api_client", Map.of("compId", "sys_comp"),
            "sys_api_config", Map.of("clientId", "sys_api_client")
    );

    private SeedIdTool() {
    }

    /**
     * 命令行入口：gen [数量] [机器ID] 或 check [种子目录]
     *
     * @param args 子命令与参数
     */
    public static void main(String[] args) {
        var out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        var command = args.length > 0 ? args[0] : "check";
        switch (command) {
            case "gen" -> gen(out, args);
            case "check" -> {
                var dir = args.length > 1 ? Path.of(args[1]).toAbsolutePath() : locateSeedDir();
                var errors = check(dir, out);
                if (!errors.isEmpty()) {
                    out.println("种子 ID 校验失败，共 " + errors.size() + " 处：");
                    errors.forEach(e -> out.println("  - " + e));
                    throw new IllegalStateException("种子 ID 校验未通过（" + errors.size() + " 处），请用 SeedIdTool gen 重新生成合规 ID");
                }
            }
            default -> throw new IllegalArgumentException("未知子命令[" + command + "]，仅支持 gen / check");
        }
    }

    /**
     * 按雪花结构批量生成 ID 并打印（可直接粘贴进种子文件）
     */
    private static void gen(PrintStream out, String[] args) {
        var count = args.length > 1 ? Integer.parseInt(args[1]) : 5;
        var workerId = args.length > 2 ? Integer.parseInt(args[2]) : 1;
        if (count <= 0 || count > 100_000) {
            throw new IllegalArgumentException("生成数量必须在 1~100000 之间，当前为" + count);
        }
        var now = System.currentTimeMillis();
        for (var i = 0; i < count; i++) {
            var timestamp = now + i / 1024;
            var sequence = i % 1024;
            var id = IdFormat.compose(timestamp, sequence, workerId);
            if (!IdFormat.isValidId(id)) {
                throw new IllegalStateException("生成的 ID 未通过结构校验：" + id);
            }
            out.println(id);
        }
    }

    /**
     * 通过 classpath 资源定位种子目录（exec:java 的工作目录不可靠，不能依赖相对路径）
     *
     * @return 种子目录
     */
    private static Path locateSeedDir() {
        var url = SeedIdTool.class.getClassLoader().getResource(MANIFEST_RESOURCE);
        if (url == null || !"file".equals(url.getProtocol())) {
            throw new IllegalStateException("classpath 中未找到 " + MANIFEST_RESOURCE + "（需先执行 process-resources），实际为 " + url);
        }
        try {
            return Path.of(url.toURI()).getParent();
        } catch (Exception e) {
            throw new IllegalStateException("种子目录定位失败：" + url, e);
        }
    }

    /**
     * 校验种子目录：返回全部错误（为空表示通过）
     */
    private static List<String> check(Path dir, PrintStream out) {
        var errors = new ArrayList<String>();
        var manifestPath = dir.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestPath)) {
            return List.of("未找到种子清单[" + manifestPath.toAbsolutePath() + "]");
        }
        List<String> files;
        try {
            var root = asMap(JsonUtils.deserialize(Files.readString(manifestPath, StandardCharsets.UTF_8)));
            files = asList(root.get("files")).stream().map(String::valueOf).toList();
        } catch (IOException e) {
            return List.of("读取种子清单失败：" + e.getMessage());
        }
        // 第一遍：解析全部文件，校验显式 ID 结构、主键重复，收集各表 ID 集合
        var tableIds = new HashMap<String, Set<String>>();
        var parsed = new LinkedHashMap<String, TableRows>();
        for (var file : files) {
            var path = dir.resolve(file);
            if (!Files.isRegularFile(path)) {
                errors.add("清单声明的文件不存在：" + file);
                continue;
            }
            Map<String, Object> root;
            try {
                root = asMap(JsonUtils.deserialize(Files.readString(path, StandardCharsets.UTF_8)));
            } catch (IOException e) {
                errors.add(file + " 读取失败：" + e.getMessage());
                continue;
            }
            var table = String.valueOf(root.get("table"));
            var rows = asList(root.get("rows"));
            var ids = tableIds.computeIfAbsent(table, k -> new HashSet<>());
            var rowsView = new TableRows(table, rows);
            parsed.put(file, rowsView);
            for (var i = 0; i < rows.size(); i++) {
                var row = asMap(rows.get(i));
                var pathPrefix = file + " rows[" + i + "]";
                var id = row.get("id");
                if (id != null) {
                    var idText = String.valueOf(id);
                    if (!SNOWFLAKE.matcher(idText).matches() || !IdFormat.isValidId(idText)) {
                        errors.add(pathPrefix + ".id=" + idText + " 不符合 IdUtils 雪花结构（须为 15~19 位数字）");
                    }
                    if (!ids.add(idText)) {
                        errors.add(pathPrefix + ".id=" + idText + " 与表[" + table + "]内其他行重复");
                    }
                }
                // 字段级结构校验：id 语义字段（属性名以 id 结尾）与 ancestors
                for (var entry : row.entrySet()) {
                    var key = entry.getKey();
                    var value = entry.getValue();
                    if (value == null) {
                        continue;
                    }
                    if (ANCESTORS.equals(key)) {
                        for (var token : String.valueOf(value).split(",")) {
                            if (token.isBlank()) {
                                continue;
                            }
                            if (!SNOWFLAKE.matcher(token).matches() || !IdFormat.isValidId(token)) {
                                errors.add(pathPrefix + ".ancestors 中 " + token + " 不符合 IdUtils 雪花结构");
                            }
                        }
                    } else if (key.toLowerCase(Locale.ROOT).endsWith(ID_SUFFIX)) {
                        var text = String.valueOf(value);
                        // 纯数字值必须符合雪花结构；非纯数字视为非本系统 ID（如业务编号），不误伤
                        if (!text.isEmpty() && text.chars().allMatch(Character::isDigit)
                                && (!SNOWFLAKE.matcher(text).matches() || !IdFormat.isValidId(text))) {
                            errors.add(pathPrefix + "." + key + "=" + text + " 不符合 IdUtils 雪花结构");
                        }
                    }
                }
            }
        }
        // 第二遍：引用闭合校验
        for (var entry : parsed.entrySet()) {
            var file = entry.getKey();
            var view = entry.getValue();
            var references = new HashMap<>(REFERENCES.getOrDefault(view.table, Map.of()));
            references.putIfAbsent(COMP_ID, "sys_comp");
            for (var i = 0; i < view.rows.size(); i++) {
                var row = asMap(view.rows.get(i));
                var pathPrefix = file + " rows[" + i + "]";
                for (var ref : references.entrySet()) {
                    var value = row.get(ref.getKey());
                    if (value == null || String.valueOf(value).isBlank()) {
                        continue;
                    }
                    var text = String.valueOf(value);
                    var targetIds = tableIds.getOrDefault(ref.getValue(), Set.of());
                    if (!targetIds.contains(text)) {
                        errors.add(pathPrefix + "." + ref.getKey() + "=" + text + " 未在种子表[" + ref.getValue() + "]中定义");
                    }
                }
                var ancestors = row.get(ANCESTORS);
                if (ancestors != null) {
                    var ownIds = tableIds.getOrDefault(view.table, Set.of());
                    for (var token : String.valueOf(ancestors).split(",")) {
                        if (token.isBlank()) {
                            continue;
                        }
                        if (!ownIds.contains(token)) {
                            errors.add(pathPrefix + ".ancestors 中 " + token + " 未在种子表[" + view.table + "]中定义");
                        }
                    }
                }
            }
        }
        if (errors.isEmpty()) {
            out.println("种子 ID 校验通过：清单 " + files.size() + " 个文件，表 " + tableIds.size() + " 张");
        }
        return errors;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : List.of();
    }

    /**
     * 单表种子行视图
     *
     * @param table 表名
     * @param rows  行数据
     */
    private record TableRows(String table, List<Object> rows) {
    }
}
