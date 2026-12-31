package com.example.circleup.push;

import java.math.BigInteger;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPrivateKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.circleup.dto.NotificationResponse;
import com.example.circleup.dto.PushSubscriptionRequest;
import com.example.circleup.model.Notification;
import com.example.circleup.model.PushSubscriptionEntity;
import com.example.circleup.repository.NotificationPreferencesRepository;
import com.example.circleup.repository.PushSubscriptionRepository;
import com.zerodeplibs.webpush.PushSubscription;
import com.zerodeplibs.webpush.VAPIDKeyPair;
import com.zerodeplibs.webpush.VAPIDKeyPairs;
import com.zerodeplibs.webpush.httpclient.StandardHttpClientRequestPreparer;
import com.zerodeplibs.webpush.key.PrivateKeySources;
import com.zerodeplibs.webpush.key.PublicKeySources;

import tools.jackson.databind.json.JsonMapper;

//Pop-ups that arrive even when CircleUp is closed (Web Push).
//We send the encrypted notification to the browser maker's push server, which wakes up the browser,
//which runs frontend/public/sw.js to show it. The VAPID key pair proves the message comes from us.
//Without a key pair in the settings everything here is off, and the bell works as usual.
@Service
public class WebPushService {

    public static final String CALL_TYPE = "CALL";
    static final long CALL_TTL_SECONDS = 45;

    private static final Logger log = LoggerFactory.getLogger(WebPushService.class);

    private final PushSubscriptionRepository subscriptions;
    private final NotificationPreferencesRepository preferences;
    private final HttpClient httpClient;
    private final JsonMapper jsonMapper;
    private final String subject;
    private final VAPIDKeyPair keys;

    public WebPushService(PushSubscriptionRepository subscriptions, NotificationPreferencesRepository preferences,
            HttpClient httpClient, JsonMapper jsonMapper,
            @Value("${circleup.web-push.public-key:}") String publicKey,
            @Value("${circleup.web-push.private-key:}") String privateKey,
            @Value("${circleup.web-push.subject}") String subject) {
        this.subscriptions = subscriptions;
        this.preferences = preferences;
        this.httpClient = httpClient;
        this.jsonMapper = jsonMapper;
        this.subject = subject;
        this.keys = publicKey.isBlank() || privateKey.isBlank() ? null : readKeys(publicKey, privateKey);
    }

    //What the browser needs to subscribe; null when pop-ups are not set up on this server
    public String publicKey() {
        return keys == null ? null
                : Base64.getUrlEncoder().withoutPadding().encodeToString(keys.extractPublicKeyInUncompressedForm());
    }

    //A browser belongs to whoever subscribed it last: on a shared computer, the person logged in now
    @Transactional
    public void subscribe(UUID userId, PushSubscriptionRequest request) {
        if (!PushServers.isKnown(request.endpoint())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This browser's push server is not supported");
        }
        String p256dh = request.keys().p256dh();
        String auth = request.keys().auth();
        if (subscriptions.insertIfNew(UUID.randomUUID(), userId, request.endpoint(), p256dh, auth) == 0) {
            subscriptions.updateByEndpoint(userId, request.endpoint(), p256dh, auth);
        }
    }

    public void unsubscribe(UUID userId, String endpoint) {
        subscriptions.deleteByEndpointAndUserId(endpoint, userId);
    }

    //Returns straight away: the service that caused the notification must not wait for push servers.
    //All of them are about the same group (one call to NotificationService.notifyEach).
    public void sendLater(List<Notification> notifications) {
        if (keys != null && !notifications.isEmpty()) {
            Thread.startVirtualThread(() -> {
                try {
                    send(notifications);
                } catch (RuntimeException e) {
                    //They are saved and in the bell, so only the pop-ups are lost
                    log.warn("Could not send pop-ups", e);
                }
            });
        }
    }

    //High-urgency, short-TTL push for an incoming call. Not saved in the bell, so it skips the caller,
    //anyone who turned CALL off, and anyone who muted the circle.
    public void sendCallStartedLater(UUID groupId, UUID callerId, String callerName, Set<UUID> recipients) {
        if (keys != null && !recipients.isEmpty()) {
            Set<UUID> targets = new HashSet<>(recipients);
            targets.remove(callerId);
            if (targets.isEmpty()) {
                return;
            }
            Thread.startVirtualThread(() -> {
                try {
                    sendCallStarted(groupId, callerName, targets);
                } catch (RuntimeException e) {
                    log.warn("Could not send call pop-ups for group {}", groupId, e);
                }
            });
        }
    }

