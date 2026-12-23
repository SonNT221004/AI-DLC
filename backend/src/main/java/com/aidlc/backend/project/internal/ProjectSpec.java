package com.aidlc.backend.project.internal;

import com.aidlc.contracts.workflow.ProjectType;
import com.aidlc.contracts.workflow.RepositoryRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Thông tin dự án do người dùng nhập.
 *
 * @param declaredType       null = để bước 0.2 tự phát hiện greenfield/brownfield
 * @param hasUi              có giao diện (điều kiện 1.3, 2.5)
 * @param modifyExistingOnly chỉ sửa thành phần cũ (bỏ qua 2.6)
 * @param hasPublicApi       có API công khai (điều kiện 2.8)
 */
record ProjectSpec(
        @NotBlank @Size(max = 200) String name,
        @Size(max = 5000) String description,
        @NotNull @Valid RepositoryRef repository,
        @NotBlank @Size(max = 100) String confluenceSpace,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,49}") String jiraProjectKey,
        ProjectType declaredType,
        boolean hasUi,
        boolean modifyExistingOnly,
        boolean hasPublicApi) {
}
