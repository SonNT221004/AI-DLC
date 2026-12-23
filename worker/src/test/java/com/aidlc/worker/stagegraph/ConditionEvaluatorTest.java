package com.aidlc.worker.stagegraph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConditionEvaluatorTest {

    static final ObjectMapper M = new ObjectMapper();

    static JsonNode j(String json) throws Exception {
        return M.readTree(json);
    }

    @Test
    void nullConditionAlwaysRuns() {
        assertThat(ConditionEvaluator.test(null, Map.of())).isTrue();
    }

    @Test
    void varNotAndOr() throws Exception {
        Map<String, Object> v = Map.of("project.hasUi", true, "project.modifyExistingOnly", false, "flags.2.2", false);
        assertThat(ConditionEvaluator.test(j("{\"var\":\"project.hasUi\"}"), v)).isTrue();
        assertThat(ConditionEvaluator.test(j("{\"var\":\"flags.2.2\"}"), v)).isFalse();
        assertThat(ConditionEvaluator.test(j("{\"!\":{\"var\":\"project.modifyExistingOnly\"}}"), v)).isTrue();
        assertThat(ConditionEvaluator.test(j("{\"and\":[{\"var\":\"project.hasUi\"},{\"var\":\"flags.2.2\"}]}"), v)).isFalse();
        assertThat(ConditionEvaluator.test(j("{\"or\":[{\"var\":\"project.hasUi\"},{\"var\":\"flags.2.2\"}]}"), v)).isTrue();
    }

    /** Điều kiện của 2.8: bỏ qua khi chỉ có một unit và không có API công khai. */
    @Test
    void contractDesignCondition() throws Exception {
        JsonNode c = j("{\"!\":{\"and\":[{\"==\":[{\"var\":\"units.count\"},1]},{\"!\":{\"var\":\"project.hasPublicApi\"}}]}}");
        assertThat(ConditionEvaluator.test(c, Map.of("units.count", 1, "project.hasPublicApi", false))).isFalse();
        assertThat(ConditionEvaluator.test(c, Map.of("units.count", 1, "project.hasPublicApi", true))).isTrue();
        assertThat(ConditionEvaluator.test(c, Map.of("units.count", 2, "project.hasPublicApi", false))).isTrue();
        assertThat(ConditionEvaluator.test(c, Map.of("units.count", 1L, "project.hasPublicApi", false)))
                .as("số so sánh theo giá trị, không theo kiểu").isFalse();
    }

    @Test
    void comparisonsAndDefaults() throws Exception {
        assertThat(ConditionEvaluator.test(j("{\">=\":[{\"var\":\"units.count\"},2]}"), Map.of("units.count", 3))).isTrue();
        assertThat(ConditionEvaluator.test(j("{\"<\":[{\"var\":\"units.count\"},2]}"), Map.of("units.count", 3))).isFalse();
        assertThat(ConditionEvaluator.test(j("{\"var\":[\"missing\", true]}"), Map.of())).isTrue();
        assertThat(ConditionEvaluator.test(j("{\"==\":[{\"var\":\"workspace.type\"},\"BROWNFIELD\"]}"),
                Map.of("workspace.type", "BROWNFIELD"))).isTrue();
        assertThat(ConditionEvaluator.test(j("{\"!=\":[{\"var\":\"workspace.type\"},\"BROWNFIELD\"]}"),
                Map.of("workspace.type", "GREENFIELD"))).isTrue();
    }

    @Test
    void unknownVariableAndBadSyntaxFail() throws Exception {
        assertThatThrownBy(() -> ConditionEvaluator.test(j("{\"var\":\"units.count\"}"), Map.of()))
                .isInstanceOf(ConditionEvaluator.UnknownVariableException.class)
                .hasMessageContaining("units.count");
        assertThatThrownBy(() -> ConditionEvaluator.variables(j("{\"xor\":[true,false]}")))
                .hasMessageContaining("unsupported operator");
        assertThatThrownBy(() -> ConditionEvaluator.variables(j("{\"!\":true,\"and\":[]}")))
                .hasMessageContaining("one key");
        assertThat(ConditionEvaluator.variables(j("{\"and\":[{\"var\":\"a\"},{\"!\":{\"var\":\"b\"}}]}")))
                .containsExactly("a", "b");
    }
}
