package com.example.dto;

import com.example.model.Role;
import com.example.model.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
public class UserDTO {

    @NotBlank
    @Size(max = 100)
    private String fullName;

    @NotBlank
    @Email
    @Size(max = 254)
    private String email;

    @Size(max = 20)
    private String phoneNumber;

    @NotBlank
    private String password;

    @NotNull
    @Past
    private LocalDate dateOfBirth;

    @NotBlank
    @Size(max = 50)
    private String region;

    private Role role = Role.MEMBER;

    public User toUser() {
        User user = new User();
        user.setFullName(fullName);
        user.setEmail(email);
        user.setPhoneNumber(phoneNumber);
        user.setPassword(password);
        user.setDateOfBirth(dateOfBirth);
        user.setRegion(region);
        user.setRole(role == null ? Role.MEMBER : role);
        return user;
    }
}
