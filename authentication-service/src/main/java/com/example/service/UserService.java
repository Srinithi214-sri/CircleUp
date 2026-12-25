package com.example.service;


import com.example.dto.UserDTO;
import com.example.dto.UserResponse;
import com.example.exception.UserAlreadyExistsException;
import com.example.model.User;
import com.example.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class UserService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    public boolean ifAlreadyExists(String email){
        return userRepository.existsByEmail(User.normalizeEmail(email));
    }

    public UserResponse registerUser(UserDTO userDTO){
        if(ifAlreadyExists(userDTO.getEmail())){
            throw new UserAlreadyExistsException(userDTO.getEmail() + " email already exists");
        }

        User user = userDTO.toUser();
        if(user.getPhoneNumber() != null && userRepository.existsByPhoneNumber(user.getPhoneNumber())){
            throw new UserAlreadyExistsException("Phone number is already registered");
        }

        user.setPassword(passwordEncoder.encode(user.getPassword()));
        User savedUser = userRepository.save(user);

        return new UserResponse(savedUser);
    }
}
