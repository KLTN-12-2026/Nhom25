package org.example.meetingbe.model;
import jakarta.persistence.*;
import java.time.Instant;
@Entity
public class VipGrant {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    public Long userId;
    @Column(nullable=false, unique=true, length=100) public String sourceReference;
    @Column(nullable=false, length=20) public String source;
    public int days;
    public Instant grantedAt;
    public Instant expiresAt;
}
