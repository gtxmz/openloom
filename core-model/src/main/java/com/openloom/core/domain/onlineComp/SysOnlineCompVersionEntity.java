package com.openloom.core.domain.onlineComp;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.onlineComp.proxy.SysOnlineCompVersionEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 在线组件版本表
 * <p>每次发布冻结一份「元数据 + 双端源码 + 双端产物」，恢复版本时直接回切产物，不依赖重新编译。</p>
 *
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_online_comp_version", comment = "在线组件版本表")
@TableIndex(name = "uk_ocv_comp_version", fields = {"compId", "version"}, unique = true, comment = "同组件下版本号唯一")
@TableIndex(name = "idx_ocv_comp", fields = {"compId"}, comment = "按在线组件检索版本历史")
@EasyAlias("ocv")
@EntityFileProxy
@FieldNameConstants
public class SysOnlineCompVersionEntity extends Entity implements ProxyEntityAvailable<SysOnlineCompVersionEntity, SysOnlineCompVersionEntityProxy> {
    /**
     * 所属在线组件ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属在线组件ID")
    private Long compId;
    /**
     * 版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号")
    private Integer version;
    /**
     * 该版本的元数据 JSON 快照
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本的元数据 JSON 快照")
    private String meta;
    /**
     * 该版本的 PC 端 SFC 源码
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本的 PC 端 SFC 源码")
    private String sourcePc;
    /**
     * 该版本的移动端 SFC 源码
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本的移动端 SFC 源码")
    private String sourceMobile;
    /**
     * 该版本的 PC 端编译产物 JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本的 PC 端编译产物 JSON")
    private String artifactPc;
    /**
     * 该版本的移动端编译产物 JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本的移动端编译产物 JSON")
    private String artifactMobile;
    /**
     * 该版本的双端产物合并哈希
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "该版本的双端产物合并哈希")
    private String artifactHash;
    /**
     * 该版本产物对应的编译器版本
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "该版本产物对应的编译器版本")
    private String compilerVersion;
}
