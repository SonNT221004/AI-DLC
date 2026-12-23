package com.aidlc.backend.notification.internal;

import com.aidlc.backend.userorg.api.MemberView;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Email stub: chỉ ghi log. Thay bằng implementation gửi SMTP / dịch vụ email khi cần
 * (giữ nguyên interface {@link NotificationChannel}).
 */
@Component
class EmailChannel implements NotificationChannel {

    private static final Logger log = LoggerFactory.getLogger(EmailChannel.class);

    @Override
    public String name() {
        return "email";
    }

    @Override
    public void deliver(UUID orgId, MemberView recipient, NotificationMessage message) {
        log.info("[email stub] to={} subject=\"{}\" link={}", recipient.email(), message.title(), message.link());
    }
}
