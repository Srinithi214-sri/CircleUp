package com.circleup.expense_service.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

import com.circleup.expense_service.config.SecurityConfiguration;
import com.circleup.expense_service.controller.ExpenseController;
import com.circleup.expense_service.controller.SettlementController;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.service.ExpenseAccessService;
import com.circleup.expense_service.service.SettlementAccessService;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;

@WebMvcTest(controllers = {ExpenseController.class, SettlementController.class})
@Import(SecurityConfiguration.class)
class JwtSecurityTest {

    private static final String GROUP_ID = "0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69";
    private static final String ALICE = "1c7a4b63-2e3f-4d4c-9b0a-2f3e4d5c6b7a";
    private static final String BOB = "2d8b5c74-3f40-4e5d-8c1b-3a4f5e6d7c8b";

    private static final String EXPENSE_JSON = """
            {"groupId":"%s","description":"Dinner","amount":90.00,"expenseDate":"2026-11-30","paidBy":"%s",
             "splitType":"EQUAL","shares":[{"userId":"%s"},{"userId":"%s"}]}
            """.formatted(GROUP_ID, ALICE, ALICE, BOB);
    private static final String SETTLEMENT_JSON = """
            {"groupId":"%s","paidBy":"%s","paidTo":"%s","amount":10.00}
            """.formatted(GROUP_ID, BOB, ALICE);

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;

    @MockitoBean
    private ExpenseAccessService expenseService;

    @MockitoBean
    private SettlementAccessService settlementService;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** Every protected endpoint, with a body where one is required. */
    static Stream<RequestBuilder> protectedEndpoints() {
        return Stream.of(
                post("/api/expenses").contentType(MediaType.APPLICATION_JSON).content(EXPENSE_JSON),
                get("/api/expenses/expense-1"),
                get("/api/expenses/group/" + GROUP_ID),
                put("/api/expenses/expense-1").contentType(MediaType.APPLICATION_JSON).content(EXPENSE_JSON),
                delete("/api/expenses/expense-1"),
                get("/api/expenses/group/" + GROUP_ID + "/balances"),
                get("/api/expenses/group/" + GROUP_ID + "/debts"),
                post("/api/settlements").contentType(MediaType.APPLICATION_JSON).content(SETTLEMENT_JSON),
                get("/api/settlements/settlement-1"),
                get("/api/settlements/group/" + GROUP_ID),
                post("/api/settlements/settlement-1/claim"),
                post("/api/settlements/settlement-1/confirm"),
                post("/api/settlements/settlement-1/cancel"),
                patch("/api/settlements/settlement-1/status").param("status", "COMPLETED"));
    }

