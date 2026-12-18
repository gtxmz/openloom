package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 目标侧版本行摘要：每个版本号一个内容哈希，可精确到「哪个版本不同」。
 */
@Data
public class SyncInventoryVersion {
    /**
     * 版本号
     */
    private Integer version;
    /**
     * 版本行内容摘要
     */
    private String digest;

    /**
     * 构造版本摘要
     *
     * @param version 版本号
     * @param digest  内容摘要
     * @return 版本摘要
     */
    public static SyncInventoryVersion of(Integer version, String digest) {
        var item = new SyncInventoryVersion();
        item.setVersion(version);
        item.setDigest(digest);
        return item;
    }
}
