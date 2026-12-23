package com.aidlc.worker.stagegraph;

import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.ProjectProfile;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Tên biến dùng trong điều kiện của stage graph (bảng biến phẳng). */
public final class Facts {

    public static final String PROJECT_HAS_UI = "project.hasUi";
    public static final String PROJECT_MODIFY_EXISTING_ONLY = "project.modifyExistingOnly";
    public static final String PROJECT_HAS_PUBLIC_API = "project.hasPublicApi";
    /** Loại dự án người dùng khai báo ({@code GREENFIELD}/{@code BROWNFIELD}) hoặc chuỗi rỗng. */
    public static final String PROJECT_TYPE = "project.type";
    /** Sau 0.2: loại dự án hiệu lực (khai báo thắng kết quả quét). */
    public static final String WORKSPACE_TYPE = "workspace.type";
    public static final String WORKSPACE_DETECTED_TYPE = "workspace.detectedType";
    /** Sau 0.2: {@code workspace.type == BROWNFIELD}. */
    public static final String WORKSPACE_HAS_CODE = "workspace.hasCode";
    /** Sau 2.7: số unit. */
    public static final String UNITS_COUNT = "units.count";
    public static final String FLAG_PREFIX = "flags.";
    /** Construction 3.6: commit đầu branch job được build và kiểm tra (báo cáo phải gắn sha này). */
    public static final String COMMIT_SHA = "commit.sha";
    /** Construction 3.5a: số vòng code–test tối đa cho một hành vi ({@code JobSettings.maxCodeTestRounds}). */
    public static final String MAX_CODE_TEST_ROUNDS = "settings.maxCodeTestRounds";

    /** Biến có từ đầu hoặc do bước sinh ra; điều kiện chỉ được dùng các biến này (và {@code flags.<id>}). */
    public static final Set<String> KNOWN = Set.of(PROJECT_HAS_UI, PROJECT_MODIFY_EXISTING_ONLY, PROJECT_HAS_PUBLIC_API,
            PROJECT_TYPE, WORKSPACE_TYPE, WORKSPACE_DETECTED_TYPE, WORKSPACE_HAS_CODE, UNITS_COUNT);

    private Facts() {
    }

    public static String flag(String stepId) {
        return FLAG_PREFIX + stepId;
    }

    /** Biến có ngay khi job bắt đầu: đặc điểm dự án và cờ bật/tắt của mọi bước. */
    public static Map<String, Object> initial(JobInput job, StageGraph graph) {
        ProjectProfile p = job.profile();
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put(PROJECT_HAS_UI, p.hasUi());
        vars.put(PROJECT_MODIFY_EXISTING_ONLY, p.modifyExistingOnly());
        vars.put(PROJECT_HAS_PUBLIC_API, p.hasPublicApi());
        vars.put(PROJECT_TYPE, p.declaredType() == null ? "" : p.declaredType().name());
        for (StageStep s : graph.allSteps()) {
            vars.put(flag(s.id()), job.settings().stepEnabled(s.id()));
        }
        return vars;
    }
}
