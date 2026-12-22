package org.example.meetingbe.model;
import jakarta.persistence.*;
import java.time.Instant;
@Entity
@Table(indexes=@Index(name="vip_usage_lookup",columnList="user_id,feature,created_at"))
public class VipFeatureUsage {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    @Column(name="user_id") public Long userId;
    @Column(length=20) public String feature;
    @Column(length=12) public String state;
    @Column(name="created_at") public Instant createdAt;
}
