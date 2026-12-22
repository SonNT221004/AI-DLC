package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Đầu vào khi Project module start workflow.
 *
 * @param jobId           id job, đồng thời là workflowId
 * @param projectId       dự án sở hữu job
 * @param orgId           org sở hữu dự án
 * @param cycle           số thứ tự cycle của dự án (1, 2, ...); cycle mới bắt đầu sau abandon
 * @param requestedBy     user nhập ý định
 * @param intent          mô tả ý định người dùng nhập trên web app
 * @param inputDocuments  id trang Confluence người dùng chỉ định làm tài liệu đầu vào
 * @param profile         đặc điểm dự án dùng cho điều kiện bỏ qua bước
 * @param repository      repo GitHub nơi mở Pull Request
 * @param confluenceSpace space Confluence nơi đẩy tài liệu
 * @param jiraProject     key project Jira nơi tạo epic/task
 * @param settings        cấu hình thời gian chờ, giới hạn vòng lặp, cờ bước
 */
public record JobInput(
        String jobId,
        String projectId,
        String orgId,
        int cycle,
        String requestedBy,
        String intent,
        List<String> inputDocuments,
        ProjectProfile profile,
        RepositoryRef repository,
        String confluenceSpace,
        String jiraProject,
        JobSettings settings) {

    public JobInput {
        notBlank(jobId, "jobId");
        notBlank(projectId, "projectId");
        notBlank(orgId, "orgId");
        notBlank(intent, "intent");
        if (cycle < 1) {
            throw new IllegalArgumentException("cycle must be >= 1");
        }
        inputDocuments = orEmpty(inputDocuments);
        profile = profile == null ? ProjectProfile.defaults() : profile;
        settings = settings == null ? JobSettings.defaults() : settings;
    }
}
