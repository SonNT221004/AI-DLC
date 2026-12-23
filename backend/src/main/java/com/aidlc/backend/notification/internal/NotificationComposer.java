package com.aidlc.backend.notification.internal;

import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.workflow.JobLinks;

/** Soạn nội dung thông báo theo loại event. */
final class NotificationComposer {

    private NotificationComposer() {
    }

    static NotificationMessage compose(AidlcEvent e) {
        JobLinks l = e.links();
        return switch (e.type()) {
            case REQUIREMENT_GATHERING_COMPLETED -> msg(e,
                    "Tài liệu yêu cầu cần duyệt",
                    "Job " + e.jobId() + " đã xong Requirement Gathering. Tài liệu đã lên Confluence"
                            + (l.jiraEpic() == null ? "" : ", epic Jira " + l.jiraEpic())
                            + ". Đọc tài liệu rồi duyệt hoặc góp ý trên web app.",
                    l.confluencePages().isEmpty() ? null : l.confluencePages().values().stream().sorted().findFirst().orElse(null));
            case DEVELOPMENT_COMPLETED -> msg(e,
                    "Pull Request cần review",
                    "Job " + e.jobId() + " đã qua kiểm tra chất lượng và mở Pull Request. Review trên GitHub: "
                            + "merge để chấp nhận, hoặc yêu cầu sửa.",
                    l.pullRequestUrl());
            case JOB_FAILED -> msg(e,
                    "Job thất bại",
                    "Job " + e.jobId() + " đã dừng do lỗi" + (e.detail() == null ? "." : ": " + e.detail()),
                    null);
            case JOB_BLOCKED -> msg(e,
                    "Job cần con người xử lý",
                    "Job " + e.jobId() + " lặp lỗi quá số lượt cho phép"
                            + (e.detail() == null ? "" : " (" + e.detail() + ")")
                            + ". Chọn chạy lại, đổi tuyến sửa hoặc dừng job trên web app.",
                    l.pullRequestUrl());
            case APPROVAL_REMINDER -> "pull-request".equals(e.detail())
                    ? msg(e, "Nhắc: Pull Request đang chờ review",
                            "Job " + e.jobId() + " vẫn đang chờ review Pull Request.", l.pullRequestUrl())
                    : "blocked".equals(e.detail())
                    ? msg(e, "Nhắc: job đang BLOCKED",
                            "Job " + e.jobId() + " vẫn đang chờ con người xử lý (chạy lại, đổi tuyến sửa hoặc dừng).",
                            l.pullRequestUrl())
                    : msg(e, "Nhắc: tài liệu đang chờ duyệt",
                            "Job " + e.jobId() + " vẫn đang chờ duyệt tài liệu Requirement Gathering.",
                            l.confluencePages().isEmpty() ? null : l.confluencePages().values().stream().sorted().findFirst().orElse(null));
        };
    }

    private static NotificationMessage msg(AidlcEvent e, String title, String body, String link) {
        return new NotificationMessage(e.eventId(), e.type().routingKey(), e.projectId(), e.jobId(), title, body, link);
    }
}
