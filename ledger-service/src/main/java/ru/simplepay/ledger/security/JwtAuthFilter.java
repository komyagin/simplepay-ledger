package ru.simplepay.ledger.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.simplepay.common.security.JwtPem;

import java.io.IOException;
import java.security.PublicKey;
import java.util.List;

/**
 * Verifies tokens issued by auth-service using only the public half of the
 * signing keypair.
 *
 * The filter deliberately does not choose an algorithm. {@code verifyWith} is
 * given a {@link PublicKey}, which makes jjwt refuse any token whose header
 * names a symmetric algorithm - the classic confusion attack, where an attacker
 * who has read the public key uses it as an HMAC secret and presents an HS256
 * token. There is a test for exactly that, because the defence is a property of
 * how the parser is configured and would silently disappear in a refactor.
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final PublicKey key;

    public JwtAuthFilter(@Value("${simplepay.jwt.public-key}") String publicKeyPem) {
        this.key = JwtPem.readPublicKey(publicKeyPem);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try {
                Claims claims = Jwts.parser()
                        .verifyWith(key)
                        .build()
                        .parseSignedClaims(header.substring(7))
                        .getPayload();
                var auth = new UsernamePasswordAuthenticationToken(
                        claims.getSubject(), null,
                        List.of(new SimpleGrantedAuthority("ROLE_USER")));
                SecurityContextHolder.getContext().setAuthentication(auth);
            } catch (JwtException e) {
                SecurityContextHolder.clearContext();
            }
        }
        filterChain.doFilter(request, response);
    }
}
