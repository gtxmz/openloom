package com.openloom.core.domain.file;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.file.proxy.SysFilePathEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_file_path", comment = "文件路径关联表")
@TableIndex(name = "idx_file_path_hash_size", fields = {"hash", "size"}, comment = "上传秒传热路径")
@EasyAlias("filePath")
@EntityFileProxy
public class SysFilePathEntity extends Entity implements ProxyEntityAvailable<SysFilePathEntity, SysFilePathEntityProxy> {
    /**
     * 文件路径（新记录为存储 key，如 file/2026/12/14/xxx；历史记录为绝对路径）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "文件路径（新记录为存储key，历史记录为绝对路径）")
    private String path;
    /**
     * 存储类型（shared/s3；历史记录为 local-abs，只读兼容）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "存储类型（shared/s3；历史记录为 local-abs）")
    private String storageType;
    /**
     * 文件大小（字节）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "文件大小（字节）")
    private Long size;
    /**
     * 文件哈希值（md5）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "文件哈希值（md5）")
    private String hash;
    /**
     * 文件在磁盘中是否已删除
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "文件在磁盘中是否已删除")
    private Boolean fileDeleted;
}
