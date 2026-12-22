package com.aidlc.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.report.DefectTriage;
import com.aidlc.contracts.report.FixRoute;
import com.aidlc.contracts.report.GateResult;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobSettings;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.signal.BlockedAction;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewDecision;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import com.aidlc.contracts.workflow.signal.ReviewRoute;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ValidationTest {

    @Test
    void routingKeysMatchTheDocument() {
        assertThat(EventType.REQUIREMENT_GATHERING_COMPLETED.routingKey()).isEqualTo("requirement_gathering.completed");
        assertThat(EventType.DEVELOPMENT_COMPLETED.routingKey()).isEqualTo("development.completed");
        assertThat(EventType.JOB_FAILED.routingKey()).isEqualTo("job.failed");
        assertThat(EventType.JOB_BLOCKED.routingKey()).isEqualTo("job.blocked");
        assertThat(EventType.fromRoutingKey("job.failed")).isEqualTo(EventType.JOB_FAILED);
        assertThatThrownBy(() -> EventType.fromRoutingKey("nope")).isInstanceOf(IllegalArgumentException.class);
    }

    /** Tài liệu BDD: code/security → 3.5a; step/dữ liệu test → 3.5b; AC/hợp đồng → 3.1; runner/DB → Dev + QA. */
    @Test
    void defectCategoriesRouteAsInTheBddDocument() {
        assertThat(DefectCategory.CODE.routes()).containsExactly(FixRoute.CODE);
        assertThat(DefectCategory.SECURITY.routes()).containsExactly(FixRoute.CODE);
        assertThat(DefectCategory.TEST_STEP.routes()).containsExactly(FixRoute.TESTS);
        assertThat(DefectCategory.TEST_DATA.routes()).containsExactly(FixRoute.TESTS);
        assertThat(DefectCategory.ACCEPTANCE_CRITERIA.routes()).containsExactly(FixRoute.DESIGN);
        assertThat(DefectCategory.CONTRACT.routes()).containsExactly(FixRoute.DESIGN);
        assertThat(DefectCategory.RUNNER.routes()).containsExactlyInAnyOrder(FixRoute.CODE, FixRoute.TESTS);
        assertThat(DefectCategory.DATABASE.routes()).containsExactlyInAnyOrder(FixRoute.CODE, FixRoute.TESTS);
    }

    @Test
    void changesRequestedNeedsARoute() {
        assertThatThrownBy(() -> new ReviewResult(ReviewDecision.CHANGES_REQUESTED, null, "octocat", "x", null, null, "d-1"))
                .hasMessageContaining("route");
        var approved = new ReviewResult(ReviewDecision.APPROVED, ReviewRoute.CODE, "octocat", null, null, null, "d-2");
        assertThat(approved.route()).as("route is dropped for non CHANGES_REQUESTED").isNull();
        assertThat(approved.source()).isEqualTo("web-app");
    }

    @Test
    void rerouteNeedsARoute() {
        assertThatThrownBy(() -> new ResolveBlocked(BlockedAction.REROUTE, null, null, "u-1"))
                .hasMessageContaining("route");
        assertThat(new ResolveBlocked(BlockedAction.RETRY, null, "hint", "u-1").action()).isEqualTo(BlockedAction.RETRY);
    }

    @Test
    void gateResultIsConsistent() {
        assertThatThrownBy(() -> new GateResult(false, "sha", List.of(), List.of()))
                .hasMessageContaining("reason");
        assertThatThrownBy(() -> new GateResult(true, "sha", List.of("x"), List.of()))
                .hasMessageContaining("passed");
        assertThat(new GateResult(true, "sha", null, null).passed()).isTrue();
    }

    @Test
    void triageBlockedFlagMatchesBlockedDefects() {
        assertThatThrownBy(() -> new DefectTriage(1, "sha", List.of(), true, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new DefectTriage(2, "sha", List.of(), true, List.of("k")).blocked()).isTrue();
    }

    @Test
    void jobResultMustBeTerminal() {
        assertThatThrownBy(() -> new JobResult(JobState.CONSTRUCTION, null, null, null))
                .hasMessageContaining("terminal");
    }

    @Test
    void jobSettingsDefaultsFollowTheDocuments() {
        var s = JobSettings.defaults();
        assertThat(s.maxFixAttemptsPerDefect()).as("BDD: tối đa 3 lượt cho cùng lỗi").isEqualTo(3);
        assertThat(s.stepEnabled("2.2")).isTrue();
        assertThat(new JobSettings(null, null, 0, 0, 0, Map.of("2.2", false)).stepEnabled("2.2")).isFalse();
        assertThatThrownBy(() -> new JobSettings(Duration.ofDays(2), Duration.ofDays(1), 0, 0, 0, null))
                .hasMessageContaining("approvalTimeout");
    }

    @Test
    void collectionsAreImmutableCopies() {
        var tasks = new java.util.HashMap<String, String>();
        tasks.put("u", "K-1");
        var links = new com.aidlc.contracts.workflow.JobLinks(null, null, tasks, null, null);
        tasks.put("v", "K-2");
        assertThat(links.jiraTasks()).containsOnlyKeys("u");
        assertThatThrownBy(() -> links.jiraTasks().put("w", "K-3")).isInstanceOf(UnsupportedOperationException.class);
        assertThat(Set.copyOf(links.confluencePages().keySet())).isEmpty();
    }
}
