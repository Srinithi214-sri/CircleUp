package com.example.circleup.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.model.PushSubscriptionEntity;

public interface PushSubscriptionRepository extends JpaRepository<PushSubscriptionEntity, UUID> {

    Optional<PushSubscriptionEntity> findByEndpoint(String endpoint);

    List<PushSubscriptionEntity> findByUserIdIn(Collection<UUID> userIds);

    //Does nothing if the browser is already there. Two tabs can save the same browser at the same moment,
    //so "look first, then insert" would sometimes fail on the unique endpoint.
    @Transactional
    @Modifying
    @Query(value = "insert into push_subscriptions (id, user_id, endpoint, p256dh, auth) "
            + "values (:id, :userId, :endpoint, :p256dh, :auth) on conflict do nothing", nativeQuery = true)
    int insertIfNew(@Param("id") UUID id, @Param("userId") UUID userId, @Param("endpoint") String endpoint,
            @Param("p256dh") String p256dh, @Param("auth") String auth);

    @Transactional
    @Modifying
    @Query("update PushSubscriptionEntity s set s.userId = :userId, s.p256dh = :p256dh, s.auth = :auth "
            + "where s.endpoint = :endpoint")
    void updateByEndpoint(@Param("userId") UUID userId, @Param("endpoint") String endpoint,
            @Param("p256dh") String p256dh, @Param("auth") String auth);

    @Transactional
    void deleteByEndpoint(String endpoint);

    @Transactional
    void deleteByEndpointAndUserId(String endpoint, UUID userId);
}
