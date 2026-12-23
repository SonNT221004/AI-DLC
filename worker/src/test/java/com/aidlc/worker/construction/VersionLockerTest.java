package com.aidlc.worker.construction;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VersionLockerTest {

    static final String FD = "aidlc-docs/construction/u1/functional-design/";
    static final String NFR = "aidlc-docs/construction/u1/nfr-requirements/";

    static Map<String, String> valid() {
        Map<String, String> f = new HashMap<>();
        f.put(FD + "domain-rules.md", "- AC-1: `GET /books` lists books\n- AC-2: `POST /books` creates a book.\n");
        f.put(FD + "api-contract.yaml", """
                openapi: 3.0.3
                paths:
                  /books:
                    get: {responses: {"200": {description: ok}}}
                    post: {responses: {"201": {description: created}}}
                """);
        f.put(FD + "mock-fixtures.json", "{\"fixtures\":[{\"endpoint\":\"GET /books\"}]}");
        f.put(FD + "baseline-check.json", "{\"runnerReady\":true,\"scenarios\":[{\"id\":\"AC-1\",\"passedOnBaseline\":true},"
                + "{\"id\":\"AC-2\",\"passedOnBaseline\":false}]}");
        f.put("tests/bdd/features/u1.feature", """
                Feature: books
                  @AC-1
                  Scenario: list
                    When I call GET /books
                  @AC-2
                  Scenario: create
                    When I call POST /books
                """);
        f.put(NFR + "qa-thresholds.json", "{\"minLineCoverage\":80,\"minBranchCoverage\":70,\"requiredSuites\":[\"bdd\"]}");
        f.put(NFR + "tech-stack.json", "{\"be.language\":\"java\",\"fe.framework\":\"react\"}");
        return f;
    }

    @Test
    void consistentDesignPassesAndReportsBaseline() {
        VersionLocker.Check c = VersionLocker.check("u1", valid(), true);
        assertThat(c.problems()).isEmpty();
        assertThat(c.baselinePassed()).containsExactly("AC-1");
    }

    @Test
    void acWithoutScenarioAndUnknownEndpointAreRoutedTo31() {
        Map<String, String> f = valid();
        f.put(FD + "domain-rules.md", "- AC-1: `GET /books`\n- AC-2: `POST /books`\n- AC-3: `DELETE /books/{id}`\n");
        VersionLocker.Check c = VersionLocker.check("u1", f, true);
        assertThat(c.problems()).extracting(VersionLocker.Problem::stepId).containsOnly("3.1");
        assertThat(c.problems()).extracting(VersionLocker.Problem::message)
                .anyMatch(m -> m.contains("AC-3 has no scenario"))
                .anyMatch(m -> m.contains("DELETE /books/{id}"));
    }

    @Test
    void missingFilesInvalidYamlAndRunnerNotReady() {
        Map<String, String> f = valid();
        f.remove("tests/bdd/features/u1.feature");
        f.put(FD + "api-contract.yaml", "openapi: 3.0.3\ninfo: {title: x}\n");
        f.put(FD + "baseline-check.json", "{\"runnerReady\":false}");
        VersionLocker.Check c = VersionLocker.check("u1", f, true);
        assertThat(c.problems()).extracting(VersionLocker.Problem::message)
                .anyMatch(m -> m.contains("missing tests/bdd/features/u1.feature"))
                .anyMatch(m -> m.contains("no paths"))
                .anyMatch(m -> m.contains("not ready"));
    }

    @Test
    void nfrProblemsAreRoutedTo32() {
        Map<String, String> f = valid();
        f.put(NFR + "qa-thresholds.json", "{\"minLineCoverage\":120,\"minBranchCoverage\":70}");
        f.put(NFR + "tech-stack.json", "{\"be.language\":\"java\"}");
        VersionLocker.Check c = VersionLocker.check("u1", f, true);
        assertThat(c.problems()).extracting(VersionLocker.Problem::stepId).containsOnly("3.2");
        assertThat(c.problems()).hasSize(2);
        // Không có UI → không bắt buộc fe.framework.
        f.put(NFR + "qa-thresholds.json", valid().get(NFR + "qa-thresholds.json"));
        assertThat(VersionLocker.check("u1", f, false).problems()).isEmpty();
    }
}
