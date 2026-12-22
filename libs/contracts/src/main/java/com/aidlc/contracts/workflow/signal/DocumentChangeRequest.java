package com.aidlc.contracts.workflow.signal;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Góp ý tài liệu từ web app.
 *
 * @param requestedBy       user id người góp ý
 * @param feedback          nội dung góp ý, truyền cho agent khi chạy lại
 * @param targetSteps       bước cần sửa (ví dụ {@code ["2.3"]}); rỗng = chạy lại toàn bộ bước agent.
 *                          Workflow tự chạy lại thêm các bước phía sau dùng output của bước được sửa.
 * @param documentRevision  bản tài liệu đang được góp ý
 */
public record DocumentChangeRequest(
        String requestedBy,
        String feedback,
        List<String> targetSteps,
        int documentRevision) {

    public DocumentChangeRequest {
        notBlank(requestedBy, "requestedBy");
        notBlank(feedback, "feedback");
        targetSteps = orEmpty(targetSteps);
    }
}
