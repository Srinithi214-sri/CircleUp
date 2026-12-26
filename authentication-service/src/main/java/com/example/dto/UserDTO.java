package com.example.dto;

import com.example.model.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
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

    // Optional. Saved in one form, "+" then country code and number (+919876543210), so the same number
    // can't be registered twice by writing it differently. setPhoneNumber removes spaces, dashes and brackets first.
    @Size(max = 20)
    @Pattern(regexp = "\\+[1-9]\\d{7,14}", message = "must start with + and the country code, like +919876543210")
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

    // "+91 98765-43210" becomes "+919876543210"; empty becomes null (no number), which @Pattern lets through
    public void setPhoneNumber(String phoneNumber) {
        String clean = phoneNumber == null ? "" : phoneNumber.replaceAll("[\\s\\-().]", "");
        this.phoneNumber = clean.isEmpty() ? null : clean;
    }

    // There is no role here on purpose: otherwise anyone could register as an admin.
    // New users get the default role from User, which is MEMBER.
    public User toUser() {
        User user = new User();
        user.setFullName(fullName);
        user.setEmail(email);
        // Phone numbers must be unique, but many users can have none (null)
        user.setPhoneNumber(phoneNumber);
        user.setPassword(password);
        user.setDateOfBirth(dateOfBirth);
        user.setRegion(region);
        return user;
    }
}
