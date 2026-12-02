package org.example.meetingbe.security.jwt;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.*;
import java.util.concurrent.ConcurrentHashMap;
import static org.mockito.Mockito.*;

class TokenSocketRegistryTest {
    @Test void closesSubscribedSocketWhenTokenIsRevoked() throws Exception {
        var tokens = mock(JwtTokenProvider.class);
        var socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn("session");
        var attributes = new ConcurrentHashMap<String, Object>(); attributes.put("authenticatedJwt", "token");
        when(socket.getAttributes()).thenReturn(attributes);
        var registry = new TokenSocketRegistry(tokens); registry.add(socket);
        when(tokens.validateToken("token")).thenReturn(true); registry.expire();
        verify(socket, never()).close(any());
        when(tokens.validateToken("token")).thenReturn(false); registry.expire(); registry.expire();
        verify(socket, times(1)).close(CloseStatus.POLICY_VIOLATION);
    }
}
