package com.openloom.core.controller.schema;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.schema.SchemaExecuteDTO;
import com.openloom.core.service.schema.ISchemaSyncService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;

/**
 * 平台表结构差异扫描与确认执行接口
 */
@Controller
@Mapping("/schemaSync")
@Valid
@XSlf4j
@Post
public class SchemaSyncController {
    @Inject
    private ISchemaSyncService schemaSyncService;

    /**
     * 扫描全部受管平台表的结构差异（只读）
     *
     * @return 按数据源分组的差异清单与汇总
     */
    @Mapping("/scan")
    @AuthPerm(Perms.SCHEMA_SYNC_SCAN)
    public Object scan() {
        return schemaSyncService.scan();
    }

    /**
     * 低代码数据模型清单与同步状态（只读，供页面跳转数据模型设计页）
     *
     * @return 模型清单
     */
    @Mapping("/bizModels")
    @AuthPerm(Perms.SCHEMA_SYNC_SCAN)
    public Object bizModels() {
        return schemaSyncService.bizModels();
    }

    /**
     * 执行选中差异项的 DDL（破坏性项需 confirmDestructive=true）
     *
     * @param dto 数据源、表名、勾选项 key 与破坏性确认标记
     * @return 逐条执行结果
     */
    @Mapping("/execute")
    @AuthPerm(Perms.SCHEMA_SYNC_EXECUTE)
    @Log(module = "表结构同步", businessType = BusinessType.UPDATE)
    public Object execute(SchemaExecuteDTO dto) {
        return schemaSyncService.execute(dto);
    }
}
