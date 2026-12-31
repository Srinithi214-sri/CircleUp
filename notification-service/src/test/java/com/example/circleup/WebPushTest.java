package com.example.circleup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigInteger;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.circleup.model.Notification;
import com.example.circleup.push.WebPushService;
import com.example.circleup.repository.PushSubscriptionRepository;

//Subscribes browsers over REST, and catches what would be sent to the push servers
class WebPushTest extends IntegrationTest {

	private static final KeyPair VAPID = newEcKeyPair();
	private static final String BROWSER_KEY = publicKey(newEcKeyPair());
	private static final String BROWSER_AUTH = base64(new byte[16]);

	private final UUID ravi = UUID.randomUUID();
	private final UUID meera = UUID.randomUUID();
	private final UUID groupId = UUID.randomUUID();
	private final String endpoint = "https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID();

	@MockitoBean
	private HttpClient httpClient;

	@Autowired
	private WebPushService webPushService;

	@Autowired
	private PushSubscriptionRepository subscriptions;

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		registry.add("circleup.web-push.public-key", () -> publicKey(VAPID));
		registry.add("circleup.web-push.retry-delay", () -> "50ms");
		registry.add("circleup.web-push.private-key",
				() -> base64(fixed(((ECPrivateKey) VAPID.getPrivate()).getS())));
	}

	@Test
	void sendsAnEncryptedMessageToTheRecipientsBrowser() throws Exception {
		pushServerAnswers(201);
		mockMvc.perform(as(ravi, get("/notifications/push/public-key")))
				.andExpect(jsonPath("$.publicKey").value(publicKey(VAPID)));
		subscribe(ravi, endpoint).andExpect(status().isNoContent());

		webPushService.sendLater(List.of(notificationFor(ravi), notificationFor(meera)));

		ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
		verify(httpClient, timeout(5000)).sendAsync(sent.capture(), any());
		assertThat(sent.getValue().uri().toString()).isEqualTo(endpoint);
		assertThat(sent.getValue().headers().firstValue("Content-Encoding")).hasValue("aes128gcm");
		assertThat(sent.getValue().headers().firstValue("Authorization").orElseThrow()).startsWith("vapid t=");
	}

	@Test
	void sendsNothingForAMutedGroup() throws Exception {
		subscribe(ravi, endpoint);
		mockMvc.perform(as(ravi, put("/notifications/preferences/muted-groups/" + groupId)));

		webPushService.sendLater(List.of(notificationFor(ravi)));

		verify(httpClient, after(1000).never()).sendAsync(any(), any());
	}

	@Test
	void sendsHighUrgencyShortTtlPushForCalls() throws Exception {
		pushServerAnswers(201);
		subscribe(ravi, endpoint).andExpect(status().isNoContent());

		webPushService.sendCallStartedLater(groupId, null, meera, "Meera", Set.of(ravi, meera));

		ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
		verify(httpClient, timeout(5000)).sendAsync(sent.capture(), any());
		assertThat(sent.getValue().uri().toString()).isEqualTo(endpoint);
		assertThat(sent.getValue().headers().firstValue("Urgency")).hasValue("high");
		assertThat(sent.getValue().headers().firstValue("TTL")).hasValue("45");
		assertThat(sent.getValue().headers().firstValue("Content-Encoding")).hasValue("aes128gcm");
		assertThat(sent.getValue().headers().firstValue("Authorization").orElseThrow()).startsWith("vapid t=");
	}

	@Test
	void skipsCallPushWhenCallsAreDisabledOrGroupIsMuted() throws Exception {
		subscribe(ravi, endpoint).andExpect(status().isNoContent());
		mockMvc.perform(as(ravi, put("/notifications/preferences/disabled-types"))
				.content("{\"disabledTypes\": [\"CALL\"]}")).andExpect(status().isOk());

		webPushService.sendCallStartedLater(groupId, null, meera, "Meera", Set.of(ravi));
		verify(httpClient, after(500).never()).sendAsync(any(), any());

		mockMvc.perform(as(ravi, put("/notifications/preferences/disabled-types"))
				.content("{\"disabledTypes\": []}")).andExpect(status().isOk());
		mockMvc.perform(as(ravi, put("/notifications/preferences/muted-groups/" + groupId)))
				.andExpect(status().isNoContent());

		webPushService.sendCallStartedLater(groupId, null, meera, "Meera", Set.of(ravi));
		verify(httpClient, after(500).never()).sendAsync(any(), any());
	}

	@Test
	void sendsChatMessagesOnlyToThoseWhoWantThem() throws Exception {
		pushServerAnswers(201);
		subscribe(ravi, endpoint).andExpect(status().isNoContent());

		webPushService.sendChatMessageLater(groupId, "Meera", "See you at 7", Set.of(ravi));
		verify(httpClient, timeout(5000)).sendAsync(any(), any());

		mockMvc.perform(as(ravi, put("/notifications/preferences/disabled-types"))
				.content("{\"disabledTypes\": [\"CHAT\"]}")).andExpect(status().isOk());
		webPushService.sendChatMessageLater(groupId, "Meera", "Hello?", Set.of(ravi));
		verify(httpClient, after(500).times(1)).sendAsync(any(), any());
	}

	@Test
	void triesAgainWhenThePushServerIsBusyButNotForever() throws Exception {
		pushServerAnswers(503);
		subscribe(ravi, endpoint);

		webPushService.sendLater(List.of(notificationFor(ravi)));

		verify(httpClient, after(1500).times(3)).sendAsync(any(), any());
		assertThat(subscriptions.findByEndpoint(endpoint)).isPresent();
	}

	@Test
	void doesNotRepeatARefusedPopUp() throws Exception {
		pushServerAnswers(400);
		subscribe(ravi, endpoint);

		webPushService.sendLater(List.of(notificationFor(ravi)));

		verify(httpClient, after(1000).times(1)).sendAsync(any(), any());
	}

	@Test
	void forgetsABrowserThatIsGone() throws Exception {
		pushServerAnswers(410);
		subscribe(ravi, endpoint);

		webPushService.sendLater(List.of(notificationFor(ravi)));

		verify(httpClient, timeout(5000)).sendAsync(any(), any());
		for (int i = 0; i < 50 && subscriptions.findByEndpoint(endpoint).isPresent(); i++) {
			Thread.sleep(50);
		}
		assertThat(subscriptions.findByEndpoint(endpoint)).isEmpty();
	}

	@Test
	void aBrowserBelongsToWhoeverSubscribedLast() throws Exception {
		subscribe(ravi, endpoint);
		subscribe(meera, endpoint).andExpect(status().isNoContent());
		assertThat(subscriptions.findByEndpoint(endpoint).orElseThrow().getUserId()).isEqualTo(meera);

		//Ravi can't turn off what is now Meera's
		unsubscribe(ravi);
		assertThat(subscriptions.findByEndpoint(endpoint)).isPresent();
		unsubscribe(meera);
		assertThat(subscriptions.findByEndpoint(endpoint)).isEmpty();
	}

	@Test
	void onlyAcceptsRealPushServers() throws Exception {
		for (String address : List.of("http://fcm.googleapis.com/x", "https://localhost/x",
				"https://group-service:8082/x", "https://fcm.googleapis.com.evil.example/x",
				"https://evilfcm.googleapis.com/x", "https://fcm.googleapis.com:8443/x",
				"https://fcm.googleapis.com@evil.example/x", "not a url")) {
			subscribe(ravi, address).andExpect(status().isBadRequest());
		}
		subscribe(ravi, "https://updates.push.services.mozilla.com/" + UUID.randomUUID())
				.andExpect(status().isNoContent());
		verify(httpClient, never()).sendAsync(any(), any());
	}

	private ResultActions subscribe(UUID user, String address) throws Exception {
		return mockMvc.perform(as(user, put("/notifications/push/subscription")).content("""
				{"endpoint": "%s", "expirationTime": null, "keys": {"p256dh": "%s", "auth": "%s"}}
				""".formatted(address, BROWSER_KEY, BROWSER_AUTH)));
	}

	private void unsubscribe(UUID user) throws Exception {
		mockMvc.perform(as(user, delete("/notifications/push/subscription"))
				.content("{\"endpoint\": \"" + endpoint + "\"}")).andExpect(status().isNoContent());
	}

	private static MockHttpServletRequestBuilder as(UUID user, MockHttpServletRequestBuilder request) {
		return request.header("Authorization", "Bearer " + token(user)).contentType(MediaType.APPLICATION_JSON);
	}

	@SuppressWarnings("unchecked")
	private void pushServerAnswers(int status) {
		HttpResponse<Void> response = mock(HttpResponse.class);
		when(response.statusCode()).thenReturn(status);
		when(httpClient.<Void>sendAsync(any(), any())).thenReturn(CompletableFuture.completedFuture(response));
	}

	private Notification notificationFor(UUID recipient) {
		Notification notification = new Notification();
		notification.setId(UUID.randomUUID());
		notification.setRecipientId(recipient);
		notification.setSenderId(UUID.randomUUID());
		notification.setGroupId(groupId);
		notification.setType("EXPENSE");
		notification.setMessage("New expense: Dinner (90.00)");
		notification.setCreatedAt(Instant.now());
		return notification;
	}

	private static KeyPair newEcKeyPair() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
			generator.initialize(new ECGenParameterSpec("secp256r1"));
			return generator.generateKeyPair();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	//0x04, then x and y, 32 bytes each
	private static String publicKey(KeyPair keys) {
		ECPublicKey key = (ECPublicKey) keys.getPublic();
		byte[] bytes = new byte[65];
		bytes[0] = 4;
		System.arraycopy(fixed(key.getW().getAffineX()), 0, bytes, 1, 32);
		System.arraycopy(fixed(key.getW().getAffineY()), 0, bytes, 33, 32);
		return base64(bytes);
	}

	private static byte[] fixed(BigInteger number) {
		byte[] raw = number.toByteArray();
		byte[] bytes = new byte[32];
		int length = Math.min(raw.length, 32);
		System.arraycopy(raw, raw.length - length, bytes, 32 - length, length);
		return bytes;
	}

	private static String base64(byte[] bytes) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}
}
