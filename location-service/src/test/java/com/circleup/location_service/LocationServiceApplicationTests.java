package com.circleup.location_service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.circleup.location_service.controller.TestJwt;

// The group-events reader is off: it would create a consumer group on the real shared stream
@SpringBootTest(properties = "location.group-events.enabled=false")
class LocationServiceApplicationTests {

	// Use the test public key, so the context does not depend on the real key file in demo/secrets
	@DynamicPropertySource
	static void jwtPublicKey(DynamicPropertyRegistry registry) {
		TestJwt.registerPublicKey(registry);
	}

	// Checks that the application context starts
	@Test
	void contextLoads() {
	}

}
