package com.openloom.core.domain.flow.definition;

import com.openloom.common.utils.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 引用信号收集器：统一空值过滤与节点名定位，各节点实现只声明「哪种来源的哪个值」
 */
public final class FlowRefCollector {
    private final String location;
    private final List<FlowRefScanner.RefHit> hits = new ArrayList<>();

    public FlowRefCollector(FlowNode node) {
        this.location = FlowRefScanner.nodeLocation(node);
    }

    public FlowRefCollector add(FlowRefScanner.RefSource source, String value) {
        if (StringUtils.isNotEmpty(value)) {
            hits.add(new FlowRefScanner.RefHit(source, value, location));
        }
        return this;
    }

    public FlowRefCollector addAll(FlowRefScanner.RefSource source, List<String> values) {
        if (values != null) {
            values.forEach(value -> add(source, value));
        }
        return this;
    }

    public List<FlowRefScanner.RefHit> build() {
        return List.copyOf(hits);
    }
}
