package com.circleup.expense_service.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;

import com.circleup.expense_service.config.SecurityConfiguration;

/**
 * For controller tests that check API behaviour rather than security: loads the real
 * security configuration and sends a valid bearer token with every MockMvc request.
 * Security failures themselves are tested in JwtSecurityTest.
 */
@TestConfiguration
@Import(SecurityConfiguration.class)
public class AuthenticatedRequests {

    @Bean
    MockMvcBuilderCustomizer validBearerTokenByDefault() {
        return builder -> builder.defaultRequest(
                get("/").header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken())));
    }
}
