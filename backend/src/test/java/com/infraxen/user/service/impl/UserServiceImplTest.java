package com.infraxen.user.service.impl;

import com.infraxen.common.exception.DuplicateResourceException;
import com.infraxen.user.dto.RegisterRequest;
import com.infraxen.user.dto.RegisterResponse;
import com.infraxen.user.entity.User;
import com.infraxen.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private UserServiceImpl userService;

    @Test
    void registerUser_validRequest_normalizesEmailEncodesPasswordAndReturnsResponse() {
        RegisterRequest request = new RegisterRequest();
        request.setName("  Tanishq  ");
        request.setEmail("  Tanishq@Gmail.COM ");
        request.setPassword("StrongPass#2026");

        UUID savedId = UUID.randomUUID();
        OffsetDateTime createdAt = OffsetDateTime.now();

        when(userRepository.existsByEmailIgnoreCase("tanishq@gmail.com")).thenReturn(false);
        when(passwordEncoder.encode("StrongPass#2026")).thenReturn("encoded-bcrypt-hash");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(savedId);
            u.setCreatedAt(createdAt);
            return u;
        });

        RegisterResponse response = userService.registerUser(request);

        assertNotNull(response);
        assertEquals(savedId, response.getId());
        assertEquals("Tanishq", response.getName());
        assertEquals("tanishq@gmail.com", response.getEmail());
        assertEquals(createdAt, response.getCreatedAt());

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        assertEquals("Tanishq", userCaptor.getValue().getName());
        assertEquals("tanishq@gmail.com", userCaptor.getValue().getEmail());
        assertEquals("encoded-bcrypt-hash", userCaptor.getValue().getPasswordHash());
        assertTrue(userCaptor.getValue().isEnabled());
    }

    @Test
    void registerUser_duplicateEmail_throwsDuplicateResourceException() {
        RegisterRequest request = new RegisterRequest();
        request.setName("Tanishq");
        request.setEmail("tanishq@gmail.com");
        request.setPassword("StrongPass#2026");

        when(userRepository.existsByEmailIgnoreCase("tanishq@gmail.com")).thenReturn(true);

        DuplicateResourceException ex = assertThrows(
                DuplicateResourceException.class,
                () -> userService.registerUser(request)
        );

        assertEquals("Email is already registered", ex.getMessage());
        verify(userRepository, never()).save(any());
    }

    @Test
    void registerUser_dataIntegrityViolationOnSave_throwsDuplicateResourceException() {
        RegisterRequest request = new RegisterRequest();
        request.setName("Tanishq");
        request.setEmail("tanishq@gmail.com");
        request.setPassword("StrongPass#2026");

        when(userRepository.existsByEmailIgnoreCase("tanishq@gmail.com")).thenReturn(false);
        when(passwordEncoder.encode("StrongPass#2026")).thenReturn("encoded-bcrypt-hash");
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("uk_users_email"));

        DuplicateResourceException ex = assertThrows(
                DuplicateResourceException.class,
                () -> userService.registerUser(request)
        );

        assertEquals("Email is already registered", ex.getMessage());
    }
}
