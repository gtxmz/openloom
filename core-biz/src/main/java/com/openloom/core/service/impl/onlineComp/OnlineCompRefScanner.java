package com.openloom.core.service.impl.onlineComp;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.SysBizViewEntity;
import com.openloom.core.domain.bizDesign.SysBizViewVersionEntity;
import com.openloom.core.domain.dypage.SysDynamicPageEntity;
import com.openloom.core.domain.dypage.SysDynamicPageVersionEntity;
import com.openloom.core.domain.onlineComp.OnlineCompRefDTO;
import com.openloom.core.domain.onlineComp.OnlineCompRefsDTO;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 在线组件引用扫描器：找出把「x-online-{code}」组件放进配置里的动态页面与业务视图
 * <p>引用关系写在 schema / overrides 的组件树中（{@code type} 字段），没有反向表可用；
 * 先按 {@code "x-online-{code}"} 文本预筛（带闭合引号，规避 abc 与 abc-def 前缀重叠），
 * 再解析 JSON 递归匹配 type 精确相等，避免全量解析大配置。</p>
 * <p>位置分三态：CURRENT=当前生效内容，DRAFT=未发布草稿，VERSION=历史版本。
 * 删除组件只阻断 CURRENT 与 DRAFT，历史版本中的引用仅展示。</p>
 *
 */
@Component
public class OnlineCompRefScanner {

    /**
     * 命中路径最大保留层级（超出时省略前缀）
     */
    private static final int MAX_PATH_SEGMENTS = 6;

    /**
     * 命中路径最大字符数
     */
    private static final int MAX_PATH_LENGTH = 300;

    @Inject
    protected EasyEntityQuery db;

    /**
     * 扫描指定组件编码的全部引用
     *
     * @param code 组件编码
     * @return 引用清单与阻断统计（blockingCount=当前生效+草稿引用数，historyCount=历史版本引用数）
     */
    public OnlineCompRefsDTO scan(String code) {
        var result = new OnlineCompRefsDTO();
        result.setCode(code);
        if (StringUtils.isEmpty(code)) {
            return result;
        }
        var refs = new ArrayList<OnlineCompRefDTO>();
        collectFromPages(code, refs);
        collectFromViews(code, refs);
        result.setList(refs);
        applySummary(result, refs);
        return result;
    }

    /**
     * 汇总阻断与历史引用数量
     *
     * @param result 引用结果
     * @param refs   引用清单
     */
    static void applySummary(OnlineCompRefsDTO result, List<OnlineCompRefDTO> refs) {
        result.setBlockingCount((int) refs.stream().filter(ref -> !"VERSION".equals(ref.getLocation())).count());
        result.setHistoryCount((int) refs.stream().filter(ref -> "VERSION".equals(ref.getLocation())).count());
    }

    /**
     * 判断版本行是否与主表当前生效内容同源（同源的行已由 CURRENT 统计，需跳过避免重复）
     *
     * @param currentVersion 主表当前生效版本号
     * @param rowVersion     版本行版本号
     * @return 是否同源
     */
    static boolean isCurrentVersionRow(Integer currentVersion, Integer rowVersion) {
        return Objects.equals(currentVersion, rowVersion);
    }

    /**
     * 扫描动态页面当前内容、草稿与历史版本（页面无业务归属，全量扫描）
     *
     * @param code 组件编码
     * @param out  引用结果
     */
    private void collectFromPages(String code, List<OnlineCompRefDTO> out) {
        var pages = db.queryable(SysDynamicPageEntity.class).toList();
        var pageById = new HashMap<Long, SysDynamicPageEntity>();
        for (var page : pages) {
            if (Boolean.TRUE.equals(page.getIsDir())) {
                continue;
            }
            pageById.put(page.getId(), page);
            addIfHit("DYPAGE", "CURRENT", page.getId(), page.getName(), null, null, page.getSchema(), code, out);
            addIfHit("DYPAGE", "DRAFT", page.getId(), page.getName(), null, null, page.getDraftSchema(), code, out);
        }
        if (pageById.isEmpty()) {
            return;
        }
        var versions = db.queryable(SysDynamicPageVersionEntity.class).toList();
        for (var ver : versions) {
            var page = pageById.get(ver.getPageId());
            if (page == null) {
                continue;
            }
            // 当前版本行与主表 schema 同源，CURRENT 已统计，避免重复
            if (isCurrentVersionRow(page.getVersion(), ver.getVersion())) {
                continue;
            }
            addIfHit("DYPAGE", "VERSION", page.getId(), page.getName(), null, ver.getVersion(),
                    ver.getSchema(), code, out);
        }
    }

