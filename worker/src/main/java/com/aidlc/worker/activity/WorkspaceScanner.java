package com.aidlc.worker.activity;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Bước 0.2: quét chỉ đọc mã nguồn đã checkout để phân loại greenfield/brownfield và đoán tech stack
 * từ manifest. Không chạy code của dự án.
 */
final class WorkspaceScanner {

    /**
     * @param codeFiles  số file không phải tài liệu/cấu hình repo (README, LICENSE, *.md, docs/, .github/...)
     * @param manifests  manifest tìm thấy (đường dẫn tương đối)
     * @param techStack  key theo {@code tech-stack.schema.json}: {@code be.language}, {@code be.runtime},
     *                   {@code be.build}, {@code fe.framework}
     */
    record Result(int codeFiles, List<String> manifests, Map<String, String> techStack) {
        boolean hasCode() {
            return codeFiles > 0;
        }
    }

    private WorkspaceScanner() {
    }

    static Result scan(Path root) {
        List<String> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .map(p -> root.relativize(p).toString().replace('\\', '/'))
                    .filter(p -> !p.startsWith(".git/"))
                    .sorted()
                    .forEach(files::add);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot scan " + root, e);
        }
        int code = (int) files.stream().filter(f -> !isDocOrRepoFile(f)).count();
        List<String> manifests = new ArrayList<>();
        Map<String, String> stack = new LinkedHashMap<>();

        String backend = null;
        String build = null;
        if (has(files, "pom.xml")) {
            manifests.addAll(named(files, "pom.xml"));
            backend = "java";
            build = "maven";
        }
        if (has(files, "build.gradle") || has(files, "build.gradle.kts")) {
            manifests.addAll(named(files, "build.gradle"));
            manifests.addAll(named(files, "build.gradle.kts"));
            backend = "java";
            build = build == null ? "gradle" : build;
        }
        if ("java".equals(backend) && files.stream().anyMatch(f -> f.endsWith(".kt"))
                && files.stream().noneMatch(f -> f.endsWith(".java"))) {
            backend = "kotlin";
        }
        backend = firstBackend(files, manifests, backend);

        String node = null;
        String frontend = null;
        List<String> packageJsons = named(files, "package.json");
        if (!packageJsons.isEmpty()) {
            manifests.addAll(packageJsons);
            boolean ts = has(files, "tsconfig.json") || files.stream().anyMatch(f -> f.endsWith(".ts") || f.endsWith(".tsx"));
            node = ts ? "typescript" : "javascript";
            frontend = frontendFramework(root, packageJsons);
        }
        if (backend == null && node != null) {
            stack.put("be.language", node);
            stack.put("be.runtime", "node");
        } else if (backend != null) {
            stack.put("be.language", backend);
            if (build != null) {
                stack.put("be.build", build);
            }
        }
        if (frontend != null) {
            stack.put("fe.framework", frontend);
        }
        return new Result(code, List.copyOf(manifests), Map.copyOf(stack));
    }

    private static String firstBackend(List<String> files, List<String> manifests, String current) {
        if (current != null) {
            return current;
        }
        String[][] rules = {
                {"go.mod", "go"}, {"pyproject.toml", "python"}, {"requirements.txt", "python"},
                {"Cargo.toml", "rust"}, {"Gemfile", "ruby"}, {"composer.json", "php"},
        };
        for (String[] r : rules) {
            if (has(files, r[0])) {
                manifests.addAll(named(files, r[0]));
                return r[1];
            }
        }
        List<String> csproj = files.stream().filter(f -> f.endsWith(".csproj")).toList();
        if (!csproj.isEmpty()) {
            manifests.addAll(csproj);
            return "csharp";
        }
        return null;
    }

    private static String frontendFramework(Path root, List<String> packageJsons) {
        for (String p : packageJsons) {
            String json;
            try {
                json = Files.readString(root.resolve(p), StandardCharsets.UTF_8);
            } catch (IOException e) {
                continue;
            }
            if (json.contains("\"@angular/core\"")) {
                return "angular";
            }
            if (json.contains("\"vue\"")) {
                return "vue";
            }
            if (json.contains("\"svelte\"")) {
                return "svelte";
            }
            if (json.contains("\"react\"")) {
                return "react";
            }
        }
        return null;
    }

    private static boolean has(List<String> files, String name) {
        return !named(files, name).isEmpty();
    }

    /** File tên {@code name} ở gốc hoặc thư mục con (bỏ node_modules). */
    private static List<String> named(List<String> files, String name) {
        return files.stream()
                .filter(f -> f.equals(name) || f.endsWith("/" + name))
                .filter(f -> !f.contains("node_modules/"))
                .toList();
    }

    static boolean isDocOrRepoFile(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        return lower.startsWith("docs/") || lower.startsWith(".github/") || lower.startsWith("aidlc-docs/")
                || name.endsWith(".md") || name.endsWith(".txt") && !name.equals("requirements.txt")
                || name.startsWith("readme") || name.startsWith("license") || name.startsWith("licence")
                || name.equals(".gitignore") || name.equals(".gitattributes") || name.equals(".editorconfig");
    }
}
