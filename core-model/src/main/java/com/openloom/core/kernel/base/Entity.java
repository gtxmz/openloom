package com.openloom.core.kernel.base;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.LogicDelete;
import com.easy.query.core.annotation.UpdateIgnore;
import com.easy.query.core.basic.extension.logicdel.LogicDeleteStrategyEnum;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import com.openloom.common.annotation.JsonField;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@FieldNameConstants
public abstract class Entity implements Serializable {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收会丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    @Column(primaryKey = true)
    @UpdateIgnore
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    protected Long id;

    @UpdateIgnore
    @JsonField(encode = false)
    @Column(comment = "创建时间", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    protected LocalDateTime createTime;

    @UpdateIgnore
    @JsonField(encode = false)
    @Column(comment = "创建人")
    @TableColumn(kind = DynamicColumnKind.ID)
    protected Long createBy;
    /**
     * 创建人IP
     */
    @UpdateIgnore
    @JsonField(encode = false)
    @Column(comment = "创建人IP")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    protected String createIp;
    /**
     * 修改时间
     */
    @JsonField(encode = false)
    @Column(comment = "更新时间")
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    protected LocalDateTime updateTime;
    /**
     * 修改人，对应用户表的id
     */
    @JsonField(encode = false)
    @Column(comment = "更新人")
    @TableColumn(kind = DynamicColumnKind.ID)
    protected Long updateBy;
    /**
     * 修改人IP
     */
    @JsonField(encode = false)
    @Column(comment = "更新人IP")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    protected String updateIp;
    /**
     * 表示逻辑删除，调用的时候还是delete，框架自动转成update去更新，查询的时候也会自动过滤该字段
     * 注解中用CUSTOM而不是BOOLEAN是因为用默认的逻辑删除不会去更新updateBy、updateTime、updateIp字段
     * 所以写了自定义类去处理该问题
     */
    @LogicDelete(strategy = LogicDeleteStrategyEnum.CUSTOM, strategyName = "EasyQueryLogicDeleteStrategy")
    @JsonField(encode = false)
    @Column(comment = "是否已删除", nullable = false)
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    protected Boolean deleted;
}
