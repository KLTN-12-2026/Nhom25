package org.example.meetingbe.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.meetingbe.model.ChatMessage;
import org.example.meetingbe.model.User;
import org.example.meetingbe.service.chatMessage.ChatMessageService;
import org.example.meetingbe.security.jwt.JwtTokenProvider;
import org.example.meetingbe.service.meeting.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.*;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class WebSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(WebSocketHandler.class);
    private final MeetingRoomSessions sessions;
    private final MeetingRolesService roles;
    private final JwtTokenProvider jwt;
    private final ObjectMapper mapper;
    private final ChatMessageService chat;
    private final MeetingAdmissionService admission;
    private final Map<String, WebSocketSession> unauthenticated = new ConcurrentHashMap<>();
    @Scheduled(fixedDelay = 5000)
    public void expireRevokedSessions() {
        for (var connection : sessions.all()) {
            try {
                Object token = connection.socket().getAttributes().get("meetingToken");
                if (token instanceof String value && jwt.validateToken(value)) continue;
                reject(connection.socket(), "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.");
            } catch (Exception ignored) { }
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) {
        socket.setTextMessageSizeLimit(65536);
        socket.getAttributes().put("admissionDeadline", Instant.now().plusSeconds(10));
        unauthenticated.put(socket.getId(), socket);
    }

    @Scheduled(fixedDelay = 1000)
    public void expireUnauthenticated() {
        unauthenticated.forEach((id, socket) -> {
            Instant deadline = (Instant) socket.getAttributes().get("admissionDeadline");
            if (deadline != null && !deadline.isAfter(Instant.now()) && unauthenticated.remove(id, socket)) {
                try { reject(socket, "Hết thời gian xác thực kết nối."); }
                catch (java.io.IOException e) { log.debug("Unauthenticated socket already closed"); }
                catch (Exception e) { log.debug("Cannot close unauthenticated socket"); }
            }
        });
    }

    public WebSocketHandler(MeetingRoomSessions sessions, MeetingRolesService roles,
                            JwtTokenProvider jwt, ObjectMapper mapper, ChatMessageService chat,
                            MeetingAdmissionService admission) {
        this.sessions = sessions;
        this.roles = roles;
        this.jwt = jwt;
        this.mapper = mapper;
        this.chat = chat;
        this.admission = admission;
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage message) throws Exception {
        try {
            Map<String, Object> signal = mapper.readValue(message.getPayload(), new TypeReference<>() {});
            String type = (String) signal.get("type");
            MeetingRoomSessions.Connection connection = sessions.get(socket.getId());
            if (connection == null) {
                if (!"new-participant".equals(type)) {
                    reject(socket, "Vui lòng đăng nhập lại.");
                    return;
                }
                String room = (String) signal.get("roomId");
                if (room == null || room.isBlank()) { reject(socket, "Thiếu mã phòng."); return; }
                if (!(signal.get("ticket") instanceof String value) || value.isBlank()) {
                    reject(socket, "Thiếu vé kết nối phòng."); return;
                }
                // Reject untrusted room names before allocating a persistent room lock.
                MeetingAdmissionService.Ticket ticket = admission.consumeTicket(value, room);
                String token = ticket.jwt();
                if (token == null || !jwt.validateToken(token)) { reject(socket, "Phiên đăng nhập đã hết hạn."); return; }
                synchronized (sessions.lock(room)) {
                    User user = roles.join(room, ticket.name(), socket);
                    unauthenticated.remove(socket.getId());
                    socket.getAttributes().put("meetingToken", token);
                    for (MeetingRoomSessions.Connection other : sessions.inRoom(room))
                        if (!other.userId().equals(user.getId())) sessions.send(other, Map.of(
                                "type", "new-participant", "roomId", room, "senderId", user.getUserName()));
                }
                return;
            }
            synchronized (sessions.lock(connection.room())) {
                if (sessions.get(socket.getId()) == null) return;
                admission.checkConnection(connection.room(), connection.userName());
                sessions.touch(connection);
                if (!jwt.validateToken((String) socket.getAttributes().get("meetingToken"))) {
                    reject(socket, "Phiên đăng nhập đã hết hạn.");
                    return;
                }
                if ("heartbeat".equals(type)) {
                    sessions.send(connection, Map.of("type", "heartbeat", "roomId", connection.room()));
                    return;
                }
                if (!Set.of("offer", "answer", "ice-candidate", "request-offer", "chat-message", "status-update").contains(type))
                    return;
                signal.remove("token");
                signal.put("roomId", connection.room());
                signal.put("senderId", connection.userName());
                if ("chat-message".equals(type)) {
                    saveAndBroadcastChat(connection, signal.get("message"));
                } else if ("status-update".equals(type)) {
                    sessions.broadcast(connection.room(), signal);
                } else {
                    String target = (String) signal.get("targetParticipantId");
                    for (MeetingRoomSessions.Connection other : sessions.inRoom(connection.room()))
                        if (other.userName().equals(target)) sessions.send(other, signal);
                }
            }
        } catch (ResponseStatusException e) {
            reject(socket, e.getReason());
        } catch (Exception e) {
            log.error("Cannot process meeting signal for session {}", socket.getId(), e);
            reject(socket, "Kết nối phòng không hợp lệ. Vui lòng đăng nhập và tham gia lại.");
        }
    }

    private void saveAndBroadcastChat(MeetingRoomSessions.Connection connection, Object content) {
        if (!(content instanceof String message) || message.isBlank() || message.length() > 255) {
            sessions.send(connection, Map.of("type", "chat-error", "roomId", connection.room(),
                    "message", "Tin nhắn phải có từ 1 đến 255 ký tự."));
            return;
        }
        ChatMessage saved;
        try {
            saved = chat.saveChatMessage(connection.room(), connection.userName(), message.strip());
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("Cannot save chat message for room {}", connection.room(), e);
            sessions.send(connection, Map.of("type", "chat-error", "roomId", connection.room(),
                    "message", "Không lưu được tin nhắn. Vui lòng thử lại."));
            return;
        }
        sessions.broadcast(connection.room(), Map.of(
                "type", "chat-message", "roomId", saved.getRoomId(), "id", saved.getId(),
                "senderId", saved.getSenderId(), "message", saved.getMessage(),
                "timestamp", saved.getTimestamp().toString()));
    }

    private void reject(WebSocketSession socket, String reason) throws Exception {
        synchronized (socket) {
            if (socket.isOpen()) {
                socket.sendMessage(new TextMessage(mapper.writeValueAsString(
                        Map.of("type", "meeting-error", "message", Objects.toString(reason, "Không thể tham gia.")))));
                socket.close(CloseStatus.POLICY_VIOLATION);
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        unauthenticated.remove(session.getId());
        roles.disconnected(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        session.close(CloseStatus.SERVER_ERROR);
    }
}
