package org.example.meetingbe.security.jwt;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class JwtTokenProviderTest {
    @Test void passwordVersionRevokesOldTokensAndNewLoginsHaveDistinctSessions() throws Exception {
        var repo = org.mockito.Mockito.mock(org.example.meetingbe.repository.IUserRepo.class);
        var user = new org.example.meetingbe.model.User();
        user.setId(1L); user.setUserName("alice"); user.setPassword("hash");
        org.mockito.Mockito.when(repo.findByUserName("alice")).thenReturn(user);
        org.springframework.test.util.ReflectionTestUtils.setField(provider, "users", repo);
        org.springframework.test.util.ReflectionTestUtils.setField(provider, "jwtSecret", "PasswordChangeTestsSecret012345678901234567890123456789");
        org.springframework.test.util.ReflectionTestUtils.setField(provider, "jwtExpirationInMs", 3600000);
        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                new org.example.meetingbe.security.userpricipal.UserPrinciple(user), null);
        String first = provider.generateToken(auth), second = provider.generateToken(auth);
        assertNotEquals(first, second); assertTrue(provider.validateToken(first));
        user.setTokenVersion(1);
        assertFalse(provider.validateToken(first)); assertFalse(provider.validateToken(second));
        assertTrue(provider.validateToken(provider.generateToken(auth)));
    }
    private final JwtTokenProvider provider = new JwtTokenProvider();
    @Test void bearerHeaderReturnsTokenWithoutWhitespace() {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer abc.def.signature");
        assertEquals("abc.def.signature", provider.getJwtFromRequest(request));
    }
    @Test void missingOrInvalidBearerIsIgnored() {
        var request = new MockHttpServletRequest();
        assertNull(provider.getJwtFromRequest(request));
        request.addHeader("Authorization", "BearerInvalid");
        assertNull(provider.getJwtFromRequest(request));
    }
    @Test void emptyBearerIsIgnored() {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer   ");
        assertNull(provider.getJwtFromRequest(request));
    }
}
