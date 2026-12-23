package com.aidlc.backend.userorg.internal;

import com.aidlc.backend.platform.security.Role;
import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.backend.userorg.api.MemberView;
import com.aidlc.backend.userorg.api.OrgQuotaView;
import com.aidlc.backend.userorg.api.UserOrgApi;
import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class UserOrgService implements UserOrgApi {

    record SignupResult(UUID orgId, UUID userId) {
    }

    private final OrgRepository orgs;
    private final AppUserRepository users;
    private final MembershipRepository memberships;
    private final OrgQuotaRepository quotas;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokens;
    private final Clock clock;

    UserOrgService(OrgRepository orgs, AppUserRepository users, MembershipRepository memberships,
            OrgQuotaRepository quotas, PasswordEncoder passwordEncoder, TokenService tokens, Clock clock) {
        this.orgs = orgs;
        this.users = users;
        this.memberships = memberships;
        this.quotas = quotas;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.clock = clock;
    }

    /** Tạo org mới cùng user đầu tiên (ADMIN) và hạn mức mặc định. */
    @Transactional
    SignupResult signup(String orgName, String email, String displayName, String password) {
        String normalized = AppUser.normalizeEmail(email);
        if (users.findByEmail(normalized).isPresent()) {
            throw ApiException.conflict("email already registered; ask an org admin to add you");
        }
        var now = clock.instant();
        var org = orgs.save(new Org(UUID.randomUUID(), orgName.trim(), now));
        var user = users.save(new AppUser(UUID.randomUUID(), normalized, displayName.trim(),
                passwordEncoder.encode(password), now));
        memberships.save(new Membership(org.id(), user.id(), Role.ADMIN, now));
        quotas.save(OrgQuota.defaults(org.id(), now));
        return new SignupResult(org.id(), user.id());
    }

    /**
     * Đổi email + mật khẩu lấy JWT của một org. User thuộc nhiều org phải chỉ rõ {@code orgId}.
     * Sai thông tin → 401 chung, không tiết lộ email có tồn tại hay không.
     */
    @Transactional(readOnly = true)
    TokenService.IssuedToken token(String email, String password, UUID orgId) {
        var user = users.findByEmail(AppUser.normalizeEmail(email))
                .filter(u -> passwordEncoder.matches(password, u.passwordHash()))
                .orElseThrow(() -> ApiException.unauthorized("invalid email or password"));
        List<Membership> ms = memberships.findByUserId(user.id());
        Membership m;
        if (orgId != null) {
            m = ms.stream().filter(x -> x.orgId().equals(orgId)).findFirst()
                    .orElseThrow(() -> ApiException.unauthorized("invalid email or password"));
        } else if (ms.size() == 1) {
            m = ms.get(0);
        } else if (ms.isEmpty()) {
            throw ApiException.forbidden("user is not a member of any org");
        } else {
            throw ApiException.badRequest("user belongs to several orgs; orgId is required");
        }
        return tokens.issue(user.id(), user.email(), m.orgId(), m.role());
    }

    @Transactional(readOnly = true)
    OrgSummary org(UUID orgId) {
        var org = orgs.findById(orgId).orElseThrow(() -> ApiException.notFound("org not found"));
        return new OrgSummary(org.id(), org.name(), org.createdAt());
    }

    record OrgSummary(UUID id, String name, java.time.Instant createdAt) {
    }

    /**
     * Thêm thành viên. Email đã có tài khoản → chỉ thêm membership (bỏ qua mật khẩu);
     * chưa có → tạo tài khoản, khi đó bắt buộc có mật khẩu.
     */
    @Transactional
    MemberView addMember(UUID orgId, String email, String displayName, String password, Role role) {
        String normalized = AppUser.normalizeEmail(email);
        var now = clock.instant();
        AppUser user = users.findByEmail(normalized).orElseGet(() -> {
            if (password == null || password.length() < 8) {
                throw ApiException.badRequest("password (>= 8 chars) is required for a new user");
            }
            String name = displayName == null || displayName.isBlank() ? normalized : displayName.trim();
            return users.save(new AppUser(UUID.randomUUID(), normalized, name, passwordEncoder.encode(password), now));
        });
        if (memberships.existsById(new Membership.Key(orgId, user.id()))) {
            throw ApiException.conflict("user is already a member of this org");
        }
        memberships.save(new Membership(orgId, user.id(), role, now));
        return new MemberView(user.id(), user.email(), user.displayName(), role);
    }

    @Transactional
    MemberView changeRole(UUID orgId, UUID userId, Role role) {
        var m = memberships.findById(new Membership.Key(orgId, userId))
                .orElseThrow(() -> ApiException.notFound("member not found"));
        if (m.role() == Role.ADMIN && role != Role.ADMIN) {
            ensureAnotherAdmin(orgId);
        }
        m.changeRole(role);
        var user = users.findById(userId).orElseThrow();
        return new MemberView(userId, user.email(), user.displayName(), role);
    }

    @Transactional
    void removeMember(UUID orgId, UUID userId) {
        var m = memberships.findById(new Membership.Key(orgId, userId))
                .orElseThrow(() -> ApiException.notFound("member not found"));
        if (m.role() == Role.ADMIN) {
            ensureAnotherAdmin(orgId);
        }
        memberships.delete(m);
    }

    private void ensureAnotherAdmin(UUID orgId) {
        if (memberships.countByOrgIdAndRole(orgId, Role.ADMIN) <= 1) {
            throw ApiException.conflict("an org must keep at least one admin");
        }
    }

    @Transactional
    OrgQuotaView updateQuota(UUID orgId, int maxActiveJobs, int maxJobsPerMonth, Integer gpuMinutesPerMonth) {
        var q = quotas.findById(orgId).orElseGet(() -> OrgQuota.defaults(orgId, clock.instant()));
        q.update(maxActiveJobs, maxJobsPerMonth, gpuMinutesPerMonth, clock.instant());
        return toView(quotas.save(q));
    }

    // ---- UserOrgApi ----

    @Override
    @Transactional(readOnly = true)
    public OrgQuotaView quota(UUID orgId) {
        return quotas.findById(orgId).map(UserOrgService::toView)
                .orElseThrow(() -> ApiException.notFound("org not found"));
    }

    @Override
    @Transactional(readOnly = true)
    public List<MemberView> members(UUID orgId, Set<Role> roles) {
        List<Membership> ms = roles == null || roles.isEmpty()
                ? memberships.findByOrgId(orgId)
                : memberships.findByOrgIdAndRoleIn(orgId, EnumSet.copyOf(roles));
        Map<UUID, AppUser> byId = users.findAllById(ms.stream().map(Membership::userId).toList()).stream()
                .collect(Collectors.toMap(AppUser::id, Function.identity()));
        return ms.stream()
                .map(m -> {
                    var u = byId.get(m.userId());
                    return new MemberView(u.id(), u.email(), u.displayName(), m.role());
                })
                .toList();
    }

    private static OrgQuotaView toView(OrgQuota q) {
        return new OrgQuotaView(q.orgId(), q.maxActiveJobs(), q.maxJobsPerMonth(), q.gpuMinutesPerMonth());
    }
}
