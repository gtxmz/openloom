package com.openloom.core.domain.bizData;

import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldDTO;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 业务发起表单（业务入口的新增/编辑表单来源）
 */
@Data
public class BizStartFormDTO {
    /**
     * 表单来源：view=工作流节点视图 / auto=按模型字段自动生成
     */
    private String source;
    /**
     * 视图编码（source=view）
     */
    private String code;
    /**
     * 视图版本号（source=view，空表示最新版本）
     */
    private Integer version;
    /**
     * 视图ID（source=view 且历史数据节点属性只存了视图ID字符串时返回）
     */
    private Long viewId;
    /**
     * 合并后的视图结构（source=view，由 Controller 填充）
     */
    private Map<String, Object> schema;
    /**
     * 主表模型字段（始终返回；auto 来源用于生成表单，view 来源供列表列/搜索渲染）
     */
    private List<SysBizDataModelFieldDTO> fields;
    /**
     * 子表模型key列表（子表物理表名；动态行等子表组件的数据按此key随主表数据提交）
     */
    private List<String> subModelKeys;
    /**
     * 引用属性字段（OBJECT other_module 引用模型的非 OBJECT 非 hidden 字段的合成键条目，fieldKey 形如
     * {@code 处理字段$姓名字段}）：仅供业务列表的列配置展示，绝不混进 fields——fields 进前端提交白名单，
     * 合成键是运行态回填的只读值，随载荷提交会被写入路径定向拒绝
     */
    private List<SysBizDataModelFieldDTO> refAttrFields;
    /**
     * 业务是否启用（false=已停用，前端列表据此置灰新增入口）
     */
    private Boolean businessEnable;
    /**
     * 业务名称（新增页标题变量 {businessName} 的取值；业务不存在时为 null）
     */
    private String businessName;
    /**
     * 主表数据模型ID（业务列表等运行态物料按业务分页加载数据用，业务无主表模型时为null）
     */
    private Long modelId;
    /**
     * 发起人字段权限（流程开始节点配置，取自已发布版本定义；null=未启用，保持全部字段可编辑）
     */
    private FlowNodeProps.FieldPerm fieldPerm;
    /**
     * 当前登录用户的角色编码集合：前端按规则 when 里的角色条件实时求值（顺序覆盖）；
     * 空/NULL=无角色上下文，含角色条件的规则不命中
     */
    private List<String> fieldPermRoleCodes;
    /**
     * 角色编码→角色名称（仅「字段权限说明」展示用，不参与求值）
     */
    private Map<String, String> fieldPermRoleNames;
    /**
     * 现有数据行（流程编辑场景携带数据ID时返回，形态同详情：物理列名→值 + 子表行 + 引用属性回填）
     */
    private Map<String, Object> data;
    /**
     * 数据行乐观锁版本号（流程编辑场景随 data 返回，提交时原样带回作 CAS 基线；模型无版本列时为空）
     */
    private Long dataVersion;
    /**
     * 主表模型存储类型：LOCAL 平台库（默认，空视为LOCAL）/ EXTERNAL 外部只读数据源；
     * 前端据此隐藏新增/编辑入口并按只读区块渲染
     */
    private String storageType;
}
