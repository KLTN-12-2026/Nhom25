package org.example.meetingbe.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.meetingbe.model.ChatMessage;
import java.time.LocalDateTime;
import org.example.meetingbe.security.jwt.JwtTokenProvider;
import org.example.meetingbe.service.chatMessage.ChatMessageService;
import org.example.meetingbe.service.meeting.*;
import org.junit.jupiter.api.*;
import org.springframework.web.socket.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WebSocketHandlerTest {
    private MeetingRoomSessions sessions;
    private MeetingRolesService roles;
    private WebSocketHandler handler;
    private ChatMessageService chat;
    private WebSocketSession sender;
    private WebSocketSession receiver;
    private MeetingAdmissionService admission;
    private JwtTokenProvider jwt;

    @BeforeEach
    void setup() throws Exception {
        sessions = spy(new MeetingRoomSessions(new ObjectMapper()));
        roles = mock(MeetingRolesService.class);
        jwt = mock(JwtTokenProvider.class);
        when(jwt.validateToken("valid")).thenReturn(true);
        chat = mock(ChatMessageService.class);
        admission = mock(MeetingAdmissionService.class);
        handler = new WebSocketHandler(sessions, roles, jwt, new ObjectMapper(), chat, admission);
        sender = socket("sender");
        receiver = socket("receiver");
        sender.getAttributes().put("meetingToken", "valid");
    }

    private WebSocketSession socket(String id) {
        WebSocketSession value = mock(WebSocketSession.class);
        when(value.getId()).thenReturn(id);
        when(value.isOpen()).thenReturn(true);
        when(value.getAttributes()).thenReturn(new ConcurrentHashMap<>());
        return value;
    }

    @Test void legacyJwtAloneCannotBypassWaitingRoom() throws Exception {
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"new-participant\",\"roomId\":\"room\",\"token\":\"valid\"}"));
        verifyNoInteractions(roles, admission);
        verify(sender).close(CloseStatus.POLICY_VIOLATION);
    }

    @Test void invalidTicketCannotAllocateArbitraryRoomLocks() throws Exception {
        when(admission.consumeTicket("invalid", "random-room")).thenThrow(
                new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED));
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"new-participant\",\"roomId\":\"random-room\",\"ticket\":\"invalid\"}"));
        verify(sessions, never()).lock(anyString());
        verifyNoInteractions(roles);
        verify(sender).close(CloseStatus.POLICY_VIOLATION);
    }

    @Test void ticketIdentityOverridesClientIdentity() throws Exception {
        when(admission.consumeTicket("ticket", "room")).thenReturn(new MeetingAdmissionService.Ticket("room", "real", "valid", 0));
        org.example.meetingbe.model.User user = new org.example.meetingbe.model.User();
        user.setId(1L); user.setUserName("real");
        when(roles.join("room", "real", sender)).thenReturn(user);
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"new-participant\",\"roomId\":\"room\",\"senderId\":\"host\",\"ticket\":\"ticket\"}"));
        verify(roles).join("room", "real", sender);
    }

    @Test void revokedAccessCannotSendChat() throws Exception {
        sessions.add("room", 1L, "member", sender);
        doThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN))
                .when(admission).checkConnection("room", "member");
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"chat-message\",\"message\":\"hello\"}"));
        verifyNoInteractions(chat);
        verify(sender).close(CloseStatus.POLICY_VIOLATION);
    }

    @Test void unauthenticatedSocketTimesOut() throws Exception {
        handler.afterConnectionEstablished(sender);
        sender.getAttributes().put("admissionDeadline", java.time.Instant.now().minusSeconds(1));
        handler.expireUnauthenticated();
        verify(sender).close(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void unauthenticatedConnectionCannotJoin() throws Exception {
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"new-participant\",\"roomId\":\"room\",\"senderId\":\"host\"}"));
        verifyNoInteractions(roles);
        verify(sender).close(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void forgedSenderAndRoomAreReplacedByAuthenticatedConnection() throws Exception {
        sessions.add("room", 1L, "actual-user", sender);
        sessions.add("room", 2L, "receiver", receiver);
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"status-update\",\"roomId\":\"other-room\",\"senderId\":\"host\"}"));
        verify(receiver).sendMessage(argThat(message -> {
            String json = message.getPayload().toString();
            return json.contains("actual-user") && json.contains("\"roomId\":\"room\"")
                    && !json.contains("other-room");
        }));
    }

    @Test
    void recoveryRequestIsRoutedOnlyWithinAuthenticatedRoom() throws Exception {
        sessions.add("room", 1L, "actual-user", sender);
        sessions.add("room", 2L, "receiver", receiver);
        WebSocketSession outsider = socket("outsider");
        sessions.add("another-room", 3L, "receiver", outsider);
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"request-offer\",\"roomId\":\"another-room\",\"senderId\":\"forged\",\"targetParticipantId\":\"receiver\"}"));
        verify(receiver).sendMessage(argThat(message -> {
            String json = message.getPayload().toString();
            return json.contains("request-offer") && json.contains("actual-user") && !json.contains("another-room");
        }));
        verify(outsider, never()).sendMessage(any());
        verify(admission).checkConnection("room", "actual-user");
    }

    @Test
    void clientCannotForgeServerModerationEvents() throws Exception {
        sessions.add("room", 1L, "member", sender);
        sessions.add("room", 2L, "receiver", receiver);
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"meeting-command\",\"action\":\"REMOVE\",\"targetParticipantId\":\"receiver\"}"));
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"meeting-roles-updated\",\"roomId\":\"room\"}"));
        verify(receiver, never()).sendMessage(any());
        verifyNoInteractions(roles);
    }

    @Test
    void persistsChatUnderAuthenticatedRoomAndSenderBeforeBroadcast() throws Exception {
        sessions.add("room", 1L, "actual-user", sender);
        sessions.add("room", 2L, "receiver", receiver);
        ChatMessage saved = new ChatMessage("room", "actual-user", "hello",
                LocalDateTime.of(2026, 11, 26, 12, 0));
        saved.setId(17L);
        when(chat.saveChatMessage("room", "actual-user", "hello")).thenReturn(saved);

        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"chat-message\",\"roomId\":\"other-room\",\"senderId\":\"host\",\"message\":\"hello\"}"));

        var ordered = inOrder(chat, receiver);
        ordered.verify(chat).saveChatMessage("room", "actual-user", "hello");
        ordered.verify(receiver).sendMessage(argThat(message -> {
            String json = message.getPayload().toString();
            return json.contains("\"id\":17") && json.contains("\"senderId\":\"actual-user\"")
                    && json.contains("\"roomId\":\"room\"") && json.contains("2026-11-26T12:00");
        }));
    }

}
