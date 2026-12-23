package com.aidlc.backend.platform.security;

/**
 * Vai trò của user trong một org. Một membership có đúng một role.
 * <ul>
 *   <li>ADMIN: mọi quyền trong org (thành viên, quota, kết nối, dự án, duyệt)</li>
 *   <li>MEMBER: tạo/sửa dự án, start job, hủy job do mình start</li>
 *   <li>REVIEWER: duyệt tài liệu, review PR, xử lý job BLOCKED</li>
 * </ul>
 */
public enum Role {
    ADMIN,
    MEMBER,
    REVIEWER
}
