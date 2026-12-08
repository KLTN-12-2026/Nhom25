package org.example.meetingbe.service.meetingAi;

import org.example.meetingbe.repository.MeetingNoteRepository.HistoryNote;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MeetingNoteSearchTest {
    @Test void findsSavedDatesWithUnaccentedNaturalQuestion() {
        HistoryNote note = mock(HistoryNote.class);
        when(note.getTitle()).thenReturn("Kiểm thử AI");
        when(note.getContent()).thenReturn("Ngày 07/12/2026: Ngày kiểm thử và chốt tài liệu lần cuối cùng.");
        var result = MeetingNoteSearch.find("Ngay chot tai lieu la ngay nao?", List.of(note));
        assertEquals(1, result.size()); assertTrue(result.get(0).content().contains("07/12/2026"));
    }
}
