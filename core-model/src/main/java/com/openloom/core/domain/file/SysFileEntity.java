package com.openloom.core.domain.file;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.file.proxy.SysFileEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_file", comment = "文件表")
@TableIndex(name = "file_path", fields = {"filePathId"}, comment = "（file_path_id 外键）：按文件路径检索文件")
@TableIndex(name = "idx_file_path_name", fields = {"filePathId", "fileName"}, comment = "按文件路径+文件名检索")
@TableIndex(name = "idx_file_expire_time", fields = {"expireTime"}, comment = "按自动删除时间扫描过期文件")
@EasyAlias("file")
@EntityFileProxy
public class SysFileEntity extends CompEntity implements ProxyEntityAvailable<SysFileEntity , SysFileEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, comment = "文件路径id")
    private Long filePathId;
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "文件名")
    private String fileName;
    /**
     * 自动删除时间：到期后由平台定时任务逻辑删除，为空表示永久保留。
     * <p>适用于导出、转储、临时生成等一次性命名的产物文件，避免长期占用磁盘。</p>
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "自动删除时间（空表示永久保留）")
    private LocalDateTime expireTime;
    /**
     * SVG 文件是否已完成内容消毒。
     * <p>仅对 {@code image/svg+xml} 类型有意义；非 SVG 文件此字段应为 null/false。</p>
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "SVG文件是否已完成内容消毒")
    private Boolean svgSanitized;
    /**
     * SVG 消毒器版本号：与 {@code FileContentType.SVG_SANITIZER_VERSION} 对应。
     * <p>仅 svgSanitized=true 时有意义；版本号低于当前消毒器版本（含历史数据为 null）视为旧版消毒结果，
     * inline 预览时会重新消毒，避免旧消毒器放行的可执行内容继续生效。</p>
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "SVG消毒器版本号")
    private Integer svgSanitizedVersion;
    /**
     * 文件来源：业务文件或系统内部文件（日志正文等），为空按业务文件处理。
     * <p>文件管理列表只展示业务文件，系统内部文件由所属模块自行清理。</p>
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "文件来源")
    private String source;
}
