package com.openloom.core.domain.flow;

import lombok.Data;

import java.util.List;

/**
 * 「由上一节点指定人员」待指定节点（探测出参：提交前弹窗由操作人选择处理人）
 */
@Data
public class FlowPrevAssigneeDTO {
    /**
     * 人工节点ID（弹窗选择结果以该ID为键随提交携带）
     */
    private String nodeId;
    /**
     * 节点名称（弹窗展示）
     */
    private String nodeName;
    /**
     * 是否允许指定多人（节点「允许指定多人」开关；false/null 时弹窗限选1人）
     */
    private Boolean allowMultiple;
    /**
     * 人员范围（节点配置的角色/岗位/部门范围；null 表示不限制，弹窗不过滤）。
     * 工作流定义中存的是业务编码，此处由引擎按当前环境解析为组织ID后下发，供选人弹窗过滤
     */
    private Scope scope;
    /**
     * 是否向选人用户展示人员范围明细（节点开关）：true=列出具体角色/岗位/部门名称，
     * false/null=只提示存在人员范围、不列明细。范围提示本身恒展示，过滤照旧强制执行
     */
    private Boolean prevScopeTip;
    /**
     * 人员范围明细-角色名称（仅开关开启时填充，按范围配置顺序，已失效ID跳过；null/空=无明细）
     */
    private List<String> scopeRoleNames;
    /**
     * 人员范围明细-岗位名称（同上）
     */
    private List<String> scopePostNames;
    /**
     * 人员范围明细-部门名称（同上）
     */
    private List<String> scopeDeptNames;

    /**
     * 人员范围（已按当前环境解析为组织ID；维度内多选任一命中，多维度取交集，空维度不约束）
     */
    @Data
    public static class Scope {
        /**
         * 角色ID列表（由节点配置的角色编码解析）
         */
        private List<String> roleIds;
        /**
         * 岗位ID列表（含下级岗位，由岗位编码解析）
         */
        private List<String> postIds;
        /**
         * 部门ID列表（含下级部门，由部门编码解析）
         */
        private List<String> deptIds;
    }
}
