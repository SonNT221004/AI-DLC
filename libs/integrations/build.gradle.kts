plugins {
    `java-library`
}

description = "Client Confluence, Jira, GitHub (bản thật + fake in-memory) và Git workspace (JGit)"

dependencies {
    api(project(":libs:contracts"))
    api(project(":libs:shared"))
    api("org.springframework:spring-web")
    api("org.eclipse.jgit:org.eclipse.jgit:7.1.0.202411261347-r")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
    implementation("org.slf4j:slf4j-api")

    testImplementation("org.wiremock:wiremock-standalone:3.10.0")
}
