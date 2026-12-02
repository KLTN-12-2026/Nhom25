package org.example.meetingbe.config;
import org.example.meetingbe.security.jwt.JwtTokenProvider;
import org.example.meetingbe.controller.ChatMessageController;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.messaging.support.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.userdetails.*;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class StompAuthenticationTest {
    ChannelInterceptor interceptor;
    JwtTokenProvider jwt = mock(JwtTokenProvider.class);
    UserDetailsService users = mock(UserDetailsService.class);
    @BeforeEach void setup() throws Exception {
        ChannelRegistration registration = mock(ChannelRegistration.class);
        new WebSocketConfig(jwt, users).configureClientInboundChannel(registration);
        var captor = ArgumentCaptor.forClass(ChannelInterceptor[].class);
        verify(registration).interceptors(captor.capture()); interceptor = captor.getValue()[0];
        when(jwt.validateToken("good")).thenReturn(true); when(jwt.getUsernameFromToken("good")).thenReturn("alice");
        when(users.loadUserByUsername("alice")).thenReturn(new User("alice", "hash", List.of()));
    }
    @Test void anonymousConnectAndSubscribeAreRejected() {
        for (StompCommand type : List.of(StompCommand.CONNECT, StompCommand.SUBSCRIBE)) {
            StompHeaderAccessor a = StompHeaderAccessor.create(type); a.setLeaveMutable(true);
            assertThrows(AccessDeniedException.class, () -> interceptor.preSend(MessageBuilder.createMessage(new byte[0], a.getMessageHeaders()), null));
        }
    }
    @Test void connectUsesJwtIdentity() {
        StompHeaderAccessor a = StompHeaderAccessor.create(StompCommand.CONNECT); a.setLeaveMutable(true);
        a.setNativeHeader("Authorization", "Bearer good");
        interceptor.preSend(MessageBuilder.createMessage(new byte[0], a.getMessageHeaders()), null);
        assertEquals("alice", a.getUser().getName());
    }
    @Test void revokedOrInvalidTokenIsRejected() {
        StompHeaderAccessor a = StompHeaderAccessor.create(StompCommand.CONNECT); a.setLeaveMutable(true);
        a.setNativeHeader("Authorization", "Bearer bad");
        assertThrows(AccessDeniedException.class, () -> interceptor.preSend(MessageBuilder.createMessage(new byte[0], a.getMessageHeaders()), null));
    }
    @Test void revokedTokenCannotSendAfterAuthenticatedConnect() throws Exception {
        StompHeaderAccessor a = StompHeaderAccessor.create(StompCommand.SEND); a.setLeaveMutable(true);
        a.setSessionAttributes(new java.util.HashMap<>(java.util.Map.of("authenticatedJwt", "good")));
        a.setUser(() -> "alice");
        assertDoesNotThrow(() -> interceptor.preSend(MessageBuilder.createMessage(new byte[0], a.getMessageHeaders()), null));
        when(jwt.validateToken("good")).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> interceptor.preSend(MessageBuilder.createMessage(new byte[0], a.getMessageHeaders()), null));
    }
    @Test void publicChatCannotForgeSenderOrSendEmptyContent() {
        var controller = new ChatMessageController();
        var reply = controller.sendMessage(new ChatMessageController.PublicMessage("admin", " hello ", "CHAT"), () -> "alice");
        assertEquals("alice", reply.sender()); assertEquals("hello", reply.content());
        assertThrows(IllegalArgumentException.class, () -> controller.sendMessage(
                new ChatMessageController.PublicMessage("admin", " ", "CHAT"), () -> "alice"));
    }
}
