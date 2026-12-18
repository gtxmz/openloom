package com.openloom.dataflow.spi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DataflowGatewaysTest {
    @AfterEach
    void clearGateways() {
        DataflowGateways.http(null);
        DataflowGateways.identity(null);
    }

    @Test
    void unregisteredGatewayFailsFast() {
        assertThrows(IllegalStateException.class, DataflowGateways::http);
        assertThrows(IllegalStateException.class, DataflowGateways::identity);
    }

    @Test
    void registeredGatewayIsReturned() {
        DataflowHttpGateway http = new DataflowHttpGateway() {
            @Override
            public DataflowHttpRequest get(String url) {
                return null;
            }

            @Override
            public DataflowHttpRequest request(String url, com.openloom.common.constant.HttpMethodEnum method) {
                return null;
            }
        };
        DataflowIdentityGateway identity = new DataflowIdentityGateway() {
            @Override
            public com.openloom.core.kernel.security.UserInfo captureUser() {
                return null;
            }

            @Override
            public void bind(Long operatorId, Long compId, com.openloom.core.kernel.security.UserInfo userInfo) {
            }

            @Override
            public void clear() {
            }
        };
        DataflowGateways.http(http);
        DataflowGateways.identity(identity);
        assertSame(http, DataflowGateways.http());
        assertSame(identity, DataflowGateways.identity());
    }
}
