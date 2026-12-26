package com.circleup.location_service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.circleup.location_service.controller.TestJwt;

@SpringBootTest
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
