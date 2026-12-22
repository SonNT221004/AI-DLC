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
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName.set("app.jar")
}
