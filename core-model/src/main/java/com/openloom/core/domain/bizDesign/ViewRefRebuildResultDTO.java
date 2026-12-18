package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 视图引用反向表全量重建的执行结果（管理员手动触发时回显）
 */
@Data
public class ViewRefRebuildResultDTO {
    /**
     * 扫描到的视图总数（含重建失败的）
     */
    private Integer viewCount;
    /**
     * 写入的信号行总数
     */
    private Integer refCount;
    /**
     * 耗时（毫秒）
     */
    private Long elapsedMs;
    /**
     * 重建失败的视图（「视图ID[名称]：原因」），单个视图失败不中断整体重建
     */
    private List<String> failed = new ArrayList<>();
    /**
     * 重建中断时是否已把反向表整体清空
     * <p>半空的反向表比空表更危险：启动补齐只认「整表为空」，半空态永不自愈，漏报会让管理员误删在用字段。
     * 中断即回退到空表态，下次启动或手动重建即可完整重来</p>
     */
    private boolean cleared;
    /**
     * 新旧实现的引用查询差异清单（仅 compare=true 时填充）
     * <p>反向表替换全表扫 JSON 是数据破坏级改动：漏报会让管理员误判字段无人使用并删除它。
     * 因此保留旧实现做一次逐模型比对，差异为空才算等价，非空则必须逐条查明原因</p>
     */
    private List<String> diffs = new ArrayList<>();
}
