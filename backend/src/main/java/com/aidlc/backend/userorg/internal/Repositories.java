package com.aidlc.backend.userorg.internal;

import com.aidlc.backend.platform.security.Role;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface OrgRepository extends JpaRepository<Org, UUID> {
}

interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    Optional<AppUser> findByEmail(String email);
}

interface MembershipRepository extends JpaRepository<Membership, Membership.Key> {

    @Query("select m from Membership m where m.id.userId = :userId")
    List<Membership> findByUserId(UUID userId);

    @Query("select m from Membership m where m.id.orgId = :orgId order by m.createdAt")
    List<Membership> findByOrgId(UUID orgId);

    @Query("select m from Membership m where m.id.orgId = :orgId and m.role in :roles order by m.createdAt")
    List<Membership> findByOrgIdAndRoleIn(UUID orgId, Collection<Role> roles);

    @Query("select count(m) from Membership m where m.id.orgId = :orgId and m.role = :role")
    long countByOrgIdAndRole(UUID orgId, Role role);
}

interface OrgQuotaRepository extends JpaRepository<OrgQuota, UUID> {
}
