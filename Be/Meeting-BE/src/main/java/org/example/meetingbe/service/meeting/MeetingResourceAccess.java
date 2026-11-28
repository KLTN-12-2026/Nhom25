package org.example.meetingbe.service.meeting;

import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MeetingResourceAccess {
    private final IMeetingRepo meetings;
    private final IUserRepo users;
    private final IParticipantsRepo participants;
    private final MeetingRoomSessions sessions;
    public MeetingResourceAccess(IMeetingRepo meetings, IUserRepo users, IParticipantsRepo participants, MeetingRoomSessions sessions) {
        this.meetings = meetings; this.users = users; this.participants = participants; this.sessions = sessions;
    }
    public Meeting require(Long id, Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        Meeting m = meetings.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        require(m, users.findByUserName(auth.getName())); return m;
    }
    public void require(Meeting m, User u) {
        if (m == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (u == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        Participants p = participants.findByUserIdAndMeetingId(u.getId(), m.getId());
        boolean owner = m.getUser() != null && u.getId().equals(m.getUser().getId())
                || m.getCreator() != null && u.getId().equals(m.getCreator().getId());
        if (Boolean.TRUE.equals(u.getStatus()) || p != null && p.isRemoved()
                || !owner && (p == null || p.getJoinAt() == null)
                || m.getEndTime() == null && !sessions.online(m.getCode(), u.getId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn chưa có quyền truy cập nội dung cuộc họp.");
    }
}
