package com.aidlc.shared.storage;

import java.net.URI;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/** Tạo bean {@link ObjectStore} theo {@code aidlc.storage.backend}. */
@AutoConfiguration
@EnableConfigurationProperties(ObjectStoreProperties.class)
public class ObjectStoreAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ObjectStoreAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(ObjectStore.class)
    public ObjectStore objectStore(ObjectStoreProperties props) {
        return switch (props.backend()) {
            case "s3" -> {
                var cfg = props.s3();
                S3ObjectStore store = new S3ObjectStore(s3Client(cfg), cfg.bucket());
                store.ensureBucket();
                log.info("ObjectStore: S3 {} bucket={}", cfg.endpoint() == null ? "(aws)" : cfg.endpoint(), cfg.bucket());
                yield store;
            }
            case "filesystem" -> {
                var store = new FileSystemObjectStore(Path.of(props.directory()));
                log.info("ObjectStore: files in {}", store.root());
                yield store;
            }
            case "memory" -> {
                log.warn("ObjectStore: in-memory (test only, objects are lost on restart)");
                yield new InMemoryObjectStore();
            }
            default -> throw new IllegalStateException("unknown aidlc.storage.backend: " + props.backend());
        };
    }

    /** Client S3 dùng path-style (SeaweedFS/MinIO không có DNS theo bucket). */
    public static S3Client s3Client(ObjectStoreProperties.S3 cfg) {
        S3ClientBuilder builder = S3Client.builder()
                .httpClient(UrlConnectionHttpClient.create())
                .region(Region.of(cfg.region()))
                .forcePathStyle(true);
        if (cfg.endpoint() != null && !cfg.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(cfg.endpoint()));
        }
        if (cfg.accessKey() != null && !cfg.accessKey().isBlank()) {
            builder.credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(cfg.accessKey(), cfg.secretKey())));
        } else {
            builder.credentialsProvider(DefaultCredentialsProvider.create());
        }
        return builder.build();
    }
}
