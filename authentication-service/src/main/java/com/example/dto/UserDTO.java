package com.example.dto;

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

    // At least 8 characters. At most 72, because BCrypt (the password hash) only reads the first
    // 72 bytes and Spring Security refuses longer passwords with an error instead of a clear message.
    // Only new passwords are checked: LoginUserDTO has no minimum, so older short passwords still log in.
    @NotBlank
    @Size(min = 8, max = 72, message = "must be 8 to 72 characters")
    private String password;

    @NotNull
    @Past
    private LocalDate dateOfBirth;

    @NotBlank
    @Size(max = 50)
    private String region;

    // There is no role here on purpose: otherwise anyone could register as an admin.
    // New users get the default role from User, which is MEMBER.
    public User toUser() {
        User user = new User();
        user.setFullName(fullName);
        user.setEmail(email);
        // Phone numbers must be unique, but many users can have none (null)
        user.setPhoneNumber(phoneNumber == null || phoneNumber.isBlank() ? null : phoneNumber);
        user.setPassword(password);
        user.setDateOfBirth(dateOfBirth);
        user.setRegion(region);
        return user;
    }
}