    /**
     * 扫描业务视图当前内容与历史版本（视图编码仅业务内唯一，组件 type 不含业务，故全量扫描）
     *
     * @param code 组件编码
     * @param out  引用结果
     */
    private void collectFromViews(String code, List<OnlineCompRefDTO> out) {
        var views = db.queryable(SysBizViewEntity.class).toList();
        var viewById = new HashMap<Long, SysBizViewEntity>();
        for (var view : views) {
            viewById.put(view.getId(), view);
            var hit = mergeHit(view.getSchema(), view.getOverrides(), code);
            if (hit != null) {
                out.add(buildRef("BIZVIEW", "CURRENT", view.getId(), view.getName(), view.getCode(), null, hit));
            }
        }
        if (viewById.isEmpty()) {
            return;
        }
        var versions = db.queryable(SysBizViewVersionEntity.class).toList();
        for (var ver : versions) {
            var view = viewById.get(ver.getViewId());
            if (view == null) {
                continue;
            }
            // 当前版本行与主表内容同源，CURRENT 已统计
            if (isCurrentVersionRow(view.getVersion(), ver.getVersion())) {
                continue;
            }
            var hit = mergeHit(ver.getSchema(), ver.getOverrides(), code);
            if (hit != null) {
                out.add(buildRef("BIZVIEW", "VERSION", view.getId(), view.getName(), view.getCode(),
                        ver.getVersion(), hit));
            }
        }
    }

    /**
     * 命中即登记引用项
     *
     * @param refType  引用方类型
     * @param location 引用位置
     * @param refId    引用方ID
     * @param refName  引用方名称
     * @param refCode  引用方编码
     * @param version  版本号（历史版本时有值）
     * @param json     配置 JSON
     * @param code     组件编码
     * @param out      引用结果
     */
    private void addIfHit(String refType, String location, Long refId, String refName, String refCode,
                          Integer version, String json, String code, List<OnlineCompRefDTO> out) {
        var hit = hit(json, code);
        if (hit != null) {
            out.add(buildRef(refType, location, refId, refName, refCode, version, hit));
        }
    }

    /**
     * 合并 schema 与 overrides 的命中结果
     *
     * @param schema    视图结构
     * @param overrides 视图覆盖
     * @param code      组件编码
     * @return 合并后的命中（均未命中原样返回 null）
     */
    private Hit mergeHit(String schema, String overrides, String code) {
        var first = hit(schema, code);
        var second = hit(overrides, code);
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        first.count += second.count;
        return first;
    }

    /**
     * 组装引用项
     *
     * @param refType  引用方类型
     * @param location 引用位置
     * @param refId    引用方ID
     * @param refName  引用方名称
     * @param refCode  引用方编码
     * @param version  版本号
     * @param hit      命中信息
     * @return 引用项
     */
    private OnlineCompRefDTO buildRef(String refType, String location, Long refId, String refName, String refCode,
                                      Integer version, Hit hit) {
        var ref = new OnlineCompRefDTO();
        ref.setRefType(refType);
        ref.setLocation(location);
        ref.setRefId(refId);
        ref.setRefName(refName);
        ref.setRefCode(refCode);
        ref.setVersion(version);
        ref.setHitCount(hit.count);
        ref.setHitPath(hit.path);
        return ref;
    }

