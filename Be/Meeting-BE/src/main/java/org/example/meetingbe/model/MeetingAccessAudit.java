package org.example.meetingbe.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
public class MeetingAccessAudit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long meetingId;
    public Long actorId;
    public Long targetId;
    public String action;
    public Instant createdAt;
    public MeetingAccessAudit() {}
    public MeetingAccessAudit(Long meeting, Long actor, Long target, String action) {
        this.meetingId = meeting; this.actorId = actor; this.targetId = target;
        this.action = action; this.createdAt = Instant.now();
    }
}
