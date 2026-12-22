package com.aidlc.contracts.stagegraph;

/**
 * Cách agent tham gia tương tác với Lead trong một bước (mô tả chi tiết ở {@code skills/README.md}).
 */
public enum InteractionType {
    /** Cung cấp bối cảnh (một chiều): agent đưa thông tin cho Lead. */
    PROVIDE_CONTEXT,
    /** Góp ý bản nháp (hai chiều): đọc nháp, ghi {@code contributions/<agent>.md}, Lead tổng hợp. */
    DRAFT_FEEDBACK,
    /** Đối chiếu: Lead gửi đầu ra cho agent khác kiểm tra. */
    CROSS_CHECK,
    /** Reviewer chấm: chỉ chấm và nêu lỗi, không sửa; có thể bắt buộc dùng model khác Lead. */
    REVIEWER,
    /** Pipeline: Lead làm trước, agent sau nhận kết quả và ghi output (2.1). */
    PIPELINE,
    /** Hỗ trợ thực hiện (Construction): agent tự viết phần đầu ra thuộc vai của mình trong bước. */
    SUPPORT
}
