plugins {
    java
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.spring.dependency.management) apply false
}

val springCloudBom = libs.spring.cloud.bom.get().toString()
val springModulithBom = libs.spring.modulith.bom.get().toString()
val temporalBom = libs.temporal.bom.get().toString()
val springBootVersion = libs.versions.spring.boot.get()

subprojects {
    group = "com.aidlc"
    version = "0.1.0"

    repositories {
        mavenCentral()
    }

    // Thư mục nhóm "libs" không chứa code.
    if (path == ":libs") return@subprojects

    apply(plugin = "java")
    apply(plugin = "io.spring.dependency-management")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    extensions.configure<io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension> {
        imports {
            mavenBom("org.springframework.boot:spring-boot-dependencies:$springBootVersion")
            mavenBom(springCloudBom)
            mavenBom(springModulithBom)
            mavenBom(temporalBom)
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.add("-parameters")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging {
            events("passed", "skipped", "failed")
        }
    }

    dependencies {
        "testImplementation"("org.springframework.boot:spring-boot-starter-test")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }
}
