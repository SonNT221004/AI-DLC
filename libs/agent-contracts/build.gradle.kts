plugins {
    `java-library`
}

description = "AgentRunner, SandboxClient, LlmGatewayClient, McpToolRegistry + StubAgentRunner"

dependencies {
    api(project(":libs:contracts"))
}
