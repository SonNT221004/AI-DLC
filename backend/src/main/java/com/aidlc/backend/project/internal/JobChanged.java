package com.aidlc.backend.project.internal;

import java.util.UUID;

/** Sự kiện nội bộ: trạng thái job trong DB vừa đổi (đẩy SSE sau khi commit). */
record JobChanged(UUID jobId, String reason) {
}
