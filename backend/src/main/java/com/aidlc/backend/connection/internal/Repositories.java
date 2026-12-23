package com.aidlc.backend.connection.internal;

import com.aidlc.contracts.connection.ConnectionProvider;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface ConnectionRepository extends JpaRepository<Connection, UUID> {

    @Query("select c from Connection c where c.orgId = :orgId and c.provider = :provider")
    Optional<Connection> find(UUID orgId, ConnectionProvider provider);

    @Query("select c from Connection c where c.orgId = :orgId order by c.provider")
    List<Connection> findByOrg(UUID orgId);
}

interface OAuthStateRepository extends JpaRepository<OAuthState, String> {

    @Modifying
    @Query("delete from OAuthState s where s.expiresAt < :now")
    int deleteExpired(Instant now);
}
