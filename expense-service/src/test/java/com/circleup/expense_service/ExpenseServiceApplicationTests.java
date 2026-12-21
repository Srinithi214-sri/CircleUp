package com.circleup.expense_service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.circleup.expense_service.security.TestJwt;

@SpringBootTest
class ExpenseServiceApplicationTests {

	// The app now needs a JWT public key to start; use the test-only one
	@DynamicPropertySource
	static void jwtPublicKey(DynamicPropertyRegistry registry) {
		TestJwt.registerPublicKey(registry);
	}

	@Test
	void contextLoads() {
	}

}
