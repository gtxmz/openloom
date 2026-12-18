package com.openloom.core.domain.onlineComp;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.onlineComp.proxy.SysOnlineCompEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 在线组件表
 * <p>
 * 平台级角色在设计器中在线编写 Vue SFC，保存时由前端编译并将产物一并入库；
 * 页面运行时只读取已发布产物，不执行编译。
 *
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_online_comp", comment = "在线组件")
@TableIndex(name = "idx_online_comp_code", fields = {"code"}, comment = "按组件编码检索")
@TableIndex(name = "idx_online_comp_status", fields = {"status"}, comment = "按发布状态筛选")
@TableIndex(name = "idx_online_comp_platform", fields = {"platform"}, comment = "按适用平台筛选")
@EasyAlias("oc")
@EntityFileProxy
public class SysOnlineCompEntity extends Entity implements ProxyEntityAvailable<SysOnlineCompEntity, SysOnlineCompEntityProxy> {
    /**
     * 组件编码，页面设计器中的类型为 x-online-{code}
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "组件编码")
    private String code;
    /**
     * 组件名称（设计器物料显示名）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "组件名称")
    private String name;
    /**
     * 组件图标
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "组件图标")
    private String icon;
    /**
     * 物料分组名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "物料分组名称")
    private String groupName;
    /**
     * 组件说明
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "组件说明")
    private String description;
    /**
     * 组件元数据 JSON（props、events、methods、slots、isContainer、defaultSchema）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "组件元数据 JSON")
    private String meta;
    /**
     * PC 端 SFC 源码
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "PC 端 SFC 源码")
    private String sourcePc;
    /**
     * 移动端 SFC 源码
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "移动端 SFC 源码")
    private String sourceMobile;
    /**
     * PC 端草稿编译产物 JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "PC 端草稿编译产物 JSON")
    private String artifactPc;
    /**
     * 移动端草稿编译产物 JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "移动端草稿编译产物 JSON")
    private String artifactMobile;
    /**
     * PC 端已发布编译产物 JSON（发布时冻结）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "PC 端已发布编译产物 JSON")
    private String publishedArtifactPc;
    /**
     * 移动端已发布编译产物 JSON（发布时冻结）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "移动端已发布编译产物 JSON")
    private String publishedArtifactMobile;
    /**
     * 发布状态
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "发布状态")
    private OnlineCompStatus status;
    /**
     * 当前发布版本号（0=从未发布）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "当前发布版本号（0=从未发布）")
    private Integer version;
    /**
     * 草稿产物哈希（后端按产物内容计算，用于完整性校验）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "草稿产物哈希")
    private String artifactHash;
    /**
     * 已发布产物哈希
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "已发布产物哈希")
    private String publishedArtifactHash;
    /**
     * 编译产物对应的编译器版本
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "编译产物对应的编译器版本")
    private String compilerVersion;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    /**
     * 排序
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序")
    private Integer sort;
    /**
     * 草稿元数据 JSON（未发布）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "草稿元数据 JSON")
    private String draftMeta;
    /**
     * PC 端草稿 SFC 源码（未发布）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "PC 端草稿 SFC 源码")
    private String draftSourcePc;
    /**
     * 移动端草稿 SFC 源码（未发布）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "移动端草稿 SFC 源码")
    private String draftSourceMobile;
    /**
     * 草稿保存时间（非空即存在未发布草稿）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "草稿保存时间")
    private LocalDateTime draftUpdateTime;
    /**
     * 历史最大版本号（删除历史版本后取号不回退）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "历史最大版本号")
    private Integer maxVersion;
    /**
     * 生效产物对应的编译器版本
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "生效产物对应的编译器版本")
    private String publishedCompilerVersion;
    /**
     * 派生平台：pc / mobile / all（真源为元数据，发布时计算）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "派生平台：pc/mobile/all")
    private String platform;
}
