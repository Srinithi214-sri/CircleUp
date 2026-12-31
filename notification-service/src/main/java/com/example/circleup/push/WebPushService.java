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
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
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

import jakarta.annotation.PreDestroy;

//Pop-ups that arrive even when CircleUp is closed (Web Push).
//We send the encrypted notification to the browser maker's push server, which wakes up the browser,
//which runs frontend/public/sw.js to show it. The VAPID key pair proves the message comes from us.
//Without a key pair in the settings everything here is off, and the bell works as usual.
@Service
public class WebPushService {

    public static final String CALL_TYPE = "CALL";
    static final long CALL_TTL_SECONDS = 45;
    private static final String CHAT_TYPE = "CHAT";
    private static final Duration A_DAY = Duration.ofDays(1);
    private static final int MAX_ATTEMPTS = 3;

    private static final Logger log = LoggerFactory.getLogger(WebPushService.class);

    private final PushSubscriptionRepository subscriptions;
    private final NotificationPreferencesRepository preferences;
    private final HttpClient httpClient;
    private final JsonMapper jsonMapper;
    private final String subject;
    private final VAPIDKeyPair keys;
    private final Duration retryDelay;

    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();
    //At most this many requests at the same time, or a few big groups could use up all network connections
    private final Semaphore atOnce = new Semaphore(100);

