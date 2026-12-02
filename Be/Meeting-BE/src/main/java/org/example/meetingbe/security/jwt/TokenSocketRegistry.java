package org.example.meetingbe.security.jwt;

import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.*;
import java.util.concurrent.ConcurrentHashMap;

/** Close already subscribed STOMP sessions after their credential version changes. */
@Component
public class TokenSocketRegistry {
    private final JwtTokenProvider tokens;
    private final ConcurrentHashMap<String, WebSocketSession> sockets = new ConcurrentHashMap<>();
    public TokenSocketRegistry(JwtTokenProvider tokens) { this.tokens = tokens; }
    public void add(WebSocketSession socket) { sockets.put(socket.getId(), socket); }
    public void remove(WebSocketSession socket) { sockets.remove(socket.getId()); }
    @Scheduled(fixedDelay = 5000)
    public void expire() {
        sockets.forEach((id, socket) -> {
            Object token = socket.getAttributes().get("authenticatedJwt");
            if (!(token instanceof String value)) return;
            try {
                if (tokens.validateToken(value)) return;
            } catch (Exception ignored) { }
            try { socket.close(CloseStatus.POLICY_VIOLATION); }
            catch (Exception ignored) { }
            sockets.remove(id);
        });
    }
}
