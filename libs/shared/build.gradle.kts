plugins {
    `java-library`
}

description = "SecretStore (Vault + local), cấu hình dùng chung"

dependencies {
    api("org.springframework.boot:spring-boot-autoconfigure")
    api("com.fasterxml.jackson.core:jackson-databind")
    implementation("org.springframework.vault:spring-vault-core:3.1.2")
    implementation("org.slf4j:slf4j-api")

    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:vault")
}
