package com.openloom.core.domain.configSync;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.user.SysUserEntity;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * 配置同步包构建器（测试区侧）：按勾选的入口对象计算依赖闭包，并组装成完整同步包。
 * <p>
 * 依赖闭包的判定口径：把源侧全部同步对象建成「ID → 对象类型」索引，逐行扫描内容 JSON 中的引用键，
 * 命中索引即视为依赖并纳入本次同步；命中不了的 ID（用户、角色、部门等非同步对象）自然忽略。
 * 钉版本引用（如工作流节点上的视图 {code, version}）按视图编码解析到具体视图对象，
 * 视图的全部版本行随对象整体搬运，正式区因此能读到与测试区完全一致的版本行。
 */
@XSlf4j
@Component
public class ConfigSyncPackageBuilder {
    @Inject
    private EasyEntityQuery db;
    @Inject
    private ConfigSyncRowMapper rowMapper;
    @Inject
    private ConfigSyncDigest digest;

    /**
     * 计算候选清单：勾选的入口对象 + 自动带出的依赖对象
     *
     * @param query 勾选的入口对象（为空表示全部对象都作为入口）
     * @return 候选清单（按依赖顺序排列）
     */
    public SyncCandidatesResult candidates(SyncCandidatesQuery query) {
        var snapshot = loadSnapshot();
        var closure = resolveClosure(snapshot, query == null ? List.of() : query.getEntries(), loadVersionRows(snapshot));
        var result = new SyncCandidatesResult();
        result.setWarnings(closure.warnings());
        var entryKeys = new LinkedHashSet<String>();
        if (query != null && query.getEntries() != null) {
            for (var entry : query.getEntries()) {
                if (entry.getKind() != null && entry.getId() != null) {
                    entryKeys.add(key(entry.getKind(), entry.getId()));
                }
            }
        }
        var allEntry = entryKeys.isEmpty();
        for (var kind : SyncObjectKind.values()) {
            //从属对象随父对象整体同步，不出现在候选清单里
            if (!kind.isSelectable()) {
                continue;
            }
            var ids = closure.selected().get(kind);
            if (ids == null || ids.isEmpty()) {
                continue;
            }
            for (var id : ids) {
                var row = snapshot.mainRows().get(kind).get(id);
                var dto = new SyncCandidateDTO();
                dto.setKind(kind);
                dto.setKindLabel(kind.getLabel());
                dto.setId(id);
                dto.setBusinessKey(rowMapper.businessKey(kind, row));
                dto.setName(displayName(kind, row));
                dto.setEntry(allEntry || entryKeys.contains(key(kind, id)));
                dto.setVersion(readVersion(row));
                result.getItems().add(dto);
            }
        }
        return result;
    }

    /**
     * 构建同步包
     *
     * @param manifest 包清单
     * @param entries  勾选的入口对象（为空表示全部对象）
     * @return 同步包（对象按依赖顺序排列，版本行走在所属主对象之后）
     */
    public SyncPackage build(SyncManifest manifest, List<SyncItemRef> entries) {
        var snapshot = loadSnapshot();
        var versionRows = loadVersionRows(snapshot);
        var closure = resolveClosure(snapshot, entries, versionRows);
        var pkg = new SyncPackage();
        pkg.setManifest(manifest);
        pkg.setConfigRefIds(closure.configRefIds());
        pkg.setOrgRefs(collectPackageOrgRefs(snapshot, versionRows, closure.selected()));
        int count = 0;
        for (var kind : SyncObjectKind.values()) {
            if (kind.isOwned()) {
                //从属对象（如模型字段）随父对象整体搬运：父对象被选中即装入其全部从属行；
                //父对象零从属行时也要给出 ownerIds，正式区据此清空目标侧多余行
                var ownerIds = closure.selected().get(kind.getOwner());
                if (ownerIds == null || ownerIds.isEmpty()) {
                    continue;
                }
                var childBundle = new SyncObjectBundle();
                childBundle.setKind(kind);
                childBundle.setRows(new ArrayList<>());
                childBundle.getOwnerIds().addAll(ownerIds);
                var byOwner = snapshot.childRows().getOrDefault(kind, Map.of());
                for (var ownerId : ownerIds) {
                    var childList = byOwner.get(ownerId);
                    if (childList != null) {
                        childBundle.getRows().addAll(childList);
                    }
                }
                pkg.getBundles().add(childBundle);
                continue;
            }
            var ids = closure.selected().get(kind);
            if (ids == null || ids.isEmpty()) {
                continue;
            }
            var bundle = new SyncObjectBundle();
            bundle.setKind(kind);
            bundle.setRows(new ArrayList<>());
            for (var id : ids) {
                bundle.getRows().add(snapshot.mainRows().get(kind).get(id));
                count++;
            }
            if (kind.hasVersions()) {
                var byForeignKey = versionRows.get(kind);
                var rows = new ArrayList<Map<String, Object>>();
                for (var id : ids) {
                    var versions = byForeignKey.get(id);
                    if (versions != null) {
                        rows.addAll(versions);
                    }
                }
                bundle.setVersionRows(rows);
            }
            pkg.getBundles().add(bundle);
        }
        pkg.setSourceInventory(buildInventory(snapshot, versionRows));
        manifest.setObjectCount(count);
        return pkg;
    }

