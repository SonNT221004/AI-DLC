/**
 * Hạ tầng dùng chung cho mọi module nghiệp vụ: bảo mật (JWT), xử lý lỗi REST, migration theo schema.
 * Không chứa logic nghiệp vụ. Là module OPEN: module khác được dùng mọi kiểu bên trong.
 */
@ApplicationModule(displayName = "Platform", type = ApplicationModule.Type.OPEN)
package com.aidlc.backend.platform;

import org.springframework.modulith.ApplicationModule;
