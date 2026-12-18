package com.openloom.common.jsonpath.segment;

import lombok.Getter;
import lombok.Setter;

/**
 * 路径段基类：记录前驱段是否为后代段，以及原始文本。
 *
 */
public abstract class AbstractSegment implements Segment {
    /**
     * -- GETTER --
     *  前驱段是否为后代段（`..`）。
     */
    @Getter
    private boolean descendant;
    @Setter
    private String originalText;

    public void before(Segment segment) {
        descendant = segment instanceof DescendantSegment;
    }

    @Override
    public String getOriginalText() {
        return originalText;
    }
}