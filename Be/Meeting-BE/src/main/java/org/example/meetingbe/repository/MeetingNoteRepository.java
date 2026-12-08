package org.example.meetingbe.repository;

import org.example.meetingbe.model.MeetingNote;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface MeetingNoteRepository extends JpaRepository<MeetingNote, Long> {
    interface AiNote {
        Long getNoteId();
        Long getMeetingId();
        String getMeetingTitle();
        String getRoomCode();
        java.time.LocalDateTime getMeetingStartedAt();
        java.time.Instant getUpdatedAt();
        String getContent();
    }
    @Query("""
            select n.id as noteId, m.id as meetingId, m.title as meetingTitle, m.code as roomCode,
                   coalesce(m.startTime, m.createAt) as meetingStartedAt, n.updatedAt as updatedAt, n.content as content
            from MeetingNote n join n.meeting m
            where n.author.id = :authorId and (:meetingId is null or m.id = :meetingId)
              and (:excludedMeetingId is null or m.id <> :excludedMeetingId)
              and (:fromTime is null or coalesce(m.startTime, m.createAt) >= :fromTime)
              and (:untilTime is null or coalesce(m.startTime, m.createAt) < :untilTime)
              and not exists (select p.id from Participants p where p.meeting = m
                              and p.user.id = :authorId and p.removed = true)
            order by coalesce(m.startTime, m.createAt) desc, n.updatedAt desc, n.id desc
            """)
    List<AiNote> findAiNotes(Long authorId, Long meetingId, Long excludedMeetingId,
            java.time.LocalDateTime fromTime, java.time.LocalDateTime untilTime,
            org.springframework.data.domain.Pageable pageable);
    Optional<MeetingNote> findFirstByMeetingIdAndAuthorIdOrderByIdAsc(Long meetingId, Long authorId);
    Optional<MeetingNote> findByIdAndMeetingIdAndAuthorId(Long id, Long meetingId, Long authorId);
    List<MeetingNote> findAllByMeetingIdAndAuthorIdOrderByIdAsc(Long meetingId, Long authorId);

    interface HistoryNote {
        String getTitle();
        String getContent();
    }

    @Query("""
            select m.title as title, n.content as content
            from MeetingNote n join n.meeting m
            where n.author.id = :authorId and n.id <> :excludedNoteId
            order by n.updatedAt desc, n.id desc
            """)
    List<HistoryNote> findPersonalHistory(Long authorId, Long excludedNoteId);
}
