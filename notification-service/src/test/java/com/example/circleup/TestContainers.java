package com.example.circleup;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

//A throwaway PostgreSQL (and, for the tests that need it, Valkey) in Docker, shared by all test classes.
//Testcontainers removes them when the tests are done.
public final class TestContainers {

	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

	static {
		POSTGRES.start();
	}

	private TestContainers() {
	}

	public static void useDatabase(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	public static GenericContainer<?> newValkey() {
		return new GenericContainer<>("valkey/valkey:8-alpine").withExposedPorts(6379);
	}
}
