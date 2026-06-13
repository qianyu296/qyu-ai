package com.mygpt.javabackend.auth.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mygpt.javabackend.auth.entity.AuthUser;
import com.mygpt.javabackend.auth.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class AdminAccountBootstrapTest {

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Test
    void shouldCreateAdminWithConfiguredPasswordWhenNoneExists() {
        UserRepository userRepository = mock(UserRepository.class);
        when(userRepository.countActiveAdmins()).thenReturn(0);
        when(userRepository.findByEmail("admin@qyu.ai")).thenReturn(null);

        AdminAccountBootstrap bootstrap = new AdminAccountBootstrap(
                userRepository, passwordEncoder, "admin@qyu.ai", "Administrator", "S3cretConfigured!");
        bootstrap.run(null);

        ArgumentCaptor<AuthUser> captor = ArgumentCaptor.forClass(AuthUser.class);
        verify(userRepository).insert(captor.capture());
        AuthUser created = captor.getValue();

        assertEquals("admin@qyu.ai", created.getEmail());
        assertEquals("admin", created.getRole());
        assertEquals("active", created.getStatus());
        // 密码必须经过 BCrypt 哈希，且能用配置的明文校验通过。
        assertNotNull(created.getPasswordHash());
        assertTrue(passwordEncoder.matches("S3cretConfigured!", created.getPasswordHash()));
    }

    @Test
    void shouldGenerateStrongRandomPasswordWhenNoneConfigured() {
        UserRepository userRepository = mock(UserRepository.class);
        when(userRepository.countActiveAdmins()).thenReturn(0);
        when(userRepository.findByEmail("admin@qyu.ai")).thenReturn(null);

        AdminAccountBootstrap bootstrap = new AdminAccountBootstrap(
                userRepository, passwordEncoder, "admin@qyu.ai", "Administrator", "");
        bootstrap.run(null);

        ArgumentCaptor<AuthUser> captor = ArgumentCaptor.forClass(AuthUser.class);
        verify(userRepository).insert(captor.capture());
        AuthUser created = captor.getValue();

        assertEquals("admin", created.getRole());
        // 生成的随机密码绝不是历史弱口令。
        assertNotNull(created.getPasswordHash());
        org.junit.jupiter.api.Assertions.assertFalse(passwordEncoder.matches("123456", created.getPasswordHash()));
    }

    @Test
    void shouldNotTouchExistingAdmins() {
        UserRepository userRepository = mock(UserRepository.class);
        when(userRepository.countActiveAdmins()).thenReturn(3);

        AdminAccountBootstrap bootstrap = new AdminAccountBootstrap(
                userRepository, passwordEncoder, "admin@qyu.ai", "Administrator", "whatever");
        bootstrap.run(null);

        // 已有管理员时绝不插入或改动任何账号。
        verify(userRepository, never()).insert(any());
    }

    @Test
    void shouldNotPromoteExistingNonAdminEmail() {
        UserRepository userRepository = mock(UserRepository.class);
        when(userRepository.countActiveAdmins()).thenReturn(0);
        when(userRepository.findByEmail("admin@qyu.ai")).thenReturn(AuthUser.builder()
                .id("u_existing")
                .email("admin@qyu.ai")
                .role("user")
                .build());

        AdminAccountBootstrap bootstrap = new AdminAccountBootstrap(
                userRepository, passwordEncoder, "admin@qyu.ai", "Administrator", "whatever");
        bootstrap.run(null);

        // 邮箱被普通用户占用时不擅自提权或覆盖。
        verify(userRepository, never()).insert(any());
    }
}
