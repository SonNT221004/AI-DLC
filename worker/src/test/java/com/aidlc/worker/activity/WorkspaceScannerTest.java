package com.aidlc.worker.activity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceScannerTest {

    @TempDir
    Path dir;

    void file(String path, String content) throws Exception {
        Path p = dir.resolve(path);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
    }

    @Test
    void readmeOnlyIsGreenfield() throws Exception {
        file("README.md", "# x");
        file(".gitignore", "build");
        file("docs/guide.md", "x");
        file(".git/config", "x");
        var r = WorkspaceScanner.scan(dir);
        assertThat(r.hasCode()).isFalse();
        assertThat(r.techStack()).isEmpty();
    }

    @Test
    void detectsJavaBackendAndReactFrontend() throws Exception {
        file("backend/build.gradle.kts", "plugins {}");
        file("backend/src/main/java/App.java", "class App {}");
        file("frontend/package.json", "{\"dependencies\":{\"react\":\"18\"}}");
        file("frontend/tsconfig.json", "{}");
        file("frontend/node_modules/x/package.json", "{\"dependencies\":{\"vue\":\"3\"}}");
        var r = WorkspaceScanner.scan(dir);
        assertThat(r.hasCode()).isTrue();
        assertThat(r.techStack()).containsEntry("be.language", "java").containsEntry("be.build", "gradle")
                .containsEntry("fe.framework", "react");
        assertThat(r.manifests()).contains("backend/build.gradle.kts", "frontend/package.json");
    }

    @Test
    void detectsNodeAndPython() throws Exception {
        file("package.json", "{}");
        file("index.js", "1");
        assertThat(WorkspaceScanner.scan(dir).techStack()).containsEntry("be.language", "javascript").containsEntry("be.runtime", "node");
        file("pyproject.toml", "[x]");
        assertThat(WorkspaceScanner.scan(dir).techStack()).containsEntry("be.language", "python");
    }
}
