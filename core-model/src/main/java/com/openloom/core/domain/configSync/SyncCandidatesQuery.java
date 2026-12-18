package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 候选清单计算入参：用户勾选的入口对象（为空表示全部对象都作为入口）。
 */
@Data
public class SyncCandidatesQuery {
    /**
     * 勾选的入口对象
     */
    private List<SyncItemRef> entries = new ArrayList<>();
}