    /**
     * 判断配置 JSON 中是否引用了目标组件
     *
     * @param json 配置 JSON
     * @param code 组件编码
     * @return 命中信息（未引用或非法 JSON 返回 null）
     */
    static Hit hit(String json, String code) {
        var marker = "\"x-online-" + code + "\"";
        if (StringUtils.isEmpty(json) || !json.contains(marker)) {
            return null;
        }
        Object root;
        try {
            root = JsonUtils.deserialize(json);
        } catch (Exception e) {
            // 截断但结构可推断的配置（草稿保存中断、人工截取）补齐括号后再试一次：宁可多阻断也不漏判
            try {
                root = JsonUtils.deserialize(repairTruncated(json));
            } catch (Exception retry) {
                // 脏配置解析不了也无法渲染成组件，不阻断删除
                return null;
            }
        }
        var hit = new Hit();
        hitNode(root, "x-online-" + code, "", hit);
        return hit.count > 0 ? hit : null;
    }

    /**
     * 截断 JSON 的容错补齐：闭合未结束的字符串、去掉悬空逗号、按未闭合层级补右括号。
     *
     * @param json 原始配置文本
     * @return 补齐后的文本
     */
    static String repairTruncated(String json) {
        var closers = new ArrayDeque<Character>();
        var inString = false;
        var escaped = false;
        for (var i = 0; i < json.length(); i++) {
            var ch = json.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == '{') {
                closers.push('}');
            } else if (ch == '[') {
                closers.push(']');
            } else if (ch == '}' || ch == ']') {
                if (!closers.isEmpty() && closers.peek() == ch) {
                    closers.pop();
                }
            }
        }
        var repaired = new StringBuilder(json);
        if (escaped) {
            // 截断在转义符后：去掉悬空反斜杠，避免补出的引号被转义
            repaired.setLength(repaired.length() - 1);
        }
        if (inString) {
            repaired.append('"');
        }
        var end = repaired.length();
        while (end > 0 && Character.isWhitespace(repaired.charAt(end - 1))) {
            end--;
        }
        if (end > 0 && repaired.charAt(end - 1) == ',') {
            repaired.setLength(end - 1);
        }
        while (!closers.isEmpty()) {
            repaired.append(closers.pop());
        }
        return repaired.toString();
    }

    /**
     * 递归组件树匹配 type（覆盖 children / labelChildren / headerChildren / slots 等任意嵌套）
     *
     * @param node 当前节点
     * @param type 目标组件类型
     * @param path 当前组件链路
     * @param hit  命中累加器
     */
    static void hitNode(Object node, String type, String path, Hit hit) {
        if (node instanceof Map<?, ?> map) {
            var currentPath = path;
            var label = map.get("label") != null ? map.get("label") : map.get("id");
            if (label != null) {
                var segment = StringUtils.toString(label);
                currentPath = path.isEmpty() ? segment : path + " > " + segment;
            }
            if (type.equals(map.get("type"))) {
                hit.count++;
                if (hit.path == null) {
                    hit.path = truncate(currentPath.isEmpty() ? type : currentPath);
                }
            }
            for (var value : map.values()) {
                hitNode(value, type, currentPath, hit);
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                hitNode(item, type, path, hit);
            }
        }
    }

    /**
     * 命中路径截断（保留最后若干层与末尾字符，避免弹窗撑爆）
     *
     * @param path 完整路径
     * @return 截断后的路径
     */
    private static String truncate(String path) {
        var result = path;
        var segments = result.split(" > ");
        if (segments.length > MAX_PATH_SEGMENTS) {
            result = "... > " + String.join(" > ",
                    Arrays.copyOfRange(segments, segments.length - MAX_PATH_SEGMENTS, segments.length));
        }
        return result.length() > MAX_PATH_LENGTH ? result.substring(result.length() - MAX_PATH_LENGTH) : result;
    }

    /**
     * 单份配置的命中信息
     */
    static class Hit {
        /**
         * 命中次数
         */
        int count;
        /**
         * 首个命中的组件链路
         */
        String path;
    }
}
