package org.example.meetingbe.repository;
import org.example.meetingbe.model.MeetingAccessAudit;
import org.springframework.data.jpa.repository.JpaRepository;
public interface MeetingAccessAuditRepository extends JpaRepository<MeetingAccessAudit, Long> {}
