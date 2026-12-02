package org.example.meetingbe.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.*;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {
    @org.springframework.beans.factory.annotation.Autowired
    private org.example.meetingbe.security.jwt.TokenSocketRegistry socketRegistry;
    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(handler -> new org.springframework.web.socket.handler.WebSocketHandlerDecorator(handler) {
            @Override public void afterConnectionEstablished(org.springframework.web.socket.WebSocketSession session) throws Exception {
                socketRegistry.add(session); super.afterConnectionEstablished(session);
            }
            @Override public void afterConnectionClosed(org.springframework.web.socket.WebSocketSession session,
                    org.springframework.web.socket.CloseStatus status) throws Exception {
                socketRegistry.remove(session); super.afterConnectionClosed(session, status);
            }
        });
    }
    private final org.example.meetingbe.security.jwt.JwtTokenProvider tokens;
    private final org.springframework.security.core.userdetails.UserDetailsService users;
    public WebSocketConfig(org.example.meetingbe.security.jwt.JwtTokenProvider tokens,
            org.springframework.security.core.userdetails.UserDetailsService users) {
        this.tokens = tokens; this.users = users;
    }
    @Override
    public void configureClientInboundChannel(org.springframework.messaging.simp.config.ChannelRegistration registration) {
        registration.interceptors(new org.springframework.messaging.support.ChannelInterceptor() {
            @Override public org.springframework.messaging.Message<?> preSend(org.springframework.messaging.Message<?> message,
                    org.springframework.messaging.MessageChannel channel) {
                var a = org.springframework.messaging.support.MessageHeaderAccessor.getAccessor(message,
                        org.springframework.messaging.simp.stomp.StompHeaderAccessor.class);
                if (a == null) return message;
                if (org.springframework.messaging.simp.stomp.StompCommand.CONNECT.equals(a.getCommand())) {
                    String header = a.getFirstNativeHeader("Authorization");
                    if (header == null || !header.startsWith("Bearer ") || !validToken(header.substring(7)))
                        throw new org.springframework.security.access.AccessDeniedException("Vui lòng đăng nhập.");
                    var user = users.loadUserByUsername(tokens.getUsernameFromToken(header.substring(7)));
                    a.setUser(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
                    if (a.getSessionAttributes() != null) a.getSessionAttributes().put("authenticatedJwt", header.substring(7));
                } else if ((org.springframework.messaging.simp.stomp.StompCommand.SEND.equals(a.getCommand())
                        || org.springframework.messaging.simp.stomp.StompCommand.SUBSCRIBE.equals(a.getCommand())) && a.getUser() == null) {
                    throw new org.springframework.security.access.AccessDeniedException("Vui lòng đăng nhập.");
                }
                if (org.springframework.messaging.simp.stomp.StompCommand.SEND.equals(a.getCommand())
                        || org.springframework.messaging.simp.stomp.StompCommand.SUBSCRIBE.equals(a.getCommand())) {
                    Object token = a.getSessionAttributes() == null ? null : a.getSessionAttributes().get("authenticatedJwt");
                    if (!(token instanceof String value) || !validToken(value))
                        throw new org.springframework.security.access.AccessDeniedException("Phiên đăng nhập đã hết hạn.");
                }
                return message;
            }
        });
    }
    private boolean validToken(String token) {
        try { return tokens.validateToken(token); }
        catch (Exception e) { return false; }
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOrigins("http://localhost:4200").withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.enableSimpleBroker("/topic");
    }
}
