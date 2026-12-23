plugins {
    id("org.springframework.boot")
}

description = "Temporal worker: workflow + activity"

dependencies {
    implementation(project(":libs:contracts"))
    implementation(project(":libs:integrations"))
    implementation(project(":libs:agent-contracts"))
    implementation(project(":libs:shared"))

    // Có web để lộ /actuator/health cho docker-compose healthcheck.
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("io.temporal:temporal-sdk")
    // Đọc api-contract.yaml ở bước LOCK.
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml")

    testImplementation("io.temporal:temporal-testing")
}

// skills/ (stage-graph.json, SKILL.md, schema) đóng gói vào jar dưới classpath:skills/.
tasks.named<ProcessResources>("processResources") {
    from(rootProject.file("skills")) {
        into("skills")
    }
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName.set("app.jar")
}