    /**
     * 汇总包内工作流的组织引用清单，并校验这些引用在测试区自身是否可解析
     * <p>
     * 组织数据不在同步清单内，正式区只能按业务键在本地解析；测试区都解析不到的引用属于源头错误，
     * 记入 sourceProblems 由正式区预检阻断，避免把已经失效的工作流配置静默带到正式区。
     *
     * @param snapshot    源侧快照
     * @param versionRows 版本行索引
     * @param selected    闭包选中的对象集合
     * @return 组织引用清单（含源侧提示与源头错误）
     */
    private SyncOrgRefs collectPackageOrgRefs(Snapshot snapshot,
                                              Map<SyncObjectKind, Map<Long, List<Map<String, Object>>>> versionRows,
                                              Map<SyncObjectKind, Set<Long>> selected) {
        var refs = new SyncOrgRefs();
        var workflowIds = selected.get(SyncObjectKind.BIZ_WORKFLOW);
        if (workflowIds == null || workflowIds.isEmpty()) {
            return refs;
        }
        var workflows = snapshot.mainRows().get(SyncObjectKind.BIZ_WORKFLOW);
        var versions = versionRows.getOrDefault(SyncObjectKind.BIZ_WORKFLOW, Map.of());
        for (var workflowId : workflowIds) {
            var row = workflows.get(workflowId);
            if (row != null) {
                refs.merge(rowMapper.collectOrgRefs(row));
            }
            //历史版本回退后仍要能运行：版本行引用的组织数据同样是有效引用
            for (var versionRow : versions.getOrDefault(workflowId, List.of())) {
                refs.merge(rowMapper.collectOrgRefs(versionRow));
            }
        }
        checkSourceOrgRefs(refs);
        return refs;
    }

    /**
     * 校验组织引用在测试区侧的可用性，把解析不到的引用写入 sourceProblems
     *
     * @param refs 组织引用清单（就地追加源头错误）
     */
    private void checkSourceOrgRefs(SyncOrgRefs refs) {
        if (refs.isEmpty()) {
            return;
        }
        addMissingSourceRefs(refs, "角色编码", existingRoleCodes(refs.getRoleCodes()), refs.getRoleCodes());
        addMissingSourceRefs(refs, "岗位编码", existingPostCodes(refs.getPostCodes()), refs.getPostCodes());
        addMissingSourceRefs(refs, "部门编码", existingDeptCodes(refs.getDeptCodes()), refs.getDeptCodes());
        addMissingSourceRefs(refs, "人员账号", existingAccounts(refs.getAccounts()), upperAll(refs.getAccounts()));
    }

    /**
     * 角色编码在测试区实际存在的部分（分批查询）
     *
     * @param codes 待查询编码
     * @return 存在的编码集合
     */
    private Set<String> existingRoleCodes(Collection<String> codes) {
        return queryExistingCodes(codes, chunks -> db.queryable(SysRoleEntity.class)
                .where(role -> role.code().in(chunks))
                .selectColumn(role -> role.code()).toList());
    }

    /**
     * 岗位编码在测试区实际存在的部分
     *
     * @param codes 待查询编码
     * @return 存在的编码集合
     */
    private Set<String> existingPostCodes(Collection<String> codes) {
        return queryExistingCodes(codes, chunks -> db.queryable(SysPostEntity.class)
                .where(post -> post.code().in(chunks))
                .selectColumn(post -> post.code()).toList());
    }

