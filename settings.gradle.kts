plugins {
    // Tự tải JDK 21 nếu máy chưa có (toolchain).
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.9.0"
}

rootProject.name = "aidlc"

include(
    "gateway",
    "backend",
    "worker",
    "libs:contracts",
    "libs:integrations",
    "libs:agent-contracts",
    "libs:shared",
)
