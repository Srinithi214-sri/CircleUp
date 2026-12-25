package com.example.controller;


import com.example.dto.AuthTokenResponse;
import com.example.dto.LoginUserDTO;
import com.example.dto.RefreshTokenRequest;
import com.example.dto.UserDTO;
import com.example.dto.UserResponse;
import com.example.security.CustomerUserDetails;
import com.example.service.RefreshTokenService;
import com.example.service.UserService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/users")
public class UserController {

    @Autowired
    private UserService userService;

    @Autowired
    private AuthenticationManager authenticationManager;

    @Autowired
    private RefreshTokenService refreshTokenService;

    @GetMapping("/dashboard")
    public ResponseEntity<String> dashboard(){
        return ResponseEntity
                .status(HttpStatus.OK)
                .body("Logged in successfully!...welcome to our dashboard");
    }
    @PostMapping("/register")
    public ResponseEntity<UserResponse> registerUser(@Valid @RequestBody UserDTO userDTO){
        UserResponse userResponse = userService.registerUser(userDTO);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(userResponse);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthTokenResponse> login(@Valid @RequestBody LoginUserDTO loginUserDTO){
        Authentication auth = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(loginUserDTO.getEmail(), loginUserDTO.getPassword())
        );
        CustomerUserDetails userDetails = (CustomerUserDetails) auth.getPrincipal();
        AuthTokenResponse tokens = refreshTokenService.issueTokenPair(userDetails);

        return ResponseEntity.ok(tokens);
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthTokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest request){
        AuthTokenResponse tokens = refreshTokenService.refresh(request.refreshToken());
        return ResponseEntity.ok(tokens);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshTokenRequest request){
        refreshTokenService.logout(request.refreshToken());
        return ResponseEntity.noContent().build();
    }
}
