package com.aidlc.contracts.stagegraph;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * Một bước trong {@code skills/stage-graph.json}.
 *
 * @param id                      ví dụ {@code 1.1}, {@code 3.5a}, {@code LOCK}
 * @param slug                    ví dụ {@code intent-capture}; thư mục skill là {@code steps/<id>-<slug>}
 * @param name                    tên hiển thị
 * @param kind                    CODE hoặc AGENT
 * @param scope                   JOB hoặc PER_UNIT
 * @param lead                    vai chủ trì (AGENT) hoặc {@code orchestrator} (CODE)
 * @param participants            agent tham gia
 * @param inputs                  đường dẫn file đầu vào (có thể là alias, xem {@link StageGraph#inputAliases()})
 * @param outputs                 đường dẫn file đầu ra; {@code <unit-id>} được thay bằng id unit
 * @param after                   các bước phải xong trước (cùng nhóm); bước bị bỏ qua coi như đã xong
 * @param condition               biểu thức điều kiện kiểu JSON-logic; null = luôn chạy
 * @param reviewerModelMustDiffer reviewer phải chạy bằng model khác Lead (2.3, 2.7)
 * @param skill                   đường dẫn SKILL.md tương đối với thư mục {@code skills/}; null với bước CODE
 */
public record StageStep(
        String id,
        String slug,
        String name,
        StepKind kind,
        StepScope scope,
        String lead,
        List<Participant> participants,
        List<String> inputs,
        List<String> outputs,
        List<String> after,
        JsonNode condition,
        boolean reviewerModelMustDiffer,
        String skill) {

    public static final String ORCHESTRATOR = "orchestrator";

    public StageStep {
        notBlank(id, "id");
        notBlank(slug, "slug");
        notBlank(name, "name");
        notNull(kind, "kind");
        scope = scope == null ? StepScope.JOB : scope;
        notBlank(lead, "lead");
        participants = orEmpty(participants);
        inputs = orEmpty(inputs);
        outputs = orEmpty(outputs);
        after = orEmpty(after);
        if (condition != null && condition.isNull()) {
            condition = null;
        }
    }

    @JsonIgnore
    public boolean isAgent() {
        return kind == StepKind.AGENT;
    }

    /** Đầu ra cho một unit: thay {@value #UNIT_PLACEHOLDER} bằng id unit (bước JOB: giữ nguyên). */
    public List<String> outputsFor(String unitId) {
        if (unitId == null) {
            return outputs;
        }
        return outputs.stream().map(o -> o.replace(UNIT_PLACEHOLDER, unitId)).toList();
    }

    public static final String UNIT_PLACEHOLDER = "<unit-id>";

    /** Thư mục skill chuẩn: {@code steps/<id>-<slug>}. */
    public String skillDirectory() {
        return "steps/" + id + "-" + slug;
    }
}
