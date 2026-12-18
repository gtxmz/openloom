package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 候选清单差异结果：源侧全量对象的逐项差异 + 正式区多出对象清单。
 */
@Data
public class SyncCandidateDiffResult {
    /**
     * 源侧全量对象的差异状态（按依赖顺序排列）
     */
    private List<SyncCandidateDiffDTO> items = new ArrayList<>();
    /**
     * 提示信息（不阻断）
     */
    private List<String> warnings = new ArrayList<>();
    /**
     * 正式区多出、同步时将删除的对象
     */
    private List<SyncExtraObject> extraItems = new ArrayList<>();
}
