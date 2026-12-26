package com.aidlc.gateway;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Cấu hình riêng của gateway ({@code aidlc.gateway.*}). */
@ConfigurationProperties("aidlc.gateway")
public record GatewayProperties(String jwksUri, String issuer, List<String> publicPaths, Cors cors) {

    public GatewayProperties {
        if (jwksUri == null || jwksUri.isBlank()) {
            throw new IllegalArgumentException("aidlc.gateway.jwks-uri là bắt buộc");
        }
        issuer = issuer == null || issuer.isBlank() ? "aidlc" : issuer;
        publicPaths = publicPaths == null ? List.of() : List.copyOf(publicPaths);
        cors = cors == null ? new Cors(null) : cors;
    }

    /** {@code allowedOrigins}: danh sách origin cách nhau bởi dấu phẩy; rỗng = không cho cross-origin. */
    public record Cors(List<String> allowedOrigins) {
        public Cors {
            allowedOrigins = allowedOrigins == null ? List.of()
                    : allowedOrigins.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
    }
}
