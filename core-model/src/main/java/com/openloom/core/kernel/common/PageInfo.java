package com.openloom.core.kernel.common;

import lombok.Data;
import com.openloom.common.annotation.JsonField;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 通用分页参数。
 * <p>每页行数设有硬上限 {@link #MAX_PAGE_SIZE}：分页接口不是导出接口，单次请求拉取整表会一次性
 * 构造同规模结果集（含读时计算、解密、关联预取），可耗尽堆内存并拖慢共享连接池。
 * 需要大批量数据的场景走导出任务（BizExportTaskService），不要放宽分页上限。</p>
 */
@Data
public class PageInfo {
    /**
     * 每页行数硬上限：所有走分页的列表接口统一上限，service 层再做一次裁剪兜底
     */
    public static final int MAX_PAGE_SIZE = 500;

    @NotNull(message = "页码不能为空")
    @JsonField(encode = false)
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    @Max(value = MAX_PAGE_SIZE, message = "每页行数不能超过" + MAX_PAGE_SIZE)
    @JsonField(encode = false)
    private Integer pageSize;

    /**
     * 裁剪每页行数：pageSize = min(max(1, pageSize), {@link #MAX_PAGE_SIZE})。
     * <p>用于未经 {@code @Validated} 校验的入口（动态表分页、日志/通知/文件列表）做二次兜底；
     * 传 null 时按 1 处理，防止直接进入 limit 造成空指针或全表拉取。</p>
     *
     * @param pageSize 原始每页行数（可空）
     * @return 落在 [1, {@link #MAX_PAGE_SIZE}] 区间内的每页行数
     */
    public static int clampPageSize(Integer pageSize) {
        if (pageSize == null) {
            return 1;
        }
        return Math.min(Math.max(1, pageSize), MAX_PAGE_SIZE);
    }

    /**
     * 裁剪页码：pageNum = max(1, pageNum)
     *
     * @param pageNum 原始页码（可空）
     * @return 从 1 开始的页码
     */
    public static int clampPageNum(Integer pageNum) {
        if (pageNum == null) {
            return 1;
        }
        return Math.max(1, pageNum);
    }
}
