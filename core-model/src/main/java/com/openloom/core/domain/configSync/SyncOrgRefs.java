package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 同步包内的组织引用清单（只记录不搬运）。
 * <p>
 * 工作流内容按环境无关的业务键引用组织数据（角色/岗位/部门用编码，人员用账号），
 * 而角色、岗位、部门、人员由各环境独立维护、不在同步清单内。正式区据此清单判定：
 * 包内引用能否在本环境的组织数据中解析，解析不到时按引用用途区分阻断与提示。
 */
@Data
public class SyncOrgRefs {
    /**
     * 全部引用的角色编码
     */
    private Set<String> roleCodes = new LinkedHashSet<>();
    /**
     * 全部引用的岗位编码
     */
    private Set<String> postCodes = new LinkedHashSet<>();
    /**
     * 全部引用的部门编码
     */
    private Set<String> deptCodes = new LinkedHashSet<>();
    /**
     * 全部引用的人员账号（比较时忽略大小写）
     */
    private Set<String> accounts = new LinkedHashSet<>();
    /**
     * 字段权限角色条件引用的角色编码：解析不到会让规则静默不命中（可能放权），正式区阻断
     */
    private Set<String> fieldPermRoleCodes = new LinkedHashSet<>();
    /**
     * 子流程固定发起人账号：解析不到会导致子流程无法启动，正式区阻断
     */
    private Set<String> initiatorAccounts = new LinkedHashSet<>();
    /**
     * 人工节点自定义审批人（节点标签 → 四组业务键）：正式区展开后零人时阻断
     */
    private Map<String, NodeAssignees> manualAssignees = new LinkedHashMap<>();
    /**
     * 抄送节点自定义接收人（节点标签 → 四组业务键）：正式区解析不到时仅提示
     */
    private Map<String, NodeAssignees> ccRecipients = new LinkedHashMap<>();
    /**
     * 「上一节点指定人员」范围（节点标签 → 三组业务键）：正式区解析不到时仅提示
     * （越界过滤按失败关闭处理，范围收紧不会放松校验）
     */
    private Map<String, NodeAssignees> prevScopes = new LinkedHashMap<>();
    /**
     * 源侧即可判定的提示（人工/抄送节点四组全空等），正式区原样展示
     */
    private List<String> warnings = new ArrayList<>();
    /**
     * 源侧（测试区）就解析不到的引用：源头错误，正式区阻断并提示先修正测试区配置
     */
    private List<String> sourceProblems = new ArrayList<>();

    /**
     * 是否没有任何组织引用
     *
     * @return true=无组织引用（无需预检）
     */
    public boolean isEmpty() {
        return roleCodes.isEmpty() && postCodes.isEmpty() && deptCodes.isEmpty() && accounts.isEmpty();
    }

    /**
     * 合并另一份引用清单（就地追加，用于汇总整包的组织引用）
     *
     * @param other 另一份引用清单（可为null）
     */
    public void merge(SyncOrgRefs other) {
        if (other == null) {
            return;
        }
        roleCodes.addAll(other.getRoleCodes());
        postCodes.addAll(other.getPostCodes());
        deptCodes.addAll(other.getDeptCodes());
        accounts.addAll(other.getAccounts());
        fieldPermRoleCodes.addAll(other.getFieldPermRoleCodes());
        initiatorAccounts.addAll(other.getInitiatorAccounts());
        mergeNodes(manualAssignees, other.getManualAssignees());
        mergeNodes(ccRecipients, other.getCcRecipients());
        mergeNodes(prevScopes, other.getPrevScopes());
        warnings.addAll(other.getWarnings());
        sourceProblems.addAll(other.getSourceProblems());
    }

    /**
     * 合并节点级引用（同节点标签累加，不同标签追加）
     *
     * @param target 目标索引
     * @param source 来源索引
     */
    private static void mergeNodes(Map<String, NodeAssignees> target, Map<String, NodeAssignees> source) {
        if (source == null) {
            return;
        }
        source.forEach((label, refs) -> {
            if (refs == null) {
                return;
            }
            target.computeIfAbsent(label, key -> new NodeAssignees()).addAll(refs);
        });
    }

    /**
     * 四组组织业务键（人工/抄送节点的自定义成员、上一节点指定人员范围共用；范围只用前三组）
     */
    @Data
    public static class NodeAssignees {
        /**
         * 角色编码
         */
        private Set<String> roleCodes = new LinkedHashSet<>();
        /**
         * 岗位编码
         */
        private Set<String> postCodes = new LinkedHashSet<>();
        /**
         * 部门编码
         */
        private Set<String> deptCodes = new LinkedHashSet<>();
        /**
         * 人员账号
         */
        private Set<String> accounts = new LinkedHashSet<>();

        /**
         * 是否配置了任何业务键
         *
         * @return true=至少一组非空
         */
        public boolean hasAny() {
            return !roleCodes.isEmpty() || !postCodes.isEmpty() || !deptCodes.isEmpty() || !accounts.isEmpty();
        }

        /**
         * 合并另一份四组业务键（就地追加）
         *
         * @param other 另一份业务键（可为null）
         */
        public void addAll(NodeAssignees other) {
            if (other == null) {
                return;
            }
            roleCodes.addAll(other.getRoleCodes());
            postCodes.addAll(other.getPostCodes());
            deptCodes.addAll(other.getDeptCodes());
            accounts.addAll(other.getAccounts());
        }
    }
}
