package com.aidlc.backend.userorg.api;

import com.aidlc.backend.platform.security.Role;
import java.util.UUID;

public record MemberView(UUID userId, String email, String displayName, Role role) {
}
