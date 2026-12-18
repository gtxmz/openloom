package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 候选清单计算结果：勾选的入口对象 + 自动带出的依赖对象，按依赖顺序排列。
 */
@Data
public class SyncCandidatesResult {
    /**
     * 候选对象（入口对象 checked=true，依赖对象 checked=true 且 entry=false）
     */
    private List<SyncCandidateDTO> items = new ArrayList<>();
    /**
     * 提示信息（如引用了非同步范围的对象、源侧存在悬空引用等）
     */
    private List<String> warnings = new ArrayList<>();
}
