package com.aidlc.worker.stagegraph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class UnitPlanTest {

    @Test
    void parsesAndOrdersByDependencies() {
        UnitPlan plan = UnitPlan.parse("""
                {"generatedBy":"x","units":[
                  {"id":"web","dependsOn":["api"]},
                  {"id":"api","name":"API","dependsOn":["db"]},
                  {"id":"db"},
                  {"id":"docs"}
                ]}""");
        assertThat(plan.units()).hasSize(4);
        assertThat(plan.order()).containsExactly("db", "docs", "api", "web");
        assertThat(plan.units().get(2).name()).isEqualTo("db");
    }

    @Test
    void rejectsBrokenPlans() {
        assertThatThrownBy(() -> UnitPlan.parse("{\"units\":[]}")).hasMessageContaining("no units");
        assertThatThrownBy(() -> UnitPlan.parse("not json")).hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> UnitPlan.parse("{\"units\":[{\"id\":\"a\"},{\"id\":\"a\"}]}")).hasMessageContaining("duplicate");
        assertThatThrownBy(() -> UnitPlan.parse("{\"units\":[{\"id\":\"a\",\"dependsOn\":[\"x\"]}]}")).hasMessageContaining("unknown unit");
        assertThatThrownBy(() -> UnitPlan.parse("{\"units\":[{\"id\":\"a\",\"dependsOn\":[\"b\"]},{\"id\":\"b\",\"dependsOn\":[\"a\"]}]}"))
                .hasMessageContaining("cycle");
        assertThatThrownBy(() -> UnitPlan.parse("{\"units\":[{\"id\":\"a b\"}]}")).hasMessageContaining("must match");
    }
}
