package ru.simplepay.auth.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.simplepay.auth.dto.AuthDtos.LoginRequest;
import ru.simplepay.auth.dto.AuthDtos.RegisterRequest;
import ru.simplepay.auth.dto.AuthDtos.RegisterResponse;
import ru.simplepay.auth.dto.AuthDtos.TokenResponse;
import ru.simplepay.auth.model.UserAccount;
import ru.simplepay.auth.repo.UserAccountRepository;

@Service
public class AuthService {

    private final UserAccountRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserAccountRepository repository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        if (repository.existsByUsername(request.username())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Имя пользователя занято");
        }
        UserAccount user = new UserAccount(request.username(), passwordEncoder.encode(request.password()));
        repository.save(user);
        return new RegisterResponse(user.getId().toString(), user.getUsername());
    }

    @Transactional(readOnly = true)
    public TokenResponse login(LoginRequest request) {
        UserAccount user = repository.findByUsername(request.username())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Неверный логин или пароль"));
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Неверный логин или пароль");
        }
        String token = jwtService.issueToken(user.getId(), user.getUsername());
        return new TokenResponse(token, "Bearer", jwtService.getTtlSeconds());
    }
}
