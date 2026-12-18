package com.openloom.core.interceptor;

import com.openloom.core.service.cluster.ILeaderService;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 转发判定行为级验证：仅 /master/ 前缀且当前节点不是主节点时转发。
 */
class LeaderForwardFilterTest {

    private static ILeaderService leader(boolean isLeader) {
        return new ILeaderService() {
            @Override
            public boolean isLeader() {
                return isLeader;
            }

            @Override
            public long epoch() {
                return 1;
            }

            @Override
            public String leaderNodeId() {
                return "node-a";
            }

            @Override
            public String leaderAdvertiseUrl() {
                return "http://node-a:8080";
            }
        };
    }

    @Test
    void nonLeaderForwardsMasterPath() {
        assertTrue(LeaderForwardFilter.shouldForward("/master/plugin/list", "/master/", leader(false)));
    }

    @Test
    void leaderHandlesMasterPathLocally() {
        assertFalse(LeaderForwardFilter.shouldForward("/master/plugin/list", "/master/", leader(true)));
    }

    @Test
    void nonMasterPathIsNeverForwarded() {
        assertFalse(LeaderForwardFilter.shouldForward("/api/user/list", "/master/", leader(false)));
    }

    @Test
    void missingLeaderServiceDoesNotForward() {
        assertFalse(LeaderForwardFilter.shouldForward("/master/plugin/list", "/master/", null));
    }

    @Test
    void getAndHeadRetryOnAnyNetworkError() {
        assertTrue(LeaderForwardFilter.canRetryOnError("GET", new SocketTimeoutException("Read timed out")));
        assertTrue(LeaderForwardFilter.canRetryOnError("HEAD", new SocketTimeoutException("Read timed out")));
    }

    @Test
    void writeNotRetriedOnReadTimeoutOrNullError() {
        assertFalse(LeaderForwardFilter.canRetryOnError("POST", new SocketTimeoutException("Read timed out")));
        assertFalse(LeaderForwardFilter.canRetryOnError("POST", null));
    }

    @Test
    void writeRetriedOnlyWhenConnectNotEstablished() {
        assertTrue(LeaderForwardFilter.canRetryOnError("POST", new ConnectException("Connection refused")));
        assertTrue(LeaderForwardFilter.canRetryOnError("POST", new RuntimeException(new UnknownHostException("host"))));
        assertTrue(LeaderForwardFilter.canRetryOnError("POST", new SocketTimeoutException("Connect timed out")));
    }
}
