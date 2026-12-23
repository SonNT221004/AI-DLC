/**
 * Module Project: dự án, job, phiên bản tài liệu, lịch sử. Là module duy nhất giữ Temporal client:
 * start workflow ({@code workflowId = jobId}), gửi signal, query trạng thái. Nhận GitHub webhook
 * và phát tiến độ realtime (SSE).
 */
@ApplicationModule(displayName = "Project")
package com.aidlc.backend.project;

import org.springframework.modulith.ApplicationModule;