    private void assertUnauthorized(String authorizationHeader) throws Exception {
        mockMvc.perform(get("/api/settlements/settlement-1").header(HttpHeaders.AUTHORIZATION, authorizationHeader))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("Bearer")));
        verifyNoInteractions(expenseService, settlementService);
    }

    // ---------- valid tokens ----------

    @Nested
    class ValidToken {

        @Test
        void validRs256TokenIsAcceptedForExpenseApi() throws Exception {
            ExpenseResponse response = new ExpenseResponse();
            response.setExpenseId("expense-1");
            when(expenseService.getExpenseById(eq("expense-1"), any(Caller.class))).thenReturn(response);

            mockMvc.perform(get("/api/expenses/expense-1")
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.expenseId").value("expense-1"));

            verify(expenseService).getExpenseById(eq("expense-1"), any(Caller.class));
        }

        @Test
        void validRs256TokenIsAcceptedForSettlementApi() throws Exception {
            SettlementResponse response = new SettlementResponse();
            response.setSettlementId("settlement-1");
            response.setStatus(SettlementStatus.CLAIMED);
            when(settlementService.claimPayment(eq("settlement-1"), any(Caller.class))).thenReturn(response);

            mockMvc.perform(post("/api/settlements/settlement-1/claim")
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CLAIMED"));

            verify(settlementService).claimPayment(eq("settlement-1"), any(Caller.class));
        }

        // Older clients still send COMPLETED; the access service treats it as SETTLED
        @Test
        void validRs256TokenIsAcceptedForTheOlderStatusRoute() throws Exception {
            SettlementResponse response = new SettlementResponse();
            response.setSettlementId("settlement-1");
            response.setStatus(SettlementStatus.SETTLED);
            when(settlementService.updateSettlementStatus(
                    eq("settlement-1"), eq(SettlementStatus.COMPLETED), any(Caller.class)))
                    .thenReturn(response);

            mockMvc.perform(patch("/api/settlements/settlement-1/status")
                            .param("status", "COMPLETED")
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("SETTLED"));
        }

        @ParameterizedTest
        @MethodSource("com.circleup.expense_service.security.JwtSecurityTest#protectedEndpoints")
        void everyProtectedEndpointPassesSecurityWithValidToken(RequestBuilder request) throws Exception {
            when(expenseService.getGroupExpenses(eq(GROUP_ID), any(Pageable.class), any(Caller.class))).thenReturn(Page.empty());
            when(settlementService.getGroupSettlements(eq(GROUP_ID), any(Pageable.class), any(Caller.class))).thenReturn(Page.empty());

            mockMvc.perform(withToken(request, TestJwt.validToken()))
                    .andExpect(status().is2xxSuccessful());
        }

        @Test
        void userIdIsAvailableDuringTheRequest() throws Exception {
            AtomicReference<UUID> userId = new AtomicReference<>();
            AtomicReference<Authentication> authentication = new AtomicReference<>();
            when(settlementService.getSettlementById(eq("settlement-1"), any(Caller.class))).thenAnswer(invocation -> {
                userId.set(AuthenticatedUser.currentUserId());
                authentication.set(SecurityContextHolder.getContext().getAuthentication());
                return new SettlementResponse();
            });

            mockMvc.perform(get("/api/settlements/settlement-1")
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken())))
                    .andExpect(status().isOk());

            assertThat(userId.get()).isEqualTo(TestJwt.USER_ID);
            assertThat(authentication.get()).isInstanceOf(JwtAuthenticationToken.class);
            assertThat(authentication.get().getName()).isEqualTo(TestJwt.USER_ID.toString());
        }
    }

    // ---------- claim mapping ----------

    @Nested
    class ClaimMapping {

        @Test
        void decodedTokenKeepsAuthServiceClaims() {
            Jwt jwt = jwtDecoder.decode(TestJwt.validToken());

            assertThat(jwt.getSubject()).isEqualTo(TestJwt.EMAIL);
            assertThat(jwt.getClaimAsString("userId")).isEqualTo(TestJwt.USER_ID.toString());
            assertThat(jwt.getClaimAsString("role")).isEqualTo("MEMBER");
            assertThat(jwt.getIssuedAt()).isNotNull();
            assertThat(jwt.getExpiresAt()).isAfter(Instant.now());
            assertThat(jwt.getHeaders()).containsEntry("alg", "RS256");
        }

        @Test
        void principalNameIsUserIdNotEmail() {
            Authentication authentication =
                    jwtAuthenticationConverter.convert(jwtDecoder.decode(TestJwt.validToken()));

            assertThat(authentication.getName()).isEqualTo(TestJwt.USER_ID.toString());
            assertThat(authentication.getName()).isNotEqualTo(TestJwt.EMAIL);
        }

        // The role claim stays in the token unchanged, but no rule in this service uses it, so it
        // is no longer turned into a Spring authority. Tokens with any role are accepted the same.
        @ParameterizedTest
        @ValueSource(strings = {"MEMBER", "ADMIN"})
        void roleClaimIsKeptButNotTurnedIntoAnAuthority(String role) {
            String token = TestJwt.token(claims -> claims.claim("role", role));
            Jwt jwt = jwtDecoder.decode(token);

            Authentication authentication = jwtAuthenticationConverter.convert(jwt);

            assertThat(jwt.getClaimAsString("role")).isEqualTo(role);
            assertThat(authentication.isAuthenticated()).isTrue();
            assertThat(authentication.getName()).isEqualTo(TestJwt.USER_ID.toString());
            assertThat(roles(authentication)).isEmpty();
        }

        @Test
        void tokenWithoutRoleIsAuthenticatedWithoutAuthorities() {
            String token = TestJwt.token(claims -> claims.claim("role", null));

            Authentication authentication = jwtAuthenticationConverter.convert(jwtDecoder.decode(token));

            assertThat(authentication.isAuthenticated()).isTrue();
            assertThat(roles(authentication)).isEmpty();
        }

        @Test
        void authenticatedUserHelperReadsUserIdFromContext() {
            SecurityContextHolder.getContext().setAuthentication(
                    jwtAuthenticationConverter.convert(jwtDecoder.decode(TestJwt.validToken())));

            assertThat(AuthenticatedUser.currentUserId()).isEqualTo(TestJwt.USER_ID);
        }
    }

    // ---------- rejected tokens ----------

    @Nested
    class RejectedTokens {

        @ParameterizedTest
        @MethodSource("com.circleup.expense_service.security.JwtSecurityTest#protectedEndpoints")
        void missingTokenIsRejectedOnEveryProtectedEndpoint(RequestBuilder request) throws Exception {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));

            verifyNoInteractions(expenseService, settlementService);
        }

        @Test
        void expiredTokenIsRejected() throws Exception {
            Instant past = Instant.now().minusSeconds(600);
            String token = TestJwt.token(claims -> claims
                    .issueTime(Date.from(past.minusSeconds(3600)))
                    .expirationTime(Date.from(past)));

            assertUnauthorized(TestJwt.bearer(token));
            mockMvc.perform(get("/api/settlements/settlement-1").header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("expired")));
        }

        @Test
        void tokenWithoutExpiryIsRejected() throws Exception {
            assertUnauthorized(TestJwt.bearer(TestJwt.token(claims -> claims.expirationTime(null))));
        }

        @Test
        void tokenSignedWithDifferentKeyIsRejected() throws Exception {
            assertUnauthorized(TestJwt.bearer(TestJwt.tokenSignedWith(TestJwt.OTHER_KEYS.getPrivate())));
        }

        @Test
        void tamperedPayloadIsRejected() throws Exception {
            String[] valid = TestJwt.validToken().split("\\.");
            String[] otherUser = TestJwt.token(claims -> claims
                    .claim("userId", UUID.randomUUID().toString())).split("\\.");
            // original header and signature, someone else's payload
            String tampered = valid[0] + "." + otherUser[1] + "." + valid[2];

            assertUnauthorized(TestJwt.bearer(tampered));
        }

        @Test
        void hs256TokenIsRejected() throws Exception {
            assertUnauthorized(TestJwt.bearer(TestJwt.hs256Token()));
        }

        @Test
        void unsignedAlgNoneTokenIsRejected() throws Exception {
            String unsigned = new PlainJWT(new JWTClaimsSet.Builder()
                    .subject(TestJwt.EMAIL)
                    .claim("userId", TestJwt.USER_ID.toString())
                    .claim("role", "MEMBER")
                    .expirationTime(Date.from(Instant.now().plusSeconds(3600)))
                    .build()).serialize();

            assertUnauthorized(TestJwt.bearer(unsigned));
        }

        @Test
        void missingUserIdIsRejected() throws Exception {
            assertUnauthorized(TestJwt.bearer(TestJwt.token(claims -> claims.claim("userId", null))));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "not-a-uuid", "12345", "1-1-1-1-1", "3f2b8c1e4d5a4e6f9a7b1c2d3e4f5a6b"})
        void malformedUserIdIsRejected(String userId) throws Exception {
            assertUnauthorized(TestJwt.bearer(TestJwt.token(claims -> claims.claim("userId", userId))));
        }

        @Test
        void nonStringUserIdIsRejected() throws Exception {
            assertUnauthorized(TestJwt.bearer(TestJwt.token(claims -> claims.claim("userId", 42))));
        }

        @ParameterizedTest
        @ValueSource(strings = {"Bearer not-a-jwt", "Bearer ", "Bearer a.b.c"})
        void malformedTokenIsRejected(String header) throws Exception {
            mockMvc.perform(get("/api/settlements/settlement-1").header(HttpHeaders.AUTHORIZATION, header))
                    .andExpect(status().isUnauthorized());
            verifyNoInteractions(settlementService);
        }

        @Test
        void nonBearerSchemeIsRejected() throws Exception {
            mockMvc.perform(get("/api/settlements/settlement-1").header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz"))
                    .andExpect(status().isUnauthorized());
            verifyNoInteractions(settlementService);
        }

        @Test
        void decoderRejectsExpiredTokenDirectly() {
            Instant past = Instant.now().minusSeconds(600);
            String token = TestJwt.token(claims -> claims
                    .issueTime(Date.from(past.minusSeconds(3600)))
                    .expirationTime(Date.from(past)));

            org.assertj.core.api.Assertions.assertThatThrownBy(() -> jwtDecoder.decode(token))
                    .isInstanceOf(JwtValidationException.class)
                    .hasMessageContaining("expired");
        }
    }

    // ---------- public docs ----------

    @Nested
    class PublicPaths {

        @ParameterizedTest
        @ValueSource(strings = {"/v3/api-docs", "/swagger-ui/index.html", "/swagger-ui.html"})
        void openApiAndSwaggerPathsDoNotRequireToken(String path) throws Exception {
            // springdoc is not loaded in this MVC slice, so we only check security lets the request through
            mockMvc.perform(get(path))
                    .andExpect(status().is(not(401)));
        }

        @Test
        void otherPathsStillRequireToken() throws Exception {
            mockMvc.perform(get("/anything-else"))
                    .andExpect(status().isUnauthorized());
        }
    }

    /**
     * Role authorities only. Spring Security 7 also adds a FACTOR_BEARER authority to
     * every bearer-token authentication; that is not a role.
     */
    private static List<String> roles(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_"))
                .toList();
    }

    private static RequestBuilder withToken(RequestBuilder request, String token) {
        return servletContext -> {
            var built = request.buildRequest(servletContext);
            built.addHeader(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token));
            return built;
        };
    }
}
