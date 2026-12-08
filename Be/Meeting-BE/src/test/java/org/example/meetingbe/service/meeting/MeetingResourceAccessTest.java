package org.example.meetingbe.service.meeting;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class MeetingResourceAccessTest {
    IParticipantsRepo participants = mock(IParticipantsRepo.class);
    MeetingRoomSessions sessions = mock(MeetingRoomSessions.class);
    MeetingResourceAccess access = new MeetingResourceAccess(mock(IMeetingRepo.class), mock(IUserRepo.class), participants, sessions);
    Meeting m = new Meeting(); User u = new User(); Participants p;
    @BeforeEach void setup() {
        m.setId(1L); m.setCode("room"); u.setId(2L);
        p = new Participants(LocalDateTime.now(), null, m, u);
        when(participants.findByUserIdAndMeetingId(2L, 1L)).thenReturn(p);
    }
    @Test void returningParticipantWaitingAgainCannotReadLiveContent() {
        assertThrows(ResponseStatusException.class, () -> access.require(m, u));
    }
    @Test void onlineMemberCanReadLiveContent() {
        when(sessions.online("room", 2L)).thenReturn(true);
        assertDoesNotThrow(() -> access.require(m, u));
    }
    @Test void removedMemberCannotReadHistoricalContent() {
        m.setEndTime(LocalDateTime.now()); p.setRemoved(true);
        assertThrows(ResponseStatusException.class, () -> access.require(m, u));
    }
    @Test void priorMemberCanReadEndedMeeting() {
        m.setEndTime(LocalDateTime.now()); assertDoesNotThrow(() -> access.require(m, u));
    }
    @Test void strangerCannotReadEndedMeeting() {
        m.setEndTime(LocalDateTime.now()); when(participants.findByUserIdAndMeetingId(2L, 1L)).thenReturn(null);
        assertThrows(ResponseStatusException.class, () -> access.require(m, u));
    }
    @Test void blockedAccountCannotReadEvenWhenOnline() {
        when(sessions.online("room", 2L)).thenReturn(true); u.setStatus(true);
        assertThrows(ResponseStatusException.class, () -> access.require(m, u));
    }
    @Test void aiDisconnectedMemberGetsRecoverableConflictWithoutWeakeningOtherResources() {
        assertEquals(409,assertThrows(ResponseStatusException.class,()->access.requireForAi(m,u)).getStatusCode().value());
        assertEquals(403,assertThrows(ResponseStatusException.class,()->access.require(m,u)).getStatusCode().value());
        when(sessions.online("room",2L)).thenReturn(true);
        assertDoesNotThrow(()->access.requireForAi(m,u));
    }
    @Test void aiStrangersAndRemovedUsersAreForbiddenRatherThanOfferedReconnect() {
        when(participants.findByUserIdAndMeetingId(2L,1L)).thenReturn(null);
        assertEquals(403,assertThrows(ResponseStatusException.class,()->access.requireForAi(m,u)).getStatusCode().value());
        when(participants.findByUserIdAndMeetingId(2L,1L)).thenReturn(p); p.setRemoved(true);
        assertEquals(403,assertThrows(ResponseStatusException.class,()->access.requireForAi(m,u)).getStatusCode().value());
    }
}
