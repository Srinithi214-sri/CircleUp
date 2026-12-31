package com.example.security;

import com.example.model.Role;
import com.example.model.User;
import com.example.model.UserStatus;
import com.example.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class CustomerUserDetailServiceTest {

    private User existingUser;
    private CustomerUserDetailService userDetailService;

    @BeforeEach
    void setUp() throws Exception {
        existingUser = new User();
        existingUser.setEmail("member@example.com");
        existingUser.setPassword("encoded-password");
        existingUser.setRole(Role.MEMBER);
        existingUser.setStatus(UserStatus.ACTIVE);

        UserRepository userRepository = (UserRepository) Proxy.newProxyInstance(
                UserRepository.class.getClassLoader(),
                new Class<?>[]{UserRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findByEmail" -> "member@example.com".equals(args[0])
                            ? Optional.of(existingUser)
                            : Optional.empty();
                    case "toString" -> "In-memory UserRepository";
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        userDetailService = new CustomerUserDetailService();
        Field field = CustomerUserDetailService.class.getDeclaredField("userRepository");
        field.setAccessible(true);
        field.set(userDetailService, userRepository);
    }

    @Test
    void loadsExistingUserByEmailWithRoleAuthority() {
        UserDetails userDetails = userDetailService.loadUserByUsername("member@example.com");

        assertEquals("member@example.com", userDetails.getUsername());
        assertEquals("encoded-password", userDetails.getPassword());
        assertEquals(java.util.List.of(new SimpleGrantedAuthority("ROLE_MEMBER")), userDetails.getAuthorities());
        assertTrue(userDetails.isEnabled());
    }

    @Test
    void findsTheUserWhateverCapitalLettersTheyType() {
        assertEquals("member@example.com", userDetailService.loadUserByUsername("Member@Example.com").getUsername());
    }

    @Test
    void throwsWhenUserDoesNotExist() {
        UsernameNotFoundException exception = assertThrows(
                UsernameNotFoundException.class,
                () -> userDetailService.loadUserByUsername("missing@example.com")
        );

        assertEquals("missing@example.com not found", exception.getMessage());
    }

    @Test
    void loadedInactiveUserIsDisabled() {
        existingUser.setStatus(UserStatus.INACTIVE);

        UserDetails userDetails = userDetailService.loadUserByUsername("member@example.com");

        assertFalse(userDetails.isEnabled());
    }
}