    /**
     * 部门编码在测试区实际存在的部分
     *
     * @param codes 待查询编码
     * @return 存在的编码集合
     */
    private Set<String> existingDeptCodes(Collection<String> codes) {
        return queryExistingCodes(codes, chunks -> db.queryable(SysDeptEntity.class)
                .where(dept -> dept.code().in(chunks))
                .selectColumn(dept -> dept.code()).toList());
    }

    /**
     * 人员账号在测试区实际存在的部分（账号忽略大小写，统一按大写比对）
     *
     * @param accounts 待查询账号
     * @return 存在账号的大写形式集合
     */
    private Set<String> existingAccounts(Collection<String> accounts) {
        var found = new LinkedHashSet<String>();
        for (var chunk : ListUtils.splitList(new ArrayList<>(upperAll(accounts)), 500)) {
            db.queryable(SysUserEntity.class)
                    .where(user -> user.account().in(chunk))
                    .selectColumn(user -> user.account()).toList()
                    .forEach(account -> found.add(account == null ? "" : account.toUpperCase(Locale.ROOT)));
        }
        return found;
    }

    /**
     * 按业务键分批查询存在的编码集合
     *
     * @param codes  待查询编码
     * @param loader 单批查询函数
     * @return 存在的编码集合
     */
    private Set<String> queryExistingCodes(Collection<String> codes,
                                           Function<List<String>, List<String>> loader) {
        var found = new LinkedHashSet<String>();
        if (codes == null || codes.isEmpty()) {
            return found;
        }
        for (var chunk : ListUtils.splitList(new ArrayList<>(codes), 500)) {
            found.addAll(loader.apply(chunk));
        }
        return found;
    }

    /**
     * 把测试区不存在的引用写入源头错误清单
     *
     * @param refs    组织引用清单（就地追加）
     * @param label   引用类型名称
     * @param existing 测试区存在的业务键
     * @param expected 引用到的业务键
     */
    private static void addMissingSourceRefs(SyncOrgRefs refs, String label, Set<String> existing,
                                             Set<String> expected) {
        var missing = expected.stream().filter(code -> !existing.contains(code)).sorted().toList();
        if (!missing.isEmpty()) {
            refs.getSourceProblems().add("测试区不存在工作流引用的" + label + missing
                    + "，请先在测试区修正工作流配置或补录组织数据后重新生成同步包");
        }
    }

    /**
     * 账号集合统一大写（账号比对忽略大小写）
     *
     * @param accounts 账号集合
     * @return 大写账号集合
     */
    private static Set<String> upperAll(Collection<String> accounts) {
        var result = new LinkedHashSet<String>();
        for (var account : accounts) {
            if (account != null) {
                result.add(account.toUpperCase(Locale.ROOT));
            }
        }
        return result;
    }

    /**
     * 读取源侧全部同步对象快照
     *
     * @return 快照（主表行索引 + ID 索引 + 视图编码索引）
     */
    private Snapshot loadSnapshot() {
        var mainRows = new LinkedHashMap<SyncObjectKind, Map<Long, Map<String, Object>>>();
        var kindById = new LinkedHashMap<Long, SyncObjectKind>();
        var viewIdByCode = new LinkedHashMap<String, Long>();
        var dictIdByCode = new LinkedHashMap<String, Long>();
        var onlineCompIdByCode = new LinkedHashMap<String, Long>();
        for (var kind : SyncObjectKind.values()) {
            var rows = new TreeMap<Long, Map<String, Object>>();
            for (var entity : loadEntities(kind.getEntityClass())) {
                var row = rowMapper.toRow(entity);
                var id = rowMapper.longValue(row, "id");
                if (id == null) {
                    continue;
                }
                rows.put(id, row);
                //从属对象不参与引用解析：字段 ID 被引用时不应被当成独立同步对象
                if (kind.isSelectable()) {
                    kindById.putIfAbsent(id, kind);
                }
                if (kind == SyncObjectKind.BIZ_VIEW) {
                    var code = row.get("code");
                    if (code instanceof String str && StringUtils.isNotEmpty(str)) {
                        viewIdByCode.putIfAbsent(str, id);
                    }
                }
                if (kind == SyncObjectKind.DICT) {
                    var code = row.get("code");
                    if (code instanceof String str && StringUtils.isNotEmpty(str)) {
                        dictIdByCode.putIfAbsent(str, id);
                    }
                }
                if (kind == SyncObjectKind.ONLINE_COMP) {
                    var code = row.get("code");
                    if (code instanceof String str && StringUtils.isNotEmpty(str)) {
                        //同编码多 ID 时稳定取 ID 最小的一行（rows 已按 ID 升序）
                        onlineCompIdByCode.putIfAbsent(str, id);
                    }
                }
            }
            mainRows.put(kind, rows);
        }
        //从属行按所属父对象分组：父对象被选中时整体搬运，也可作为依赖引用推导的来源
        var childRows = new LinkedHashMap<SyncObjectKind, Map<Long, List<Map<String, Object>>>>();
        for (var kind : SyncObjectKind.values()) {
            if (!kind.isOwned()) {
                continue;
            }
            var groups = new LinkedHashMap<Long, List<Map<String, Object>>>();
            for (var row : mainRows.get(kind).values()) {
                var ownerId = rowMapper.longValue(row, kind.getOwnerForeignKey());
                if (ownerId == null) {
                    continue;
                }
                groups.computeIfAbsent(ownerId, k -> new ArrayList<>()).add(row);
            }
            childRows.put(kind, groups);
        }
        return new Snapshot(mainRows, childRows, kindById, viewIdByCode, dictIdByCode, onlineCompIdByCode);
    }

