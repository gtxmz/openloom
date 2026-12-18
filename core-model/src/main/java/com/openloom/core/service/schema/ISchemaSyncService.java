package com.openloom.core.service.schema;

import com.openloom.core.domain.schema.SchemaBizModelDiffDTO;
import com.openloom.core.domain.schema.SchemaExecuteDTO;
import com.openloom.core.domain.schema.SchemaExecuteResultDTO;
import com.openloom.core.domain.schema.SchemaScanResultDTO;

import java.util.List;

/**
 * 平台表结构差异扫描与确认执行服务
 * <p>扫描范围与启动同步同源：主库 {@link com.openloom.core.kernel.dynamicTable.TableSyncProvider} 声明的全部实体表 +
 * 日志库 8 张日志表；低代码业务表只提供清单与同步状态，执行入口在数据模型设计页</p>
 */
public interface ISchemaSyncService {

    /**
     * 扫描全部受管平台表的结构差异（只读，不执行任何 DDL）
     *
     * @return 按数据源分组的扫描结果与汇总统计
     */
    SchemaScanResultDTO scan();

    /**
     * 低代码数据模型清单与表结构同步状态（只读，供页面展示与跳转）
     *
     * @return 模型清单
     */
    List<SchemaBizModelDiffDTO> bizModels();

    /**
     * 执行选中差异项的 DDL
     * <p>后端重新扫描后按 key 匹配，只执行本次扫描仍存在的差异；失败即停，逐条回传结果</p>
     *
     * @param dto 数据源、表名、勾选项 key 与破坏性确认标记
     * @return 执行结果
     */
    SchemaExecuteResultDTO execute(SchemaExecuteDTO dto);
}
