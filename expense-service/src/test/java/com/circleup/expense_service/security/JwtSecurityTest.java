package com.circleup.expense_service.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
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

import com.circleup.expense_service.client.GroupAccess;
import com.circleup.expense_service.client.GroupNotifier;
import com.circleup.expense_service.config.SecurityConfiguration;
import com.circleup.expense_service.controller.ExpenseController;
import com.circleup.expense_service.controller.SettlementController;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.service.BalanceService;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.SettlementService;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;

@WebMvcTest(controllers = {ExpenseController.class, SettlementController.class})
@Import(SecurityConfiguration.class)
class JwtSecurityTest {

    private static final String EXPENSE_JSON = """
            {"groupId":"group-1","description":"Dinner","amount":90.00,"paidBy":"alice",
             "splitType":"EQUAL","shares":[{"userId":"alice"},{"userId":"bob"}]}
            """;
    private static final String SETTLEMENT_JSON = """
            {"groupId":"group-1","paidBy":"bob","paidTo":"alice","amount":10.00}
            """;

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
    private ExpenseService expenseService;

    @MockitoBean
    private BalanceService balanceService;

    @MockitoBean
    private SettlementService settlementService;

    // Stand-ins for the gRPC calls to group-service and notification-service
    @MockitoBean
    private GroupAccess groupAccess;

    @MockitoBean
    private GroupNotifier groupNotifier;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** Every protected endpoint, with a body where one is required. */
    static Stream<RequestBuilder> protectedEndpoints() {
        return Stream.of(
                post("/api/expenses").contentType(MediaType.APPLICATION_JSON).content(EXPENSE_JSON),
                get("/api/expenses/expense-1"),
                get("/api/expenses").param("groupId", "group-1"),
                put("/api/expenses/expense-1").contentType(MediaType.APPLICATION_JSON).content(EXPENSE_JSON),
                delete("/api/expenses/expense-1"),
                get("/api/expenses/group/group-1/debts"),
                post("/api/settlements").contentType(MediaType.APPLICATION_JSON).content(SETTLEMENT_JSON),
                get("/api/settlements/settlement-1"),
                get("/api/settlements").param("groupId", "group-1"),
                patch("/api/settlements/settlement-1/status").param("status", "COMPLETED"),
                delete("/api/settlements/settlement-1"));
    }

    private void assertUnauthorized(String authorizationHeader) throws Exception {
        mockMvc.perform(get("/api/settlements").header(HttpHeaders.AUTHORIZATION, authorizationHeader))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("Bearer")));
        verifyNoInteractions(expenseService, balanceService, settlementService);
    }

    // ---------- valid tokens ----------

    @Nested
    class ValidToken {

        @Test
        void validRs256TokenIsAcceptedForExpenseApi() throws Exception {
            ExpenseResponse response = new ExpenseResponse();
            response.setExpenseId("expense-1");
            when(expenseService.getExpenseById("expense-1")).thenReturn(response);

            mockMvc.perform(get("/api/expenses/expense-1")
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.expenseId").value("expense-1"));

            verify(expenseService).getExpenseById("expense-1");
        }

        @Test
        void validRs256TokenIsAcceptedForSettlementApi() throws Exception {
            SettlementResponse response = new SettlementResponse();
            response.setSettlementId("settlement-1");
            response.setGroupId("group-1");
            response.setStatus(SettlementStatus.COMPLETED);
            when(settlementService.getSettlementById("settlement-1")).thenReturn(response);
            when(settlementService.updateSettlementStatus("settlement-1", SettlementStatus.COMPLETED))
                    .thenReturn(response);

            mockMvc.perform(patch("/api/settlements/settlement-1/status")
                            .param("status", "COMPLETED")
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("COMPLETED"));
        }

        @ParameterizedTest
        @MethodSource("com.circleup.expense_service.security.JwtSecurityTest#protectedEndpoints")
        void everyProtectedEndpointPassesSecurityWithValidToken(RequestBuilder request) throws Exception {
            ExpenseResponse expense = new ExpenseResponse();
            expense.setExpenseId("expense-1");
            expense.setGroupId("group-1");
            expense.setDescription("Dinner");
            expense.setAmount(new java.math.BigDecimal("90.00"));
            SettlementResponse settlement = new SettlementResponse();
            settlement.setSettlementId("settlement-1");
            settlement.setGroupId("group-1");
            when(expenseService.createExpense(any(ExpenseRequest.class))).thenReturn(expense);
            when(expenseService.getExpenseById("expense-1")).thenReturn(expense);
            when(expenseService.getGroupExpenses(any(), any(Pageable.class))).thenReturn(Page.empty());
            when(settlementService.getSettlementById("settlement-1")).thenReturn(settlement);

            mockMvc.perform(withToken(request, TestJwt.validToken()))
                    .andExpect(status().is2xxSuccessful());
        }

        @Test
        void userIdAndRoleAreAvailableDuringTheRequest() throws Exception {
            AtomicReference<UUID> userId = new AtomicReference<>();
            AtomicReference<Authentication> authentication = new AtomicReference<>();
            when(settlementService.getGroupSettlements("group-1")).thenAnswer(invocation -> {
                userId.set(AuthenticatedUser.currentUserId());
                authentication.set(SecurityContextHolder.getContext().getAuthentication());
                return List.of();
            });

            mockMvc.perform(get("/api/settlements").param("groupId", "group-1")
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken())))
                    .andExpect(status().isOk());

            assertThat(userId.get()).isEqualTo(TestJwt.USER_ID);
            assertThat(authentication.get()).isInstanceOf(JwtAuthenticationToken.class);
            assertThat(authentication.get().getName()).isEqualTo(TestJwt.USER_ID.toString());
            assertThat(roles(authentication.get())).containsExactly("ROLE_MEMBER");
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

        @ParameterizedTest
        @ValueSource(strings = {"MEMBER", "ADMIN"})
        void roleClaimMapsToRoleAuthority(String role) {
            String token = TestJwt.token(claims -> claims.claim("role", role));

            Authentication authentication = jwtAuthenticationConverter.convert(jwtDecoder.decode(token));

            assertThat(roles(authentication)).containsExactly("ROLE_" + role);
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

            // Rejected before anything else happens: group-service is not even asked
            verifyNoInteractions(expenseService, balanceService, settlementService, groupAccess, groupNotifier);
        }

        @Test
        void expiredTokenIsRejected() throws Exception {
            Instant past = Instant.now().minusSeconds(600);
            String token = TestJwt.token(claims -> claims
                    .issueTime(Date.from(past.minusSeconds(3600)))
                    .expirationTime(Date.from(past)));

            assertUnauthorized(TestJwt.bearer(token));
            mockMvc.perform(get("/api/settlements").header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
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
            mockMvc.perform(get("/api/settlements").header(HttpHeaders.AUTHORIZATION, header))
                    .andExpect(status().isUnauthorized());
            verifyNoInteractions(settlementService);
        }

        @Test
        void nonBearerSchemeIsRejected() throws Exception {
            mockMvc.perform(get("/api/settlements").header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz"))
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
