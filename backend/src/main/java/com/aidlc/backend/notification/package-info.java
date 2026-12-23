/**
 * Module Notification: consume event từ RabbitMQ (idempotent theo message id), tạo thông báo cho
 * người duyệt / người start job, gửi qua các kênh (in-app, email stub).
 */
@ApplicationModule(displayName = "Notification")
package com.aidlc.backend.notification;

import org.springframework.modulith.ApplicationModule;
