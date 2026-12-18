package com.openloom.standalone.leader;

import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.utils.ClusterUtils;
import org.noear.solon.annotation.Component;

/**
 * 单机选主：单进程恒为主节点，租约随进程存在
 */
@Component
public class StandaloneLeaderService implements ILeaderService {
    @Override
    public boolean isLeader() {
        return true;
    }

    @Override
    public long epoch() {
        return 0L;
    }

    @Override
    public String leaderNodeId() {
        return ClusterUtils.getNodeId();
    }

    @Override
    public String leaderAdvertiseUrl() {
        // 单机没有其它节点，不会发生透明转发
        return null;
    }
}
