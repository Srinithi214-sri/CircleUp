package com.example.service;

import com.example.dto.UserDTO;
import com.example.dto.UserResponse;
import com.example.exception.UserAlreadyExistsException;
import com.example.model.Role;
import com.example.model.User;
import com.example.model.UserStatus;
import com.example.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class UserServiceTest {

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final List<User> users = new ArrayList<>();
    private UserService userService;

    @BeforeEach
    void setUp() throws Exception {
        UserRepository userRepository = (UserRepository) Proxy.newProxyInstance(
                UserRepository.class.getClassLoader(),
                new Class<?>[]{UserRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "existsByEmail" -> users.stream().anyMatch(user -> user.getEmail().equals(args[0]));
                    case "existsByPhoneNumber" -> users.stream().anyMatch(user -> Objects.equals(user.getPhoneNumber(), args[0]));
                    case "save" -> {
                        User user = (User) args[0];
                        users.add(user);
                        yield user;
                    }
                    case "toString" -> "In-memory UserRepository";
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        userService = new UserService();
        setField(userService, "userRepository", userRepository);
        setField(userService, "passwordEncoder", passwordEncoder);
    }

    @Test
    void registersUserWithEncryptedPasswordRoleAndStatus() {
        UserDTO userDTO = validUser("member@example.com", "+15551002000", "plain-password");

        UserResponse response = userService.registerUser(userDTO);

        assertEquals("member@example.com", response.getEmail());
        assertEquals(Role.MEMBER, response.getRole());
        assertEquals(UserStatus.ACTIVE, response.getStatus());
        assertEquals(1, users.size());
        assertNotEquals("plain-password", users.get(0).getPassword());
        assertTrue(passwordEncoder.matches("plain-password", users.get(0).getPassword()));
    }

    @Test
    void rejectsDuplicatePhoneNumber() {
        userService.registerUser(validUser("first@example.com", "+15551002000", "password-one"));

        UserAlreadyExistsException exception = assertThrows(
                UserAlreadyExistsException.class,
                () -> userService.registerUser(validUser("second@example.com", "+15551002000", "password-two"))
        );

        assertEquals("Phone number is already registered", exception.getMessage());
        assertEquals(1, users.size());
    }

    @Test
    void rejectsTheSameEmailInDifferentCapitalLetters() {
        userService.registerUser(validUser("first@example.com", null, "password-one"));

        assertThrows(UserAlreadyExistsException.class,
                () -> userService.registerUser(validUser("First@Example.com", null, "password-two")));
        assertEquals(1, users.size());
    }

    @Test
    void allowsManyUsersWithoutAPhoneNumber() {
        userService.registerUser(validUser("first@example.com", null, "password-one"));
        userService.registerUser(validUser("second@example.com", null, "password-two"));
        userService.registerUser(validUser("third@example.com", "", "password-three"));
        userService.registerUser(validUser("fourth@example.com", " ", "password-four"));

        assertEquals(4, users.size());
        assertTrue(users.stream().allMatch(user -> user.getPhoneNumber() == null));
    }

    private static UserDTO validUser(String email, String phone, String password) {
        UserDTO userDTO = new UserDTO();
        userDTO.setFullName("Test Member");
        userDTO.setEmail(email);
        userDTO.setPhoneNumber(phone);
        userDTO.setPassword(password);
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
