package com.openloom.core.domain.event;

import com.openloom.core.domain.security.TokenInfo;
import com.openloom.core.kernel.security.UserInfo;
import org.jspecify.annotations.Nullable;

public record Message<T>(
        T data,
        @Nullable String latchKey,//计数器的key，仅集群模式下有效
        int nodeId,//节点ID，仅集群模式下有效
        Long compId,
        TokenInfo tokenInfo,
        UserInfo userInfo
) {
    public Message(
            T data,
            String latchKey,
            int nodeId) {
        this(data, latchKey, nodeId, null, null, null);
    }
}