    private void sendCallStarted(UUID groupId, String callerName, Set<UUID> targets) {
        Set<UUID> turnedOff = preferences.findUsersWithTypeDisabled(CALL_TYPE, targets);
        Set<UUID> muted = preferences.findUsersWhoMuted(groupId, targets);
        String name = callerName == null || callerName.isBlank() ? "Someone" : callerName;
        String payload = jsonMapper.writeValueAsString(Map.of(
                "id", "call-" + groupId,
                "type", "CALL_STARTED",
                "groupId", groupId.toString(),
                "callerName", name,
                "message", name + " is calling"));

        for (PushSubscriptionEntity subscription : subscriptions.findByUserIdIn(targets)) {
            UUID userId = subscription.getUserId();
            if (!turnedOff.contains(userId) && !muted.contains(userId)) {
                try {
                    send(subscription, payload, CALL_TTL_SECONDS, TimeUnit.SECONDS, true);
                } catch (RuntimeException e) {
                    log.warn("Could not send a call pop-up to subscription {}: {}", subscription.getId(), e.toString());
                }
            }
        }
    }

    private void send(List<Notification> notifications) {
        Map<UUID, Notification> byRecipient = notifications.stream()
                .collect(Collectors.toMap(Notification::getRecipientId, Function.identity()));
        Set<UUID> muted = preferences.findUsersWhoMuted(
                notifications.getFirst().getGroupId(), byRecipient.keySet());

        for (PushSubscriptionEntity subscription : subscriptions.findByUserIdIn(byRecipient.keySet())) {
            if (!muted.contains(subscription.getUserId())) {
                try {
                    //The same shape as GET /notifications returns
                    String payload = jsonMapper.writeValueAsString(
                            NotificationResponse.from(byRecipient.get(subscription.getUserId())));
                    //A computer that is off gets it if it comes back within a day
                    send(subscription, payload, 1, TimeUnit.DAYS, false);
                } catch (RuntimeException e) {
                    //For example keys that are not real keys: the other browsers still get theirs
                    log.warn("Could not send a pop-up to subscription {}: {}", subscription.getId(), e.toString());
                }
            }
        }
    }

    private void send(PushSubscriptionEntity subscription, String payload, long ttl, TimeUnit unit,
            boolean highUrgency) {
        PushSubscription.Keys browserKeys = new PushSubscription.Keys();
        browserKeys.setP256dh(subscription.getP256dh());
        browserKeys.setAuth(subscription.getAuth());
        PushSubscription target = new PushSubscription();
        target.setEndpoint(subscription.getEndpoint());
        target.setKeys(browserKeys);

        var builder = StandardHttpClientRequestPreparer.getBuilder()
                .pushSubscription(target)
                .vapidJWTExpiresAfter(1, TimeUnit.HOURS)
                .vapidJWTSubject(subject)
                .pushMessage(payload)
                .ttl(ttl, unit);
        builder = highUrgency ? builder.urgencyHigh() : builder.urgencyNormal();

        HttpRequest request = builder
                .build(keys)
                .toRequestBuilder()
                .timeout(Duration.ofSeconds(10))
                .build();

        httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding()).whenComplete((response, error) -> {
            if (error != null) {
                log.warn("Could not reach a push server: {}", error.toString());
            } else if (response.statusCode() == 404 || response.statusCode() == 410) {
                //Turned off in the browser, or the browser is gone
                subscriptions.deleteByEndpoint(subscription.getEndpoint());
            } else if (response.statusCode() >= 300) {
                log.warn("Push server {} answered {}", request.uri().getHost(), response.statusCode());
            }
        });
    }

    //The usual format for these keys (npx web-push generate-vapid-keys): the bare numbers, in base64url
    private static VAPIDKeyPair readKeys(String publicKey, String privateKey) {
        try {
            AlgorithmParameters curve = AlgorithmParameters.getInstance("EC");
            curve.init(new ECGenParameterSpec("secp256r1"));
            ECPrivateKey ecPrivateKey = (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(
                    new BigInteger(1, Base64.getUrlDecoder().decode(privateKey.strip())),
                    curve.getParameterSpec(ECParameterSpec.class)));
            return VAPIDKeyPairs.of(PrivateKeySources.ofECPrivateKey(ecPrivateKey),
                    PublicKeySources.ofUncompressedBytes(Base64.getUrlDecoder().decode(publicKey.strip())));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("VAPID_PUBLIC_KEY or VAPID_PRIVATE_KEY is not a valid key", e);
        }
    }
}
