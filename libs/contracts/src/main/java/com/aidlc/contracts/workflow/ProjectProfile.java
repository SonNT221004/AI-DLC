package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.Map;

/**
 * Đặc điểm dự án do người dùng khai báo; là biến cho điều kiện trong stage graph
 * (namespace {@code project.*}).
 *
 * @param declaredType        GREENFIELD / BROWNFIELD / null (để 0.2 tự phát hiện).
 *                            Theo tài liệu Phase 0: loại do người dùng khai báo thắng kết quả quét.
 * @param hasUi               có giao diện người dùng (điều kiện 1.3, 2.5)
 * @param modifyExistingOnly  chỉ sửa thành phần cũ (bỏ qua 2.6)
 * @param hasPublicApi        có API công khai (điều kiện 2.8)
 * @param defaultTechStack    tech stack mặc định cho code sản phẩm khi 3.2 chưa chốt, ví dụ
 *                            {@code {"be.language":"typescript","fe.framework":"react"}}
 */
public record ProjectProfile(
        ProjectType declaredType,
        boolean hasUi,
        boolean modifyExistingOnly,
        boolean hasPublicApi,
        Map<String, String> defaultTechStack) {

    public static final Map<String, String> DEFAULT_TECH_STACK =
            Map.of("be.language", "typescript", "be.runtime", "node", "fe.framework", "react");

    public ProjectProfile {
        defaultTechStack = defaultTechStack == null || defaultTechStack.isEmpty()
                ? DEFAULT_TECH_STACK
                : orEmpty(defaultTechStack);
    }

    public static ProjectProfile defaults() {
        return new ProjectProfile(null, true, false, true, null);
    }
}