    public WebPushService(PushSubscriptionRepository subscriptions, NotificationPreferencesRepository preferences,
            HttpClient httpClient, JsonMapper jsonMapper,
            @Value("${circleup.web-push.public-key:}") String publicKey,
            @Value("${circleup.web-push.private-key:}") String privateKey,
            @Value("${circleup.web-push.subject}") String subject,
            @Value("${circleup.web-push.retry-delay:2s}") Duration retryDelay) {
        this.subscriptions = subscriptions;
        this.preferences = preferences;
        this.httpClient = httpClient;
        this.jsonMapper = jsonMapper;
        this.subject = subject;
        this.retryDelay = retryDelay;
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

    //False when no VAPID keys are set: then nothing is ever sent
    public boolean isOn() {
        return keys != null;
    }

    //Returns straight away: the service that caused the notification must not wait for push servers.
    //All of them are about the same group (one call to NotificationService.notifyEach).
    public void sendLater(List<Notification> notifications) {
        if (keys != null && !notifications.isEmpty()) {
            //They are saved and in the bell, so if this goes wrong only the pop-ups are lost
            inBackground(() -> sendSaved(notifications));
        }
    }

    //High-urgency, short-TTL push for an incoming call. Not saved in the bell, so it skips the caller,
    //anyone who turned CALL off, and anyone who muted the circle. callId is null for a circle's own call.
    public void sendCallStartedLater(UUID groupId, String callId, UUID callerId, String callerName,
            Set<UUID> recipients) {
        Set<UUID> targets = new HashSet<>(recipients);
        targets.remove(callerId);
        if (keys == null || targets.isEmpty()) {
            return;
        }
        String name = callerName == null || callerName.isBlank() ? "Someone" : callerName;
        Map<String, String> message = new HashMap<>(Map.of(
                "id", "call-" + (callId == null ? groupId : callId),
                "type", "CALL_STARTED",
                "groupId", groupId.toString(),
                "callerName", name,
                "message", name + " is calling"));
        if (callId != null) {
            message.put("callId", callId);
        }
        inBackground(() -> sendToMany(CALL_TYPE, groupId, targets, message, Duration.ofSeconds(CALL_TTL_SECONDS), true));
    }

    //A chat message, for people who are not looking at the chat. The id is the same for every message in the
    //circle, so a busy chat replaces its own pop-up instead of filling the screen.
    public void sendChatMessageLater(UUID groupId, String senderName, String preview, Set<UUID> recipients) {
        if (keys == null || recipients.isEmpty()) {
            return;
        }
        Map<String, String> message = Map.of(
                "id", "chat-" + groupId,
                "type", CHAT_TYPE,
                "groupId", groupId.toString(),
                "message", senderName + ": " + preview);
        inBackground(() -> sendToMany(CHAT_TYPE, groupId, recipients, message, A_DAY, false));
    }

    //The same message to several people, except those who turned the type off or muted the circle
    private void sendToMany(String type, UUID groupId, Set<UUID> targets, Map<String, String> message, Duration ttl,
            boolean highUrgency) {
        Set<UUID> skip = new HashSet<>(preferences.findUsersWithTypeDisabled(type, targets));
        skip.addAll(preferences.findUsersWhoMuted(groupId, targets));
        String payload = jsonMapper.writeValueAsString(message);
        sendAll(subscriptions.findByUserIdIn(targets).stream()
                .filter(subscription -> !skip.contains(subscription.getUserId())).toList(),
                subscription -> payload, ttl, highUrgency);
    }

    private void sendSaved(List<Notification> notifications) {
        Map<UUID, Notification> byRecipient = notifications.stream()
                .collect(Collectors.toMap(Notification::getRecipientId, Function.identity()));
        Set<UUID> muted = preferences.findUsersWhoMuted(
                notifications.getFirst().getGroupId(), byRecipient.keySet());
        //The same shape as GET /notifications returns.
        //A computer that is off gets it if it comes back within a day.
        sendAll(subscriptions.findByUserIdIn(byRecipient.keySet()).stream()
                .filter(subscription -> !muted.contains(subscription.getUserId())).toList(),
                subscription -> jsonMapper.writeValueAsString(
                        NotificationResponse.from(byRecipient.get(subscription.getUserId()))), A_DAY, false);
    }

    //All browsers at the same time, each on its own virtual thread; returns when every one is done
    private void sendAll(List<PushSubscriptionEntity> browsers, Function<PushSubscriptionEntity, String> payload,
            Duration ttl, boolean highUrgency) {
        try (ExecutorService each = Executors.newVirtualThreadPerTaskExecutor()) {
            for (PushSubscriptionEntity browser : browsers) {
                each.execute(() -> {
                    try {
                        deliver(browser, payload.apply(browser), ttl, highUrgency);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt(); //This service is stopping
                    } catch (RuntimeException e) {
                        //For example keys that are not real keys: the other browsers still get theirs
                        log.warn("Could not send a pop-up to subscription {}: {}", browser.getId(), e.toString());
                    }
                });
            }
        }
    }

    //Sends one pop-up. When the push server is busy or does not answer, tries again twice, waiting longer each time.
    private void deliver(PushSubscriptionEntity browser, String payload, Duration ttl, boolean highUrgency)
            throws InterruptedException {
        Instant expires = Instant.now().plus(ttl);
        for (int attempt = 1; ; attempt++) {
            HttpRequest request = request(browser, payload, Duration.between(Instant.now(), expires), highUrgency);
            Integer status = null;
            String problem;
            atOnce.acquire();
            try {
                status = httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding()).get().statusCode();
                problem = "answered " + status;
            } catch (ExecutionException e) {
                problem = "could not be reached: " + e.getCause();
            } finally {
                atOnce.release();
            }

            if (status != null && status < 300) {
                return;
            }
            if (status != null && (status == 404 || status == 410)) {
                //Turned off in the browser, or the browser is gone
                subscriptions.deleteByEndpoint(browser.getEndpoint());
                return;
            }
            boolean mayWorkLater = status == null || status == 429 || status >= 500;
            Duration wait = retryDelay.multipliedBy(attempt == 1 ? 1 : 5);
            if (!mayWorkLater || attempt == MAX_ATTEMPTS || Instant.now().plus(wait).isAfter(expires)) {
                log.warn("Push server {} {}; giving up on this pop-up", request.uri().getHost(), problem);
                return;
            }
            Thread.sleep(wait);
        }
    }

    private HttpRequest request(PushSubscriptionEntity subscription, String payload, Duration ttl, boolean highUrgency) {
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
                //Rounded up, or 44.99 seconds would become 44
                .ttl(Math.max(1, ttl.plusMillis(999).toSeconds()), TimeUnit.SECONDS);
        builder = highUrgency ? builder.urgencyHigh() : builder.urgencyNormal();

        return builder
                .build(keys)
                .toRequestBuilder()
                .timeout(Duration.ofSeconds(10))
                .build();
    }

    private void inBackground(Runnable task) {
        try {
            background.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    log.warn("Could not send pop-ups", e);
                }
            });
        } catch (RejectedExecutionException e) {
            log.warn("Not sending pop-ups: the service is stopping");
        }
    }

    //On a restart, pop-ups that are on their way get a few seconds to finish
    @PreDestroy
    void stop() throws InterruptedException {
        background.shutdown();
        if (!background.awaitTermination(10, TimeUnit.SECONDS)) {
            background.shutdownNow();
        }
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