    /**
     * 加载版本表全部行并按外键分组（仅含版本管理的对象类型）
     *
     * @param snapshot 源侧快照
     * @return 对象类型 → 外键 → 版本行（按版本号升序）
     */
    private Map<SyncObjectKind, Map<Long, List<Map<String, Object>>>> loadVersionRows(Snapshot snapshot) {
        var result = new LinkedHashMap<SyncObjectKind, Map<Long, List<Map<String, Object>>>>();
        for (var kind : SyncObjectKind.values()) {
            if (!kind.hasVersions()) {
                continue;
            }
            var groups = new LinkedHashMap<Long, List<Map<String, Object>>>();
            for (var entity : loadEntities(kind.getVersionEntityClass())) {
                var row = rowMapper.toRow(entity);
                var foreignId = rowMapper.longValue(row, kind.getVersionForeignKey());
                if (foreignId == null || !snapshot.mainRows().get(kind).containsKey(foreignId)) {
                    continue;
                }
                groups.computeIfAbsent(foreignId, k -> new ArrayList<>()).add(row);
            }
            //版本号升序，正式区同表内顺序与源侧一致，依赖 ID 或版本号排序的读取不会失真
            groups.values().forEach(list -> list.sort(
                    Comparator.comparing(r -> {
                        var version = r.get("version");
                        return version instanceof Number number ? number.intValue() : 0;
                    })));
            result.put(kind, groups);
        }
        return result;
    }

