package com.openloom.core.startup;

/**
 * 部署形态：单机或集群，二者互斥。
 */
public enum DeploymentMode {
    STANDALONE,
    CLUSTER
}
