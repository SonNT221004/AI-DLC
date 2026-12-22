package com.aidlc.contracts.workflow.signal;

import static com.aidlc.contracts.support.Checks.notBlank;

/**
 * Người duyệt chấp nhận bộ tài liệu.
 *
 * @param approvedBy        user id người duyệt (role reviewer hoặc admin)
 * @param documentRevision  bản tài liệu được duyệt; workflow bỏ qua signal nếu không khớp bản hiện tại
 *                          (tránh duyệt nhầm bản cũ khi đang sửa)
 * @param comment           ghi chú hoặc null
 */
public record ApproveDocuments(String approvedBy, int documentRevision, String comment) {

    public ApproveDocuments {
        notBlank(approvedBy, "approvedBy");
        if (documentRevision < 0) {
            throw new IllegalArgumentException("documentRevision must be >= 0");
        }
    }
}