    /**
     * 计算依赖闭包
     *
     * @param snapshot    源侧快照
     * @param entries     勾选的入口对象（为空表示全部对象）
     * @param versionRows 版本行索引（版本行内容同样会引用视图/字典等对象，必须纳入闭包）
     * @return 闭包结果（选中集合 + 配置引用 ID + 提示）
     */
    private Closure resolveClosure(Snapshot snapshot, List<SyncItemRef> entries,
                                   Map<SyncObjectKind, Map<Long, List<Map<String, Object>>>> versionRows) {
        var selected = new LinkedHashMap<SyncObjectKind, Set<Long>>();
        for (var kind : SyncObjectKind.values()) {
            selected.put(kind, new LinkedHashSet<>());
        }
        var warnings = new LinkedHashSet<String>();
        //源侧同编码多 ID：运行时按编码取首行，正式区可能出现同编码两条，先提示
        var onlineCodeIds = new LinkedHashMap<String, Long>();
        for (var entry : snapshot.mainRows().get(SyncObjectKind.ONLINE_COMP).entrySet()) {
            var code = codeOf(entry.getValue());
            if (code == null) {
                continue;
            }
            var previous = onlineCodeIds.putIfAbsent(code, entry.getKey());
            if (previous != null && !previous.equals(entry.getKey())) {
                warnings.add("测试区存在重复的在线组件编码[" + code + "]（ID " + previous + " 与 " + entry.getKey() + "）");
            }
        }
        var queue = new ArrayList<SyncItemRef>();
        if (entries == null || entries.isEmpty()) {
            for (var kind : SyncObjectKind.values()) {
                if (!kind.isSelectable()) {
                    continue;
                }
                for (var id : snapshot.mainRows().get(kind).keySet()) {
                    queue.add(ref(kind, id));
                }
            }
        } else {
            for (var entry : entries) {
                if (entry == null || entry.getKind() == null || entry.getId() == null) {
                    continue;
                }
                if (!entry.getKind().isSelectable()) {
                    warnings.add(entry.getKind().getLabel() + "随所属对象整体同步，不作为独立入口，已跳过");
                    continue;
                }
                if (!snapshot.mainRows().get(entry.getKind()).containsKey(entry.getId())) {
                    warnings.add("勾选的对象[" + entry.getKind().getLabel() + " " + entry.getId() + "]在测试区不存在，已跳过");
                    continue;
                }
                queue.add(entry);
            }
        }
        var configRefIds = new LinkedHashSet<Long>();
        for (int i = 0; i < queue.size(); i++) {
            var ref = queue.get(i);
            if (!selected.get(ref.getKind()).add(ref.getId())) {
                continue;
            }
            var row = snapshot.mainRows().get(ref.getKind()).get(ref.getId());
            scanReferences(snapshot, ref.getKind(), row, selected, configRefIds, queue, warnings);
            //版本行同样会被正式区原样落库并在回退后运行，其内容引用必须一并纳入闭包
            if (ref.getKind().hasVersions()) {
                var versions = versionRows.getOrDefault(ref.getKind(), Map.of()).getOrDefault(ref.getId(), List.of());
                for (var versionRow : versions) {
                    scanReferences(snapshot, ref.getKind(), versionRow, selected, configRefIds, queue, warnings);
                }
            }
            //从属对象随父对象整体同步：其引用同样纳入闭包（从属行本身不进入选中集合）
            for (var childKind : SyncObjectKind.values()) {
                if (!childKind.isOwned() || childKind.getOwner() != ref.getKind()) {
                    continue;
                }
                var childList = snapshot.childRows().get(childKind).get(ref.getId());
                if (childList == null) {
                    continue;
                }
                for (var childRow : childList) {
                    scanReferences(snapshot, childKind, childRow, selected, configRefIds, queue, warnings);
                }
            }
        }
        return new Closure(selected, configRefIds, new ArrayList<>(warnings));
    }

    /**
     * 扫描单行的依赖引用：类型化 ID 字段、内容 JSON 中的引用键、字典编码引用、在线组件编码引用与钉版本引用
     *
     * @param snapshot     源侧快照
     * @param kind         行所属对象类型
     * @param row          行快照
     * @param selected     已选中的对象集合（新依赖入队）
     * @param configRefIds 解析到同步对象的引用 ID
     * @param queue        待解析队列
     * @param warnings     提示信息
     */
    private void scanReferences(Snapshot snapshot, SyncObjectKind kind, Map<String, Object> row,
                                Map<SyncObjectKind, Set<Long>> selected, Set<Long> configRefIds,
                                List<SyncItemRef> queue, Set<String> warnings) {
        //类型化 ID 字段与内容 JSON 中的引用键
        for (var refId : rowMapper.collectRefIds(row)) {
            var refKind = snapshot.kindById().get(refId);
            if (refKind == null) {
                continue;
            }
            configRefIds.add(refId);
            if (!selected.get(refKind).contains(refId)) {
                queue.add(ref(refKind, refId));
            }
        }
        //钉版本引用（{code, version}）：按视图编码解析到视图对象；编码不存在时提示，不阻断。
        //在线组件的 meta/artifact 是任意 JSON，同样形状的节点不代表钉视图，误扫会把无关视图拖进包
        if (kind != SyncObjectKind.ONLINE_COMP) {
            for (var pinned : rowMapper.collectPinnedRefs(row)) {
                var code = String.valueOf(pinned.get(0));
                var viewId = snapshot.viewIdByCode().get(code);
                if (viewId == null) {
                    warnings.add(kind.getLabel() + " " + displayName(kind, row)
                            + " 钉住了视图[" + code + "]版本" + pinned.get(1) + "，测试区不存在该视图编码");
                    continue;
                }
                configRefIds.add(viewId);
                if (!selected.get(SyncObjectKind.BIZ_VIEW).contains(viewId)) {
                    queue.add(ref(SyncObjectKind.BIZ_VIEW, viewId));
                }
            }
        }
        //字典编码引用：页面配置等按编码引用字典，解析到源侧字典对象；
        //编码在源侧不存在时静默忽略，由预检的字典存在性校验兜底（正式区可能已有同编码字典）
        for (var code : rowMapper.collectDictCodes(row)) {
            var dictId = snapshot.dictIdByCode().get(code);
            if (dictId == null) {
                continue;
            }
            configRefIds.add(dictId);
            if (!selected.get(SyncObjectKind.DICT).contains(dictId)) {
                queue.add(ref(SyncObjectKind.DICT, dictId));
            }
        }
        //在线组件编码引用：页面/表单把组件类型写成 x-online-{code}，按编码解析到源侧组件对象；
        //源侧不存在时提示（正式区可能已有同编码组件，可用性由正式区预检兜底）
        for (var code : rowMapper.collectOnlineCompCodes(row)) {
            var compId = snapshot.onlineCompIdByCode().get(code);
            if (compId == null) {
                warnings.add(kind.getLabel() + " " + displayName(kind, row)
                        + " 引用了在线组件[" + code + "]，测试区不存在该组件编码");
                continue;
            }
            configRefIds.add(compId);
            if (!selected.get(SyncObjectKind.ONLINE_COMP).contains(compId)) {
                queue.add(ref(SyncObjectKind.ONLINE_COMP, compId));
            }
        }
    }

