plugins {
    `java-library`
}

description = "DTO, event schema, signal/query types dùng chung giữa backend và worker"

dependencies {
    // Annotation @WorkflowInterface/@SignalMethod/@QueryMethod để backend dùng typed stub.
    api("io.temporal:temporal-sdk")
    api("com.fasterxml.jackson.core:jackson-databind")
    api("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
}
