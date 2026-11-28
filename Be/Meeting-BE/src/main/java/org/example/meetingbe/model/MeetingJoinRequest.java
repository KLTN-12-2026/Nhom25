package org.example.meetingbe.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(uniqueConstraints = @UniqueConstraint(columnNames = {"meeting_id", "user_id"}))
public class MeetingJoinRequest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(name = "meeting_id", nullable = false) public Long meetingId;
    @Column(name = "user_id", nullable = false) public Long userId;
    @Column(nullable = false) public String status;
    public Instant requestedAt;
    public Instant expiresAt;
    public Long reviewedBy;
    public Instant reviewedAt;
    public long revision;
}