    /**
     * 生成源侧全量对象摘要清单：候选清单差异比对时发给正式区，与目标侧现状逐项对比。
     * <p>
     * 与 {@link #build} 的 sourceInventory 区别：这里带内容摘要（含版本行与从属行），
     * 只用于判定「有无差异」，不传输行内容；sourceInventory 只带对象 ID 与版本号，用于判定「目标多出」。
     *
     * @return 对象摘要清单（仅可独立选择的对象类型）
     */
    public List<SyncInventoryItem> inventory() {
        var snapshot = loadSnapshot();
        var versionRows = loadVersionRows(snapshot);
        var items = new ArrayList<SyncInventoryItem>();
        for (var kind : SyncObjectKind.values()) {
            if (!kind.isSelectable()) {
                continue;
            }
            var byForeignKey = kind.hasVersions()
                    ? versionRows.get(kind) : Map.<Long, List<Map<String, Object>>>of();
            var childKind = childKindOf(kind);
            var childrenByOwner = childKind == null
                    ? Map.<Long, List<Map<String, Object>>>of() : snapshot.childRows().get(childKind);
            for (var entry : snapshot.mainRows().get(kind).entrySet()) {
                var id = entry.getKey();
                var row = entry.getValue();
                var versions = byForeignKey.getOrDefault(id, List.of());
                var children = childrenByOwner.getOrDefault(id, List.of());
                var item = new SyncInventoryItem();
                item.setKind(kind);
                item.setId(id);
                item.setBusinessKey(rowMapper.businessKey(kind, row));
                item.setName(displayName(kind, row));
                item.setDigest(digest.objectDigest(kind, row, versions, children));
                for (var versionRow : versions) {
                    var version = versionRow.get("version");
                    if (version instanceof Number number) {
                        item.getVersions().add(SyncInventoryVersion.of(number.intValue(),
                                digest.versionDigest(versionRow)));
                    }
                }
                items.add(item);
            }
        }
        return items;
    }

    /**
     * 取某对象类型的从属对象类型（如数据模型 → 模型字段）
     *
     * @param owner 父对象类型
     * @return 从属对象类型，没有从属对象返回 null
     */
    private SyncObjectKind childKindOf(SyncObjectKind owner) {
        for (var kind : SyncObjectKind.values()) {
            if (kind.isOwned() && kind.getOwner() == owner) {
                return kind;
            }
        }
        return null;
    }

