package com.example.controller;

import com.example.dto.LoginUserDTO;
import com.example.dto.UserDTO;
import com.example.exception.GlobalExceptionHandler;
import com.example.exception.UserAlreadyExistsException;
import com.example.model.RefreshToken;
import com.example.model.Role;
import com.example.model.User;
import com.example.model.UserStatus;
import com.example.repository.RefreshTokenRepository;
import com.example.repository.UserRepository;
import com.example.security.CustomerUserDetails;
import com.example.security.JwtUtil;
import com.example.service.RefreshTokenService;
import com.example.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserControllerTest {

    private final List<User> users = new ArrayList<>();
    private final Map<UUID, RefreshToken> refreshTokens = new HashMap<>();
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private UserController userController;
    private RefreshTokenService refreshTokenService;
    private PublicKey jwtPublicKey;
    private MockMvc mockMvc;
    private User loginUser;
    private Instant now;

    @BeforeEach
    void setUp() throws Exception {
        now = Instant.parse("2026-12-25T10:00:00Z");

        loginUser = new User();
        loginUser.setId(UUID.randomUUID());
        loginUser.setFullName("Test Member");
        loginUser.setEmail("member@example.com");
        loginUser.setPassword(passwordEncoder.encode("correct-password"));
        loginUser.setDateOfBirth(LocalDate.of(1990, 1, 1));
        loginUser.setRegion("North");
        loginUser.setRole(Role.MEMBER);
        loginUser.setStatus(UserStatus.ACTIVE);

        UserRepository userRepository = (UserRepository) Proxy.newProxyInstance(
                UserRepository.class.getClassLoader(),
                new Class<?>[]{UserRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "existsByEmail" -> users.stream().anyMatch(user -> user.getEmail().equals(args[0]));
                    case "existsByPhoneNumber" -> users.stream().anyMatch(user -> user.getPhoneNumber().equals(args[0]));
                    case "findById" -> {
                        UUID id = (UUID) args[0];
                        if (loginUser.getId().equals(id)) {
                            yield Optional.of(loginUser);
                        }
                        yield users.stream().filter(u -> id.equals(u.getId())).findFirst();
                    }
                    case "save" -> {
                        User user = (User) args[0];
                        if (user.getId() == null) {
                            user.setId(UUID.randomUUID());
                        }
                        users.add(user);
                        yield user;
                    }
                    case "toString" -> "In-memory UserRepository";
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        RefreshTokenRepository refreshTokenRepository = (RefreshTokenRepository) Proxy.newProxyInstance(
                RefreshTokenRepository.class.getClassLoader(),
                new Class<?>[]{RefreshTokenRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        RefreshToken rt = (RefreshToken) args[0];
                        if (rt.getId() == null) {
                            rt.setId(UUID.randomUUID());
                        }
                        refreshTokens.put(rt.getId(), rt);
                        yield rt;
                    }
                    case "findByTokenHash" -> refreshTokens.values().stream()
                            .filter(rt -> rt.getTokenHash().equals(args[0]))
                            .findFirst();
                    case "markRevokedIfActive" -> {
                        UUID id = (UUID) args[0];
                        Instant at = (Instant) args[1];
                        RefreshToken rt = refreshTokens.get(id);
                        if (rt != null && !rt.isRevoked() && rt.getExpiresAt().isAfter(at)) {
                            rt.setRevoked(true);
                            rt.setRevokedAt(at);
                            yield 1;
                        }
                        yield 0;
                    }
                    case "toString" -> "In-memory RefreshTokenRepository";
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        UserService userService = new UserService();
        setField(userService, "userRepository", userRepository);
        setField(userService, "passwordEncoder", passwordEncoder);

        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        var keyPair = keyPairGenerator.generateKeyPair();
        jwtPublicKey = keyPair.getPublic();
        JwtUtil jwtUtil = new JwtUtil();
        setField(jwtUtil, "privateKey", keyPair.getPrivate());
        setField(jwtUtil, "publicKey", keyPair.getPublic());
        setField(jwtUtil, "expiration", 900_000L);

        refreshTokenService = new RefreshTokenService();
        setField(refreshTokenService, "refreshTokenRepository", refreshTokenRepository);
        setField(refreshTokenService, "userRepository", userRepository);
        setField(refreshTokenService, "jwtUtil", jwtUtil);
        setField(refreshTokenService, "refreshExpirationMillis", 604_800_000L);
        setField(refreshTokenService, "clock", Clock.fixed(now, ZoneOffset.UTC));

        AuthenticationManager authenticationManager = authentication -> {
            if (!"member@example.com".equals(authentication.getName())
                    || !"correct-password".equals(authentication.getCredentials())) {
                throw new BadCredentialsException("Invalid credentials");
            }
            CustomerUserDetails principal = new CustomerUserDetails(loginUser);
            return UsernamePasswordAuthenticationToken.authenticated(
                    principal,
                    authentication.getCredentials(),
                    principal.getAuthorities()
            );
        };

        userController = new UserController();
        setField(userController, "userService", userService);
        setField(userController, "authenticationManager", authenticationManager);
        setField(userController, "refreshTokenService", refreshTokenService);

        // Sends real HTTP requests to the controller, with the error handler, but without starting the app
        mockMvc = MockMvcBuilders.standaloneSetup(userController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void errorsUseTheProblemDetailsFormat() throws Exception {
        String body = """
                {"fullName": "Test Member", "email": "member@example.com", "password": "registration-password",
                 "dateOfBirth": "1990-01-01", "region": "North"}""";
        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").value("member@example.com email already exists"));

        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"nope\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.fullName").exists());

        mockMvc.perform(post("/users/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"member@example.com\", \"password\": \"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));
    }

    @Test
    void registrationNeedsAPasswordOf8To72Characters() throws Exception {
        // 7 characters: too short, and the error names the password field
        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON).content(registration("a@example.com", "1234567")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.password").value("must be 8 to 72 characters"));

        // 73 characters: longer than BCrypt can hash
        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON).content(registration("b@example.com", "x".repeat(73))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.password").exists());

        // Exactly 8 and exactly 72 are both fine
        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON).content(registration("c@example.com", "12345678")))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON).content(registration("d@example.com", "x".repeat(72))))
                .andExpect(status().isCreated());
    }

    @Test
    void loginDoesNotCheckPasswordLength() throws Exception {
        // Accounts made before the 8-character rule must still be able to log in, so a short password
        // gets the normal "wrong password" answer, not a validation error
        mockMvc.perform(post("/users/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"member@example.com\", \"password\": \"short\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));
    }

    @Test
    void phoneNumbersAreSavedInOneFormAndBadOnesAreRefused() throws Exception {
        // Spaces and dashes are dropped, so this is +919876543210
        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registration("a@example.com", "registration-password", "+91 98765-43210")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.phoneNumber").value("+919876543210"));
        // ...so the same number written another way is already taken
        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registration("b@example.com", "registration-password", "+919876543210")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Phone number is already registered"));

        // No country code, letters, too short: refused, and the error names the field
        for (String bad : new String[] {"98765 43210", "+91 98765 abcde", "+12345", "+0123456789"}) {
            mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON)
                            .content(registration("c@example.com", "registration-password", bad)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.phoneNumber").value("must start with + and the country code, like +919876543210"));
        }

        // Empty still means "no number"
        mockMvc.perform(post("/users/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registration("d@example.com", "registration-password", "  ")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.phoneNumber").doesNotExist());
    }

    private static String registration(String email, String password, String phone) {
        return """
                {"fullName": "Test Member", "email": "%s", "password": "%s", "phoneNumber": "%s",
                 "dateOfBirth": "1990-01-01", "region": "North"}""".formatted(email, password, phone);
    }

    private static String registration(String email, String password) {
        return """
                {"fullName": "Test Member", "email": "%s", "password": "%s",
                 "dateOfBirth": "1990-01-01", "region": "North"}""".formatted(email, password);
    }

    @Test
    void registersUserSuccessfully() {
        var response = userController.registerUser(validUser("member@example.com", "+15551002000"));

        assertEquals(201, response.getStatusCode().value());
        assertEquals("member@example.com", response.getBody().getEmail());
        assertEquals(Role.MEMBER, response.getBody().getRole());
    }

    @Test
    void returnsConflictForDuplicatePhoneNumber() {
        userController.registerUser(validUser("first@example.com", "+15551002000"));

        assertThrows(UserAlreadyExistsException.class,
                () -> userController.registerUser(validUser("second@example.com", "+15551002000")));
    }

    @Test
    void logsInSuccessfullyAndReturnsJsonTokenPair() {
        LoginUserDTO loginUserDTO = new LoginUserDTO();
        loginUserDTO.setEmail("member@example.com");
        loginUserDTO.setPassword("correct-password");

        var response = userController.login(loginUserDTO);

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertNotNull(response.getBody().refreshToken());
        assertEquals("Bearer", response.getBody().tokenType());
        assertEquals(900L, response.getBody().expiresIn());
        assertEquals("member@example.com", io.jsonwebtoken.Jwts.parser()
                .verifyWith(jwtPublicKey)
                .build()
                .parseSignedClaims(response.getBody().accessToken())
                .getPayload()
                .getSubject());
    }

    @Test
    void refreshRotatesTokensRejectsReuseAndExpiryAndLogout() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"member@example.com\", \"password\": \"correct-password\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andReturn();

        String firstRefresh = extractJsonField(loginResult.getResponse().getContentAsString(), "refreshToken");

        // Rotate once
        MvcResult refreshResult = mockMvc.perform(post("/users/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\": \"" + firstRefresh + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andReturn();
        String secondRefresh = extractJsonField(refreshResult.getResponse().getContentAsString(), "refreshToken");
        assertNotEquals(firstRefresh, secondRefresh);

        // Reuse returns 401
        mockMvc.perform(post("/users/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\": \"" + firstRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

        // Logout revokes secondRefresh -> 204, then refresh returns 401
        mockMvc.perform(post("/users/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\": \"" + secondRefresh + "\"}"))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/users/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\": \"" + secondRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

        // Expired token returns 401
        MvcResult loginAgain = mockMvc.perform(post("/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"member@example.com\", \"password\": \"correct-password\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String thirdRefresh = extractJsonField(loginAgain.getResponse().getContentAsString(), "refreshToken");
        setField(refreshTokenService, "clock", Clock.fixed(now.plusMillis(604_800_001L), ZoneOffset.UTC));
        mockMvc.perform(post("/users/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\": \"" + thirdRefresh + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsInvalidLoginCredentials() {
        LoginUserDTO loginUserDTO = new LoginUserDTO();
        loginUserDTO.setEmail("member@example.com");
        loginUserDTO.setPassword("wrong-password");

        assertThrows(BadCredentialsException.class, () -> userController.login(loginUserDTO));
    }

    private static String extractJsonField(String json, String fieldName) {
        String key = "\"" + fieldName + "\":\"";
        int start = json.indexOf(key);
        assertTrue(start >= 0, "Missing field " + fieldName + " in " + json);
        int valueStart = start + key.length();
        int valueEnd = json.indexOf('"', valueStart);
        return json.substring(valueStart, valueEnd);
    }

    private static UserDTO validUser(String email, String phone) {
        UserDTO userDTO = new UserDTO();
        userDTO.setFullName("Test Member");
        userDTO.setEmail(email);
        userDTO.setPhoneNumber(phone);
        userDTO.setPassword("registration-password");
        userDTO.setDateOfBirth(LocalDate.of(1990, 1, 1));
        userDTO.setRegion("North");
        return userDTO;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
