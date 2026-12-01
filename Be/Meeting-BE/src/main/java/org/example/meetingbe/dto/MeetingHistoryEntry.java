package org.example.meetingbe.dto;

import org.example.meetingbe.model.*;
import java.time.LocalDateTime;

/** Deliberately excludes nested account entities, password hashes and personal profiles. */
public record MeetingHistoryEntry(Long id, LocalDateTime joinAt, LocalDateTime leftAt,
                                  boolean removed, Room meeting) {
    public record Host(String userName, String email) {}
    public record Room(Long id, String code, String title, LocalDateTime endTime, Host user) {}
    public static MeetingHistoryEntry from(Participants p) {
        Meeting m = p.getMeeting();
        User creator = m.getCreator() != null ? m.getCreator() : m.getUser();
        Host host = creator == null ? null : new Host(creator.getUserName(), creator.getEmail());
        return new MeetingHistoryEntry(p.getId(), p.getJoinAt(), p.getLeftAt(), p.isRemoved(),
                new Room(m.getId(), m.getCode(), m.getTitle(), m.getEndTime(), host));
    }
}
