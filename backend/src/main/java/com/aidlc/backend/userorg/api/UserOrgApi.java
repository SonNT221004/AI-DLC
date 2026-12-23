package com.aidlc.backend.userorg.api;

import com.aidlc.backend.platform.security.Role;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Những gì module khác được hỏi module User / Org. */
public interface UserOrgApi {

    /** Hạn mức của org (Project kiểm tra trước khi start job). */
    OrgQuotaView quota(UUID orgId);

    /** Thành viên có một trong các role (Notification tìm người nhận). Rỗng = mọi thành viên. */
    List<MemberView> members(UUID orgId, Set<Role> roles);
}
