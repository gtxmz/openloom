package com.openloom.core.query;

import com.easy.query.core.api.pagination.EasyPageResult;

import java.util.List;
import java.util.Map;

/**
 * 统一读服务分页结果：在 easy-query 的 {@link EasyPageResult} 契约（total/data）之上，
 * 附带总数语义、能力声明与告警，前端据此决定分页/导出入口显隐与「约/—」展示。
 *
 * <p>只增字段不改 total/data，存量调用方按原有键读取不受影响。</p>
 */
public class BizPageResult implements EasyPageResult<Map<String, Object>> {
    /**
     * 总行数（totalMode=UNKNOWN 时为已知下界，前端不得当精确值展示）
     */
    private final long total;
    /**
     * 当前页数据行
     */
    private final List<Map<String, Object>> data;
    /**
     * 总数语义：EXACT/ESTIMATED/UNKNOWN
     */
    private final String totalMode;
    /**
     * 取数告警（列裁剪、声明不符等），无告警时为空列表
     */
    private final List<String> warnings;
    /**
     * 当前方案声明的能力（filter/sort/exactTotal/export/keyword）
     */
    private final List<String> capabilities;

    /**
     * 构造分页结果
     *
     * @param total        总行数
     * @param data         当前页数据行
     * @param totalMode    总数语义
     * @param warnings     取数告警
     * @param capabilities 方案能力声明
     */
    public BizPageResult(long total, List<Map<String, Object>> data, String totalMode,
                         List<String> warnings, List<String> capabilities) {
        this.total = total;
        this.data = data == null ? List.of() : data;
        this.totalMode = totalMode;
        this.warnings = warnings == null ? List.of() : warnings;
        this.capabilities = capabilities == null ? List.of() : capabilities;
    }

    /**
     * 由执行结果直接组装分页结果
     *
     * @param result       查询脚本执行结果
     * @param capabilities 方案能力声明
     */
    public BizPageResult(QueryScriptResult result, List<String> capabilities) {
        this(result.getTotal(), result.getRows(), result.getTotalMode(), result.getWarnings(), capabilities);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public long getTotal() {
        return total;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<Map<String, Object>> getData() {
        return data;
    }

    /**
     * 获取总数语义
     *
     * @return EXACT/ESTIMATED/UNKNOWN
     */
    public String getTotalMode() {
        return totalMode;
    }

    /**
     * 获取取数告警
     *
     * @return 告警列表
     */
    public List<String> getWarnings() {
        return warnings;
    }

    /**
     * 获取方案能力声明
     *
     * @return 能力列表
     */
    public List<String> getCapabilities() {
        return capabilities;
    }
}
