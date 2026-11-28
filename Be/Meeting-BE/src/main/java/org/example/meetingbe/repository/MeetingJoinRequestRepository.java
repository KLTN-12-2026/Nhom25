package org.example.meetingbe.repository;

import org.example.meetingbe.model.MeetingJoinRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface MeetingJoinRequestRepository extends JpaRepository<MeetingJoinRequest, Long> {
    Optional<MeetingJoinRequest> findByMeetingIdAndUserId(Long meetingId, Long userId);
    List<MeetingJoinRequest> findByMeetingIdAndStatusOrderByRequestedAtAsc(Long meetingId, String status);
}
