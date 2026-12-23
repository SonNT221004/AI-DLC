package com.aidlc.backend.notification.internal;

import com.aidlc.backend.userorg.api.MemberView;
import java.util.UUID;

/** Kênh gửi thông báo. Thêm kênh (Slack, Teams...) = thêm một bean. */
interface NotificationChannel {

    String name();

    /** Chạy trong transaction xử lý message; lỗi sẽ khiến message được retry. */
    void deliver(UUID orgId, MemberView recipient, NotificationMessage message);
}
