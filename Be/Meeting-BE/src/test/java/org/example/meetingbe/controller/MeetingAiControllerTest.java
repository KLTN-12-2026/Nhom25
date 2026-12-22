package org.example.meetingbe.controller;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.example.meetingbe.service.meetingAi.MeetingRagService;
import org.example.meetingbe.service.meeting.MeetingResourceAccess;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class MeetingAiControllerTest {
    IMeetingRepo meetings = mock(IMeetingRepo.class); IUserRepo users = mock(IUserRepo.class);
    IParticipantsRepo participants = mock(IParticipantsRepo.class);
    MeetingRagService rag = mock(MeetingRagService.class); MeetingResourceAccess access = mock(MeetingResourceAccess.class);
    org.example.meetingbe.service.vip.VipQuotaService quota=mock(org.example.meetingbe.service.vip.VipQuotaService.class);
    MeetingAiController controller = new MeetingAiController(meetings, users, participants, access, rag, quota);
    Meeting room; User user;
    @BeforeEach void setup() {
        room = new Meeting(); room.setId(1L); user = new User(); user.setId(2L);
        when(meetings.findByCode("room")).thenReturn(room); when(users.findByUserName("user")).thenReturn(user);
    }
    @Test void anonymousCannotReadNotesOrCallRag() {
        assertEquals(401, assertThrows(ResponseStatusException.class, () -> controller.ask("room", new MeetingAiController.Question("test"), null)).getStatusCode().value());
        verifyNoInteractions(rag);
    }
    @Test void departedAndRemovedMembersAreRejected() {
        var auth = new UsernamePasswordAuthenticationToken("user", "", List.of());
        var member = new Participants(LocalDateTime.now(), LocalDateTime.now(), room, user);
        when(participants.findByUserIdAndMeetingId(2L, 1L)).thenReturn(member);
        assertThrows(ResponseStatusException.class, () -> controller.ask("room", new MeetingAiController.Question("test"), auth));
        member.setLeftAt(null); member.setRemoved(true);
        assertThrows(ResponseStatusException.class, () -> controller.ask("room", new MeetingAiController.Question("test"), auth));
        verifyNoInteractions(rag);
    }
    @Test void adminAndUserUseOnlyAuthenticatedIdentity() {
        when(participants.findByUserIdAndMeetingId(2L, 1L)).thenReturn(new Participants(LocalDateTime.now(), null, room, user));
        var reply = new MeetingRagService.Reply("answer", List.of(), "scope", "coverage", false);
        when(rag.answer(2L, room, "test")).thenReturn(reply);
        for (String role : List.of("ADMIN", "USER")) {
            var auth = new UsernamePasswordAuthenticationToken("user", "", List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(role)));
            assertEquals(reply, controller.ask("room", new MeetingAiController.Question(" test "), auth));
        }
        verify(rag, times(2)).answer(2L, room, "test");
    }
    @Test void failedGenerationReleasesBusyFlag() {
        when(participants.findByUserIdAndMeetingId(2L, 1L)).thenReturn(new Participants(LocalDateTime.now(), null, room, user));
        var auth = new UsernamePasswordAuthenticationToken("user", "", List.of());
        when(rag.answer(2L, room, "test")).thenThrow(new IllegalStateException("temporary"))
            .thenReturn(new MeetingRagService.Reply("recovered", List.of(), "", "", false));
        assertThrows(IllegalStateException.class, () -> controller.ask("room", new MeetingAiController.Question("test"), auth));
        assertEquals("recovered", controller.ask("room", new MeetingAiController.Question("test"), auth).answer());
    }
    @Test void missingRoomConnectionNeverCallsRagAndHasStableErrorCode() {
        when(participants.findByUserIdAndMeetingId(2L,1L)).thenReturn(new Participants(LocalDateTime.now(),null,room,user));
        var auth=new UsernamePasswordAuthenticationToken("user","",List.of());
        doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Kết nối bị gián đoạn"))
                .when(access).requireForAi(room,user);
        var error=assertThrows(ResponseStatusException.class,()->controller.ask("room",new MeetingAiController.Question("Hôm qua có sự kiện gì?"),auth));
        assertEquals(409,error.getStatusCode().value());
        assertEquals("MEETING_CONNECTION_REQUIRED",controller.error(error).getBody().get("code"));
        verifyNoInteractions(rag);
    }
}
