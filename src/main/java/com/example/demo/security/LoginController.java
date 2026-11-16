package com.example.demo.security;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class LoginController {
    private static final Duration TOKEN_LIFETIME = Duration.ofHours(1);

    private final AuthenticationManager authentication;
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;

    LoginController(AuthenticationManager authentication, JwtEncoder encoder, JwtDecoder decoder) {
        this.authentication = authentication;
        this.encoder = encoder;
        this.decoder = decoder;
    }

    record Credentials(String username, String password) {}
    record TokenResponse(String accessToken, String tokenType, long expiresIn) {}
    record LegacyCredentials(String login, String mdp) {}
    record LegacyToken(String token) {}

    @PostMapping("/auth/login")
    public ResponseEntity<TokenResponse> login(@RequestBody Credentials credentials) {
        if (credentials.username() == null || credentials.username().isBlank()
                || credentials.password() == null || credentials.password().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Username and password are required");
        }
        return noStore(new TokenResponse(issueToken(credentials), "Bearer", TOKEN_LIFETIME.toSeconds()));
    }

    @PostMapping("/verify_user")
    public ResponseEntity<Map<String, Object>> verifyUser(@RequestBody LegacyCredentials credentials) {
        requireLegacyValue(credentials.login());
        requireLegacyValue(credentials.mdp());
        return noStore(legacyPayload("token", issueToken(new Credentials(credentials.login(), credentials.mdp()))));
    }

    @PostMapping("/verify_token")
    public ResponseEntity<Map<String, Object>> verifyToken(@RequestBody LegacyToken input) {
        requireLegacyValue(input.token());
        Jwt jwt;
        try {
            jwt = decoder.decode(input.token());
        } catch (JwtException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token");
        }
        List<String> roles = jwt.getClaimAsStringList("roles");
        String role = null;
        if (roles != null) {
            if (roles.contains("ROLE_ADMIN")) role = "Admin";
            else if (roles.contains("ROLE_COACH")) role = "Coach";
            else if (roles.contains("ROLE_PLAYER")) role = "Player";
        }
        if (role == null || jwt.getSubject() == null || jwt.getExpiresAt() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token claims");
        }
        return noStore(legacyPayload("decodedData", Map.of(
                "login", jwt.getSubject(), "role", role, "exp", jwt.getExpiresAt().getEpochSecond())));
    }

    private void requireLegacyValue(String value) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Missing or invalid parameters");
        }
    }

    private Map<String, Object> legacyPayload(String field, Object value) {
        return Map.of("api_identify", "Je sais pas trop quoi mettre.", field, value);
    }

    private <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private String issueToken(Credentials credentials) {
        org.springframework.security.core.Authentication user;
        try {
            user = authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(
                    credentials.username(), credentials.password()));
        } catch (AuthenticationException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        var now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer(SecurityConfig.ISSUER)
                .subject(user.getName())
                .issuedAt(now)
                .expiresAt(now.plus(TOKEN_LIFETIME))
                .claim("roles", user.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                        .filter(authority -> authority.startsWith("ROLE_")).toList())
                .build();
        var headers = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(headers, claims)).getTokenValue();
    }
}
