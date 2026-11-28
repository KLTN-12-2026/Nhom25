package org.example.meetingbe.service.meeting;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.WebSocketSession;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class MeetingAdmissionServiceTest {
    IMeetingRepo meetings = mock(IMeetingRepo.class);
    IUserRepo users = mock(IUserRepo.class);
    IParticipantsRepo participants = mock(IParticipantsRepo.class);
    MeetingJoinRequestRepository requests = mock(MeetingJoinRequestRepository.class);
    MeetingAccessAuditRepository audit = mock(MeetingAccessAuditRepository.class);
    MeetingRoomSessions sessions = new MeetingRoomSessions(new ObjectMapper());
    MeetingAdmissionService service;
    Meeting room = new Meeting();
    User host = user(1L, "host"), member = user(2L, "member"), cohost = user(3L, "cohost");
    MeetingJoinRequest stored;
    private User user(Long id, String name) { User u = new User(); u.setId(id); u.setUserName(name); return u; }
    @BeforeEach void setup() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new MeetingAdmissionService(meetings, users, participants, requests, audit, sessions, new TransactionTemplate(manager));
        room.setId(10L); room.setCode("room"); room.setUser(host); room.setCreator(host); room.setCoHost(cohost);
        when(meetings.findForUpdate("room")).thenReturn(Optional.of(room));
        for (User u : List.of(host, member, cohost)) {
            when(users.findByUserName(u.getUserName())).thenReturn(u);
            when(users.findById(u.getId())).thenReturn(Optional.of(u));
        }
        when(requests.findByMeetingIdAndUserId(eq(10L), anyLong())).thenAnswer(c ->
                stored != null && stored.userId.equals(c.getArgument(1)) ? Optional.of(stored) : Optional.empty());
        when(requests.save(any())).thenAnswer(c -> { stored = c.getArgument(0); stored.id = 7L; return stored; });
        when(requests.findById(7L)).thenAnswer(c -> Optional.ofNullable(stored));
        when(requests.findByMeetingIdAndStatusOrderByRequestedAtAsc(10L, "PENDING"))
                .thenAnswer(c -> stored == null ? List.of() : List.of(stored));
        online(host);
    }
    private void online(User u) {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(u.getUserName()); when(socket.isOpen()).thenReturn(true);
        when(socket.getAttributes()).thenReturn(new ConcurrentHashMap<>());
        sessions.add("room", u.getId(), u.getUserName(), socket);
    }
    private void pending() { assertEquals("PENDING", service.request("room", "member", "").status()); }
    @Test void waitingDoesNotCreateAttendanceAndCannotGetTicket() {
        pending();
        assertThrows(ResponseStatusException.class, () -> service.issueTicket("room", "member", "jwt"));
        verify(participants, never()).save(any());
    }
    @Test void requestIsIdempotentAndDoesNotExtendExpiry() {
        pending(); Instant expiry = stored.expiresAt;
        service.request("room", "member", ""); assertEquals(expiry, stored.expiresAt);
    }
    @Test void memberCannotListOrApproveWaitingPeople() {
        pending(); online(member);
        assertThrows(ResponseStatusException.class, () -> service.pending("room", "member"));
        assertThrows(ResponseStatusException.class, () -> service.review("room", "member", 7L, true));
    }
    @Test void hostApprovesAndTicketCanOnlyBeUsedOnce() {
        pending(); service.review("room", "host", 7L, true);
        String value = service.issueTicket("room", "member", "jwt");
        assertEquals("member", service.consumeTicket(value, "room").name());
        assertThrows(ResponseStatusException.class, () -> service.consumeTicket(value, "room"));
    }
    @Test void ticketCannotBeUsedForAnotherRoom() {
        String value = service.issueTicket("room", "host", "jwt");
        assertThrows(ResponseStatusException.class, () -> service.consumeTicket(value, "other"));
        assertThrows(ResponseStatusException.class, () -> service.consumeTicket(value, "room"));
    }
    @Test void cancellationInvalidatesAlreadyIssuedTicket() {
        pending(); service.review("room", "host", 7L, true);
        String value = service.issueTicket("room", "member", "jwt");
        service.cancel("room", "member");
        assertThrows(ResponseStatusException.class, () -> service.consumeTicket(value, "room"));
    }
    @Test void rejectionPreventsConnectionAndImmediateRetry() {
        pending(); service.review("room", "host", 7L, false);
        assertThrows(ResponseStatusException.class, () -> service.issueTicket("room", "member", "jwt"));
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> service.request("room", "member", "")).getStatusCode().value());
    }
    @Test void expiredPendingCannotBeApproved() {
        pending(); stored.expiresAt = Instant.now().minusSeconds(1);
        assertEquals("EXPIRED", service.status("room", "member").status());
        assertThrows(ResponseStatusException.class, () -> service.review("room", "host", 7L, true));
    }
    @Test void expiredApprovalCannotConnect() {
        pending(); service.review("room", "host", 7L, true); stored.expiresAt = Instant.now().minusSeconds(1);
        assertThrows(ResponseStatusException.class, () -> service.issueTicket("room", "member", "jwt"));
    }
    @Test void lockedRoomRejectsNewRequestsButAllowsPendingReview() {
        room.setRoomLocked(true);
        assertThrows(ResponseStatusException.class, () -> service.request("room", "member", ""));
        room.setRoomLocked(false); pending(); room.setRoomLocked(true);
        assertEquals("APPROVED", service.review("room", "host", 7L, true).status());
    }
    @Test void endedRoomRejectsTicketsEvenForHost() {
        String value = service.issueTicket("room", "host", "jwt"); room.setEndTime(LocalDateTime.now());
        assertThrows(ResponseStatusException.class, () -> service.consumeTicket(value, "room"));
    }
    @Test void blockedParticipantCannotRequestOrConnect() {
        Participants p = new Participants(); p.setRemoved(true);
        when(participants.findByUserIdAndMeetingId(2L, 10L)).thenReturn(p);
        assertThrows(ResponseStatusException.class, () -> service.request("room", "member", ""));
        assertThrows(ResponseStatusException.class, () -> service.issueTicket("room", "member", "jwt"));
    }
    @Test void lockedAccountCannotEnterEvenAsHost() {
        host.setStatus(true);
        assertThrows(ResponseStatusException.class, () -> service.issueTicket("room", "host", "jwt"));
    }
    @Test void passcodeIsHashedAndWrongAttemptsAreLimited() {
        service.settings("room", "host", true, false, "secret123");
        assertNotEquals("secret123", room.getPasscodeHash());
        for (int i = 0; i < 5; i++) assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.request("room", "member", "wrong")).getStatusCode().value());
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> service.request("room", "member", "secret123")).getStatusCode().value());
    }
    @Test void correctPasscodeStillRequiresHostApproval() {
        service.settings("room", "host", true, false, "secret123");
        assertEquals("PENDING", service.request("room", "member", "secret123").status());
    }
    @Test void cohostCanApproveButCannotChangeSecuritySettings() {
        online(cohost); pending();
        assertEquals("APPROVED", service.review("room", "cohost", 7L, true).status());
        assertThrows(ResponseStatusException.class, () -> service.settings("room", "cohost", false, false, null));
    }
    @Test void disablingWaitingDoesNotAutoApproveExistingRequests() {
        pending(); service.settings("room", "host", false, false, null);
        assertEquals("PENDING", service.status("room", "member").status());
    }
    @Test void disabledWaitingAllowsNewAuthenticatedRequest() {
        room.setWaitingRoomEnabled(false);
        assertEquals("APPROVED", service.request("room", "member", "").status());
    }
    @Test void repeatedReviewIsRejected() {
        pending(); service.review("room", "host", 7L, true);
        assertThrows(ResponseStatusException.class, () -> service.review("room", "host", 7L, false));
    }
    @Test void reconnectGracePreservesApprovalThenExpires() {
        pending(); service.review("room", "host", 7L, true); service.disconnected("room", 2L);
        assertNotNull(service.issueTicket("room", "member", "jwt"));
        stored.expiresAt = Instant.now().minusSeconds(1);
        assertThrows(ResponseStatusException.class, () -> service.issueTicket("room", "member", "jwt"));
    }
}
