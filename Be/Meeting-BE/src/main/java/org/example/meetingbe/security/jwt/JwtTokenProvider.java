package org.example.meetingbe.security.jwt;

import io.jsonwebtoken.*;
import jakarta.servlet.http.HttpServletRequest;
import org.example.meetingbe.security.userpricipal.UserPrinciple;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.security.SignatureException;
import java.util.Date;

@Component
public class JwtTokenProvider {
    @org.springframework.beans.factory.annotation.Autowired
    private org.example.meetingbe.repository.IUserRepo users;
    private static final Logger logger = LoggerFactory.getLogger(JwtTokenProvider.class);
    @Value("${app.jwtSecret}")
    private String jwtSecret;

    @Value("${app.jwtExpirationInMs}")
    private int jwtExpirationInMs;
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String TOKEN_PREFIX = "Bearer ";

    public String getJwtFromRequest(HttpServletRequest request) {
        String bearerToken = request.getHeader(AUTHORIZATION_HEADER);
        if (bearerToken != null && bearerToken.regionMatches(true, 0, TOKEN_PREFIX, 0, TOKEN_PREFIX.length())) {
            String token = bearerToken.substring(TOKEN_PREFIX.length()).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }
    public String generateToken(Authentication authentication) {
            UserPrinciple userPrinciple = (UserPrinciple) authentication.getPrincipal();
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + jwtExpirationInMs);
        var account = users.findByUserName(userPrinciple.getUsername());
        if (account == null) throw new IllegalArgumentException("Account does not exist");
        if (!java.util.Objects.equals(account.getPassword(), userPrinciple.getPassword()))
            throw new org.springframework.security.authentication.BadCredentialsException("Credentials changed during login");
        return Jwts.builder()
                .setId(java.util.UUID.randomUUID().toString())
                .claim("tokenVersion", account.getTokenVersion())
                .setSubject(userPrinciple.getUsername())
                .setIssuedAt(new Date())
                .setExpiration(expiryDate)
                .signWith(SignatureAlgorithm.HS512, jwtSecret)
                .compact();
    }

    public String getUsernameFromToken(String token) {
        String userName = Jwts.parser().setSigningKey(jwtSecret).parseClaimsJws(token).getBody().getSubject();
        return userName;
    }

    public boolean validateToken(String authToken) throws SignatureException {
        try {
            var claims = Jwts.parser().setSigningKey(jwtSecret).parseClaimsJws(authToken).getBody();
            var user = users.findByUserName(claims.getSubject());
            Object version = claims.get("tokenVersion");
            long tokenVersion = version == null ? 0 : ((Number) version).longValue();
            return user != null && !Boolean.TRUE.equals(user.getStatus()) && user.getTokenVersion() == tokenVersion;
        } catch (MalformedJwtException ex) {
            logger.error("Invalid JWT token");
        } catch (ExpiredJwtException ex) {
            logger.error("Expired JWT token");
        } catch (UnsupportedJwtException ex) {
            logger.error("Unsupported JWT token");
        } catch (IllegalArgumentException ex) {
            logger.error("JWT claims string is empty.");
        }
        return false;
    }

}
