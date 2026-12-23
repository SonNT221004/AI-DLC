package com.aidlc.integrations.http;

import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.IntegrationsProperties;
import java.net.http.HttpClient;
import java.util.Arrays;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Dựng {@link RestClient} và đổi lỗi HTTP thành {@link IntegrationException}.
 *
 * <p>Dùng JDK HttpClient (hỗ trợ PATCH), cố định HTTP/1.1 để không thử nâng cấp h2c.
 */
public final class HttpSupport {

    private static final int MAX_BODY_IN_MESSAGE = 500;
    private static final Pattern SAFE_SEGMENT = Pattern.compile("[A-Za-z0-9._\\-/]+");

    private final HttpClient jdk;
    private final IntegrationsProperties.Http props;

    public HttpSupport(IntegrationsProperties.Http props) {
        this.props = props;
        this.jdk = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(props.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** RestClient gắn sẵn base URL và Bearer token. */
    public RestClient client(String baseUrl, String bearerToken) {
        var factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(props.readTimeout());
        var builder = RestClient.builder().requestFactory(factory).baseUrl(baseUrl);
        if (bearerToken != null) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken);
        }
        return builder.build();
    }

    /** Chạy một lời gọi HTTP; lỗi → {@link IntegrationException} có phân loại retry. */
    public static <T> T call(String system, String operation, Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new IntegrationException(system, kindOf(status, e.getResponseHeaders()), status,
                    operation + " → HTTP " + status + bodySnippet(e.getResponseBodyAsString()), e);
        } catch (ResourceAccessException e) {
            throw new IntegrationException(system, Kind.UNAVAILABLE, 0, operation + " → " + e.getMessage(), e);
        } catch (RestClientException e) {
            throw new IntegrationException(system, Kind.INVALID, 0, operation + " → " + e.getMessage(), e);
        }
    }

    public static void run(String system, String operation, Runnable request) {
        call(system, operation, () -> {
            request.run();
            return null;
        });
    }

    public static Kind kindOf(int status, HttpHeaders headers) {
        if (status == 429) {
            return Kind.RATE_LIMITED;
        }
        if (status == 403 && headers != null
                && ("0".equals(headers.getFirst("x-ratelimit-remaining")) || headers.getFirst("retry-after") != null)) {
            // GitHub: rate limit chính/phụ trả 403.
            return Kind.RATE_LIMITED;
        }
        if (status >= 500) {
            return Kind.UNAVAILABLE;
        }
        return switch (status) {
            case 401 -> Kind.UNAUTHORIZED;
            case 403 -> Kind.FORBIDDEN;
            case 404 -> Kind.NOT_FOUND;
            case 409 -> Kind.CONFLICT;
            default -> Kind.INVALID;
        };
    }

    /**
     * Ghép path từ các segment an toàn ({@code A-Z a-z 0-9 . _ - /}); branch {@code aidlc/<id>} giữ nguyên
     * dấu {@code /}. Ký tự khác bị từ chối thay vì mã hóa, để không bị mã hóa hai lần trong URI template.
     */
    public static String path(String... segments) {
        for (String s : segments) {
            if (s == null || !SAFE_SEGMENT.matcher(s).matches() || s.contains("..")) {
                throw new IllegalArgumentException("unsafe path segment: " + s);
            }
        }
        return Arrays.stream(segments)
                .flatMap(s -> Arrays.stream(s.split("/")))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.joining("/", "/", ""));
    }

    private static String bodySnippet(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        String b = body.strip().replaceAll("\\s+", " ");
        return ": " + (b.length() > MAX_BODY_IN_MESSAGE ? b.substring(0, MAX_BODY_IN_MESSAGE) + "…" : b);
    }
}
