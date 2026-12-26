package com.aidlc.gateway;

import java.net.InetSocketAddress;
import java.security.Principal;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Khóa của token bucket (RequestRateLimiter + RedisRateLimiter).
 *
 * <p>IP lấy từ địa chỉ TCP của kết nối, không tin {@code X-Forwarded-For} (client tự đặt được). Nếu đặt gateway
 * sau load balancer, cấu hình {@code server.forward-headers-strategy} để lấy IP thật từ LB tin cậy.
 *
 * <p>Redis lỗi: RedisRateLimiter mặc định cho qua (fail-open) và log lỗi, nên Redis down không làm sập API.
 */
@Configuration
class RateLimitKeys {

    /** Request đã xác thực: theo {@code sub} của JWT; chưa xác thực: theo IP. */
    @Bean
    @Primary
    KeyResolver userOrIpKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(Principal::getName)
                .filter(name -> !name.isBlank())
                .map(name -> "user:" + name)
                .switchIfEmpty(Mono.fromSupplier(() -> "ip:" + ip(exchange)));
    }

    @Bean
    KeyResolver ipKeyResolver() {
        return exchange -> Mono.just("ip:" + ip(exchange));
    }

    static String ip(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        if (remote == null) {
            return "unknown";
        }
        return remote.getAddress() != null ? remote.getAddress().getHostAddress() : remote.getHostString();
    }
}
