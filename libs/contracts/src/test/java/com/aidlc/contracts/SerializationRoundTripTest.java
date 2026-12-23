package com.aidlc.contracts;

import static org.assertj.core.api.Assertions.assertThat;

import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.report.CoverageReport;
import com.aidlc.contracts.report.Defect;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.report.DefectTriage;
import com.aidlc.contracts.report.FixRoute;
import com.aidlc.contracts.report.GateResult;
import com.aidlc.contracts.report.QaReport;
import com.aidlc.contracts.report.QaThresholds;
import com.aidlc.contracts.report.SecurityReport;
import com.aidlc.contracts.report.Severity;
import com.aidlc.contracts.report.TriageEntry;
import com.aidlc.contracts.report.VersionLock;
import com.aidlc.contracts.stagegraph.ConstructionGraph;
import com.aidlc.contracts.stagegraph.InteractionType;
import com.aidlc.contracts.stagegraph.Participant;
import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.stagegraph.StepKind;
import com.aidlc.contracts.stagegraph.StepScope;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.GateStatus;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobLinks;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobSettings;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.ProjectProfile;
import com.aidlc.contracts.workflow.ProjectType;
import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.contracts.workflow.UnitStage;
import com.aidlc.contracts.workflow.UnitStatus;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.BlockedAction;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.DocumentChangeRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewDecision;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import com.aidlc.contracts.workflow.signal.ReviewRoute;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.temporal.api.common.v1.Payload;
import io.temporal.common.converter.DataConverter;
import io.temporal.common.converter.GlobalDataConverter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Mọi kiểu đi qua Temporal (input, signal, query, result) và RabbitMQ (event) phải serialize
 * rồi deserialize ra đúng giá trị bằng data converter mặc định của Temporal.
 */
class SerializationRoundTripTest {

    private static final DataConverter TEMPORAL = GlobalDataConverter.get();

    static Stream<Object> samples() {
        var links = new JobLinks(
                Map.of("requirements.md", "https://wiki.example/pages/1"),
                "AIDLC-1",
                Map.of("unit-a", "AIDLC-2"),
                "aidlc/job-1",
                "https://github.com/acme/shop/pull/7");
        var defect = new Defect("unit-a:login", DefectCategory.CODE, Severity.HIGH, "unit-a", "login fails", "login.feature:12");
        var condition = JsonNodeFactory.instance.objectNode()
                .set("var", JsonNodeFactory.instance.textNode("project.hasUi"));
        var step = new StageStep("1.3", "rough-mockups", "Rough Mockups", StepKind.AGENT, StepScope.JOB, "design",
                List.of(new Participant("product", InteractionType.CROSS_CHECK, "kiểm tra theo intent")),
                List.of("ideation/intent-statement.md"), List.of("ideation/wireframes.md"),
                List.of("1.2"), condition, false, "steps/1.3-rough-mockups/SKILL.md");
        var lock = new StageStep("LOCK", "version-lock", "Khóa phiên bản", StepKind.CODE, StepScope.PER_UNIT,
                StageStep.ORCHESTRATOR, null, null, List.of("<unit-id>/version-lock.json"), null, null, false, null);

        return Stream.of(
                new JobInput("job-1", "prj-1", "org-1", 1, "user-1", "Build a shop", List.of("12345"),
                        new ProjectProfile(ProjectType.GREENFIELD, true, false, true, null),
                        new RepositoryRef("acme", "shop", null), "AIDLC", "SHOP",
                        new JobSettings(Duration.ofHours(2), Duration.ofDays(3), 3, 2, 4, Map.of("2.2", false))),
                new JobStatus("job-1", JobState.CONSTRUCTION, JobPhase.CONSTRUCTION, "3.5a",
                        List.of("0.1", "1.1"), List.of("2.1"), 1,
                        List.of(new UnitStatus("unit-a", UnitStage.IMPLEMENTING, "3.5a", 1, List.of())),
                        new GateStatus(1, false, "abc123", List.of("coverage below threshold")),
                        List.of(new ArtifactRef("2.3", null, "inception/requirements.md", "ws/job-1/inception/requirements.md", "deadbeef", 2)),
                        links, null, null),
                new JobResult(JobState.COMPLETED, links, "aidlc-job-1-approved", null),
                new ApproveDocuments("user-2", 1, "ok"),
                new DocumentChangeRequest("user-2", "Thêm yêu cầu đăng nhập SSO", List.of("2.3"), 0),
                new CancelRequest("user-1", null),
                new ReviewResult(ReviewDecision.CHANGES_REQUESTED, ReviewRoute.DESIGN, "octocat", "AC sai",
                        List.of("unit-a"), "github-webhook", "delivery-1"),
                new ResolveBlocked(BlockedAction.REROUTE, FixRoute.TESTS, "dữ liệu test sai", "user-1"),
                new AidlcEvent(AidlcEvent.deterministicId("job-1", EventType.JOB_BLOCKED, 1), EventType.JOB_BLOCKED,
                        "org-1", "prj-1", "job-1", 1, "user-1", links, "unit-a:login", Instant.parse("2026-12-22T10:00:00Z")),
                new QaReport("abc123", List.of("bdd", "unit-be"), 10, 9, List.of(defect)),
                new CoverageReport("abc123", 82.5, 71),
                new SecurityReport("abc123", List.of("sast", "sca"), List.of()),
                QaThresholds.defaults(),
                new GateResult(false, "abc123", List.of("1 scenario failed"), List.of(defect)),
                new DefectTriage(1, "abc123", List.of(new TriageEntry(defect, Set.of(FixRoute.CODE), 1)), false, null),
                new VersionLock("unit-a", 2, Map.of("functional-design/api-contract.yaml", "ff00"), List.of(), "2026-12-22T10:00:00Z"),
                new StageGraph(1, Map.of("inception/requirements/user-stories.md", "inception/stories.md"),
                        List.of(step), new ConstructionGraph(List.of(lock), List.of())));
    }

    @ParameterizedTest
    @MethodSource("samples")
    void roundTripsThroughTemporalDataConverter(Object value) {
        Payload payload = TEMPORAL.toPayload(value).orElseThrow();
        Object back = TEMPORAL.fromPayload(payload, value.getClass(), value.getClass());
        assertThat(back).isEqualTo(value);
    }

    @ParameterizedTest
    @MethodSource("samples")
    void serializesOnlyRecordComponents(Object value) throws Exception {
        String json = TEMPORAL.toPayload(value).orElseThrow().getData().toString(StandardCharsets.UTF_8);
        var node = new ObjectMapper().readTree(json);
        var components = Stream.of(value.getClass().getRecordComponents()).map(c -> c.getName()).toList();
        var fields = new java.util.ArrayList<String>();
        node.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrderElementsOf(components);
    }

    @org.junit.jupiter.api.Test
    void eventTypeIsSerializedAsRoutingKey() {
        var event = new AidlcEvent("e-1", EventType.REQUIREMENT_GATHERING_COMPLETED, "org-1", "prj-1", "job-1", 1,
                "user-1", null, null, Instant.parse("2026-12-22T10:00:00Z"));
        String json = TEMPORAL.toPayload(event).orElseThrow().getData().toString(StandardCharsets.UTF_8);
        assertThat(json).contains("\"type\":\"requirement_gathering.completed\"");
    }
}
