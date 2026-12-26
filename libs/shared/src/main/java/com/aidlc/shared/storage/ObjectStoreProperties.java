package com.aidlc.shared.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code aidlc.storage.*}.
 *
 * @param backend    {@code s3} | {@code filesystem} | {@code memory}; mặc định filesystem
 * @param directory  thư mục gốc khi backend = filesystem, mặc định {@code .storage}
 * @param s3         cấu hình S3 khi backend = s3
 */
@ConfigurationProperties("aidlc.storage")
public record ObjectStoreProperties(String backend, String directory, S3 s3) {

    public ObjectStoreProperties {
        backend = backend == null || backend.isBlank() ? "filesystem" : backend;
        directory = directory == null || directory.isBlank() ? ".storage" : directory;
        s3 = s3 == null ? new S3(null, null, null, null, null, null) : s3;
    }

    /**
     * @param endpoint   ví dụ {@code http://localhost:8333}; rỗng = AWS S3 mặc định
     * @param region     mặc định {@code us-east-1}
     * @param accessKey  access key
     * @param secretKey  secret key
     * @param bucket     mặc định {@code aidlc-artifacts}
     * @param publicEndpoint endpoint mà trình duyệt truy cập được, dùng để ký pre-signed URL (vd. {@code http://localhost:8333}
     *                   khi app chạy trong compose gọi {@code http://s3:8333}); rỗng = dùng {@code endpoint}
     */
    public record S3(String endpoint, String region, String accessKey, String secretKey, String bucket,
            String publicEndpoint) {
        public S3 {
            region = region == null || region.isBlank() ? "us-east-1" : region;
            bucket = bucket == null || bucket.isBlank() ? "aidlc-artifacts" : bucket;
            publicEndpoint = publicEndpoint == null || publicEndpoint.isBlank() ? endpoint : publicEndpoint;
        }
    }
}
