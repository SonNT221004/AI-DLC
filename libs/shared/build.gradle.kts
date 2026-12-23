plugins {
    `java-library`
}

description = "SecretStore (Vault + local), ObjectStore (S3 + file), cấu hình dùng chung"

dependencies {
    api("org.springframework.boot:spring-boot-autoconfigure")
    api("com.fasterxml.jackson.core:jackson-databind")
    implementation("org.springframework.vault:spring-vault-core:3.1.2")
    implementation("org.slf4j:slf4j-api")
    // S3 API cho object storage (SeaweedFS local, MinIO/S3 production). HTTP client của JDK, không kéo Netty/Apache.
    api(platform("software.amazon.awssdk:bom:2.29.0"))
    api("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:url-connection-client")

    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:vault")
}
