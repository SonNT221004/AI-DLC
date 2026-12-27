package com.aidlc.backend.project.internal;

import com.aidlc.backend.notification.api.JobEventReceived;
import java.util.UUID;

/**
 * Tín hiệu cho {@link JobEventStream}: job vừa đổi, kèm event nghiệp vụ nếu có. Đi qua {@link JobStreamFanout}
 * (Redis khi nhiều instance), nên chỉ mang id và event, không mang view: instance nhận tự đọc DB.
 */
record JobStreamSignal(UUID jobId, JobEventReceived event) {
}
