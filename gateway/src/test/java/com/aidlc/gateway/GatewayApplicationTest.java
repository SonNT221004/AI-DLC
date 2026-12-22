package com.aidlc.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.RouteLocator;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationTest {

    @Autowired
    RouteLocator routeLocator;

    @Test
    void backendRouteIsConfigured() {
        var ids = routeLocator.getRoutes().map(r -> r.getId()).collectList().block();
        assertThat(ids).contains("backend-api");
    }
}
