package com.openloom.core.kernel.base;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.Version;
import com.easy.query.core.basic.extension.version.VersionLongStrategy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 带版本号的基本实体
 */
@EqualsAndHashCode(callSuper = true)
@Data
public abstract class VerEntity extends Entity {
    /**
     * 乐观锁版本号，保证在高并发下数据一致性更新
     * 通过表达式更新需要添加withVersion，对查询出来的实体进行字段更新然后再更新实体则不需要调用
     * <a href="http://www.easy-query.com/easy-query-doc/adv/version.html">文档链接</a>
     */
    @Column(comment = "版本号")
    @Version(strategy = VersionLongStrategy.class)
    @TableColumn(kind = DynamicColumnKind.ID)
    protected Long version;
}