    /**
     * 生成源侧全量对象清单：正式区据此判定「目标存在而源侧不存在」的对象与版本行
     *
     * @param snapshot    源侧快照
     * @param versionRows 版本行索引
     * @return 全量对象清单（仅可独立选择的对象类型，从属对象随父对象对齐）
     */
    private List<SyncSourceObject> buildInventory(Snapshot snapshot,
                                                  Map<SyncObjectKind, Map<Long, List<Map<String, Object>>>> versionRows) {
        var inventory = new ArrayList<SyncSourceObject>();
        for (var kind : SyncObjectKind.values()) {
            if (!kind.isSelectable()) {
                continue;
            }
            var byForeignKey = kind.hasVersions() ? versionRows.get(kind) : null;
            for (var id : snapshot.mainRows().get(kind).keySet()) {
                var item = new SyncSourceObject();
                item.setKind(kind);
                item.setId(id);
                if (byForeignKey != null) {
                    for (var versionRow : byForeignKey.getOrDefault(id, List.of())) {
                        var version = versionRow.get("version");
                        if (version instanceof Number number) {
                            item.getVersions().add(number.intValue());
                        }
                    }
                }
                inventory.add(item);
            }
        }
        return inventory;
    }

    /**
     * 加载某类型的全部实体对象
     *
     * @param entityClass 实体类型
     * @return 实体对象列表
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<Object> loadEntities(Class<?> entityClass) {
        var queryable = db.queryable((Class) entityClass);
        return (List<Object>) queryable.toList();
    }

    /**
     * 展示名称：优先取对象的 name 属性，其次用业务键
     *
     * @param kind 对象类型
     * @param row  行快照
     * @return 展示名称
     */
    private String displayName(SyncObjectKind kind, Map<String, Object> row) {
        var name = row.get("name");
        if (name instanceof String str && StringUtils.isNotEmpty(str)) {
            return str;
        }
        return rowMapper.businessKey(kind, row);
    }

    /**
     * 读取行内的编码属性
     *
     * @param row 行快照
     * @return 编码，缺失返回 null
     */
    private String codeOf(Map<String, Object> row) {
        var code = row.get("code");
        return code instanceof String str && StringUtils.isNotEmpty(str) ? str : null;
    }

    /**
     * 读取对象的当前生效版本号（视图/工作流/页面/接口用 version，查询脚本用 currentVersion）
     *
     * @param row 行快照
     * @return 版本号，无版本管理返回 null
     */
    private Integer readVersion(Map<String, Object> row) {
        var version = row.get("version");
        if (version instanceof Number number) {
            return number.intValue();
        }
        var current = row.get("currentVersion");
        return current instanceof Number number ? number.intValue() : null;
    }

    /**
     * 构造对象引用
     *
     * @param kind 对象类型
     * @param id   对象 ID
     * @return 对象引用
     */
    private SyncItemRef ref(SyncObjectKind kind, Long id) {
        var ref = new SyncItemRef();
        ref.setKind(kind);
        ref.setId(id);
        return ref;
    }

    /**
     * 对象唯一键（类型 + ID）
     *
     * @param kind 对象类型
     * @param id   对象 ID
     * @return 唯一键字符串
     */
    private String key(SyncObjectKind kind, Long id) {
        return kind.name() + ":" + id;
    }

    /**
     * 源侧对象快照
     *
     * @param mainRows           对象类型 → ID → 主表行（ID 升序）
     * @param childRows          从属对象类型 → 父对象 ID → 从属行（ID 升序）
     * @param kindById           全局 ID → 对象类型（仅可独立选择的对象，从属对象不参与引用解析）
     * @param viewIdByCode       视图编码 → 视图 ID
     * @param dictIdByCode       字典编码 → 字典 ID
     * @param onlineCompIdByCode 在线组件编码 → 组件 ID
     */
    private record Snapshot(Map<SyncObjectKind, Map<Long, Map<String, Object>>> mainRows,
                            Map<SyncObjectKind, Map<Long, List<Map<String, Object>>>> childRows,
                            Map<Long, SyncObjectKind> kindById,
                            Map<String, Long> viewIdByCode,
                            Map<String, Long> dictIdByCode,
                            Map<String, Long> onlineCompIdByCode) {
    }

    /**
     * 依赖闭包结果
     *
     * @param selected     对象类型 → 选中的对象 ID
     * @param configRefIds 解析到同步对象的引用 ID（供正式区做依赖存在性校验）
     * @param warnings     提示信息
     */
    private record Closure(Map<SyncObjectKind, Set<Long>> selected,
                           Set<Long> configRefIds,
                           List<String> warnings) {
    }
}
