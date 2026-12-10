package org.example.meetingbe.service.meetingAi;
import org.example.meetingbe.model.Meeting;
import org.example.meetingbe.repository.MeetingNoteRepository;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;
import java.time.*;
import java.util.*;
import java.util.stream.LongStream;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class MeetingRagServiceTest {
    @Test void savedNoteSummaryDefaultsToPersonalHistoryUnlessRoomIsExplicit() {
        var plan=MeetingQuestionPlanner.resolve("Tổng hợp nội dung ghi chú đã train",null,LocalDate.of(2026,12,10));
        assertEquals(MeetingQuestionPlanner.Scope.HISTORY,plan.scope());
        assertEquals(MeetingQuestionPlanner.Scope.CURRENT,MeetingQuestionPlanner.resolve(
                "Tổng hợp nội dung ghi chú đã train trong cuộc họp này",null,LocalDate.of(2026,12,10)).scope());
    }
    @Test void differentlyWordedQuestionStillSuppliesPersonalNotesToGemini() {
        when(notes.findAiNotes(eq(2L),isNull(),isNull(),isNull(),isNull(),any()))
                .thenReturn(List.of(note(1,"An phụ trách kiểm thử đăng nhập.")));
        var reply=rag.answer(2L,room,"Ai đảm nhiệm phần xác thực?");
        assertTrue(reply.generated()); assertEquals(List.of(1L),reply.sources().stream().map(MeetingRagService.Source::noteId).toList());
        verify(ai).answerRag(eq("Ai đảm nhiệm phần xác thực?"),any());
    }
    @Test void followUpAfterSummaryKeepsTheWholeDiscussedSourceSet() {
        var entries=LongStream.rangeClosed(1,12).mapToObj(id->note(id,"An kiểm thử; Bình chốt tài liệu.")).toList();
        when(notes.findAiNotes(eq(2L),isNull(),isNull(),isNull(),isNull(),any())).thenReturn(entries);
        rag.answer(2L,room,"Tóm tắt tất cả ghi chú của tôi");
        var reply=rag.answer(2L,room,"Vậy ai phụ trách?");
        assertTrue(reply.generated());
        var contexts=ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai,times(2)).answerRag(anyString(),contexts.capture());
        assertEquals(12,contexts.getValue().sources().size());
        assertFalse(contexts.getValue().conversation().isEmpty());
    }
    MeetingNoteRepository notes; MeetingAiService ai; MeetingRagService rag; Meeting room;
    final LocalDate today = LocalDate.of(2026,12,8);
    @BeforeEach void setup() {
        notes = mock(MeetingNoteRepository.class); ai = mock(MeetingAiService.class);
        rag = new MeetingRagService(notes, ai, Clock.fixed(Instant.parse("2026-12-07T18:30:00Z"), ZoneOffset.UTC), ZoneId.of("Asia/Ho_Chi_Minh"));
        room = new Meeting(); room.setId(5L); room.setTitle("Hiện tại"); room.setCode("current");
        when(ai.answerRag(anyString(), any())).thenReturn("Theo ghi chú [N1].");
    }
    MeetingNoteRepository.AiNote note(long id, String content) {
        return note(id, 5L, "Hiện tại", "current", content);
    }
    MeetingNoteRepository.AiNote note(long id, long meetingId, String title, String code, String content) {
        return new MeetingNoteRepository.AiNote() {
            public Long getNoteId() { return id; }
            public Long getMeetingId() { return meetingId; }
            public String getRoomCode() { return code; }
            public String getMeetingTitle() { return title; }
            public LocalDateTime getMeetingStartedAt() { return today.atTime(9,0); }
            public Instant getUpdatedAt() { return Instant.parse("2026-12-08T02:00:00Z"); }
            public String getContent() { return content; }
        };
    }
    @Test void dateUsesServerClockAndTimezoneWithoutNotesOrGemini() {
        var result = rag.answer(2L, room, "Ngày hôm nay ngày mấy?");
        assertTrue(result.answer().contains("08/12/2026")); assertFalse(result.generated());
        verifyNoInteractions(notes, ai);
    }
    @Test void currentSummaryIncludesAllPersonalNotesAndOnlyCurrentRoom() {
        when(notes.findAiNotes(eq(2L), eq(5L), isNull(), isNull(), isNull(), any())).thenReturn(List.of(note(1,"Kiểm thử AI."),note(2,"Chốt tài liệu.")));
        var result = rag.answer(2L, room, "Tóm tắt cuộc họp hiện tại");
        assertEquals(2, result.sources().size()); assertTrue(result.generated());
        var context = ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai).answerRag(anyString(), context.capture());
        assertEquals("2026-12-08", context.getValue().currentDate());
        verify(notes).findAiNotes(eq(2L), eq(5L), isNull(), isNull(), isNull(), any());
    }
    @Test void productQuestionsUseProjectKnowledgeWithoutQueryingNotes() {
        var questions = List.of("DTU MEET có tính năng gì?", "Điểm thưởng là gì?", "Chuyen host the nao?",
                "DTU MEET làm gì?", "Hướng dẫn đổi mật khẩu trong DTU MEET");
        doReturn("Hướng dẫn sử dụng DTU MEET.").when(ai).answerRag(anyString(), any());

        for (String question : questions) {
            var reply = rag.answer(2L, room, question);
            assertTrue(reply.generated(), question);
            assertTrue(reply.sources().isEmpty(), question);
            assertEquals("Hướng dẫn sử dụng DTU MEET.", reply.answer(), question);
        }

        verifyNoInteractions(notes);
        var contexts = ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai, times(questions.size())).answerRag(anyString(), contexts.capture());
        for (var context : contexts.getAllValues()) {
            assertEquals("HELP", context.intent());
            assertTrue(context.sources().isEmpty());
        }
    }
    @Test void naturalQuestionFindsAMatchingNoteOnALaterPageOfPersonalHistory() {
        var firstPage = LongStream.rangeClosed(1, 200)
                .mapToObj(id -> note(id, "Bình phụ trách kiểm thử."))
                .toList();
        String historicalContent = "Ngô Quyền đánh tan quân Nam Hán vào năm 938.";
        var olderNote = note(201L, 4L, "Lịch sử", "previous", historicalContent);
        var firstRequest = PageRequest.of(0, 200);
        var secondRequest = PageRequest.of(1, 200);
        when(notes.findAiNotes(2L, null, null, null, null, firstRequest)).thenReturn(firstPage);
        when(notes.findAiNotes(2L, null, null, null, null, secondRequest)).thenReturn(List.of(olderNote));

        var reply = rag.answer(2L, room, "Vua Ngo Quyen danh tan quan Nam Han vao nam nao?");

        assertTrue(reply.generated());
        assertEquals(List.of(201L), reply.sources().stream().map(MeetingRagService.Source::noteId).toList());
        assertEquals(4L, reply.sources().get(0).meetingId());
        assertEquals(historicalContent, reply.sources().get(0).excerpt());
        verify(notes).findAiNotes(2L, null, null, null, null, firstRequest);
        verify(notes).findAiNotes(2L, null, null, null, null, secondRequest);
        verifyNoMoreInteractions(notes);
    }
    @Test void noteQuestionWithProductTermsUsesOnlyRequestingAuthorsNotesInExplicitRoom() {
        when(notes.findAiNotes(eq(2L), eq(5L), isNull(), isNull(), isNull(), any()))
                .thenReturn(List.of(note(11L, "An kiểm thử chức năng đăng nhập DTU MEET.")));
        String question = "Theo ghi chú của tôi trong cuộc họp hiện tại, ai kiểm thử đăng nhập DTU MEET?";

        var reply = rag.answer(2L, room, question);

        assertTrue(reply.generated());
        assertEquals("Cuộc họp hiện tại", reply.scope());
        assertEquals(List.of(11L), reply.sources().stream().map(MeetingRagService.Source::noteId).toList());
        verify(notes).findAiNotes(eq(2L), eq(5L), isNull(), isNull(), isNull(), any());
        verifyNoMoreInteractions(notes);
        var context = ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai).answerRag(eq(question), context.capture());
        assertEquals("LOOKUP", context.getValue().intent());
        assertEquals(reply.sources(), context.getValue().sources());
    }
    @Test void shortRecapQuestionUsesYesterdayNotesWithoutRequiringMatchingKeywords() {
        var from = today.minusDays(1).atStartOfDay();
        var until = today.atStartOfDay();
        when(notes.findAiNotes(eq(2L), isNull(), isNull(), eq(from), eq(until), any()))
                .thenReturn(List.of(note(14L, 4L, "Kiểm thử", "previous", "An chuẩn bị ba kịch bản kiểm thử.")));

        var reply = rag.answer(2L, room, "Hôm qua họp gì?");

        assertTrue(reply.generated());
        assertEquals(14L, reply.sources().get(0).noteId());
        verify(notes).findAiNotes(eq(2L), isNull(), isNull(), eq(from), eq(until), any());
    }
    @Test void emptyRoomNotesGiveConcreteInstructionsWithoutCallingGemini() {
        when(notes.findAiNotes(eq(2L), eq(5L), isNull(), isNull(), isNull(), any()))
                .thenReturn(List.of(note(14L, "  ")));

        var reply = rag.answer(2L, room, "Tóm tắt cuộc họp hiện tại");

        assertFalse(reply.generated());
        assertTrue(reply.sources().isEmpty());
        assertTrue(reply.answer().contains("Chưa có ghi chú cá nhân"));
        assertTrue(reply.answer().contains("Lưu ghi chú"));
        verifyNoInteractions(ai);
    }
    @Test void roomLookupUsesPersonalRoomNotesWhenQuestionUsesDifferentWords() {
        when(notes.findAiNotes(eq(2L), eq(5L), isNull(), isNull(), isNull(), any()))
                .thenReturn(List.of(note(14L, "Gửi tài liệu đến giảng viên vào thứ Sáu.")));
        String question = "Trong cuộc họp hiện tại, hạn nộp là lúc nào?";

        var reply = rag.answer(2L, room, question);

        assertTrue(reply.generated());
        assertTrue(reply.coverage().contains("không trùng từ khóa"));
        assertEquals(List.of(14L), reply.sources().stream().map(MeetingRagService.Source::noteId).toList());
        verify(notes).findAiNotes(eq(2L), eq(5L), isNull(), isNull(), isNull(), any());
        verifyNoMoreInteractions(notes);
    }
    @Test void roomLookupPrefersMatchingExcerptsToUnmatchedOnes() {
        when(notes.findAiNotes(eq(2L), eq(5L), isNull(), isNull(), isNull(), any()))
                .thenReturn(List.of(note(14L, "An chuẩn bị kiểm thử."), note(15L, "Hạn nộp là thứ Sáu.")));

        var reply = rag.answer(2L, room, "Trong cuộc họp này, hạn nộp là lúc nào?");

        assertEquals(List.of(15L), reply.sources().stream().map(MeetingRagService.Source::noteId).toList());
    }
    @Test void historyLookupWithNoMatchUsesCandidatesWithoutInventingAnAnswer() {
        when(notes.findAiNotes(eq(2L), isNull(), isNull(), isNull(), isNull(), any()))
                .thenReturn(List.of(note(14L, "An chuẩn bị kiểm thử.")));

        when(ai.answerRag(anyString(), any())).thenReturn("Chưa tìm thấy hạn nộp trong các đoạn ghi chú được cấp.");
        var reply = rag.answer(2L, room, "Hạn nộp là lúc nào?");

        assertTrue(reply.generated());
        assertEquals(List.of(14L), reply.sources().stream().map(MeetingRagService.Source::noteId).toList());
        assertTrue(reply.coverage().contains("không trùng từ khóa"));
        assertTrue(reply.answer().contains("Chưa tìm thấy hạn nộp"));
        verify(ai).answerRag(eq("Hạn nộp là lúc nào?"), any());
    }
    @Test void requestForAllPersonalNotesUsesHistorySummary() {
        when(notes.findAiNotes(eq(2L), isNull(), isNull(), isNull(), isNull(), any()))
                .thenReturn(List.of(note(1L, "Chốt tài liệu."), note(2L, 4L, "Họp tiến độ", "previous", "Kiểm thử AI.")));

        var reply = rag.answer(2L, room, "Liệt kê tất cả ghi chú của tôi");

        assertTrue(reply.generated());
        assertEquals(List.of(1L, 2L), reply.sources().stream().map(MeetingRagService.Source::noteId).toList());
        var context = ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai).answerRag(anyString(), context.capture());
        assertEquals("SUMMARY", context.getValue().intent());
        verify(notes).findAiNotes(eq(2L), isNull(), isNull(), isNull(), isNull(), any());
    }
    @Test void todayFiltersMeetingDatesBeforeRetrieval() {
        rag.answer(2L, room, "Các cuộc họp hôm nay có nội dung gì?");
        verify(notes).findAiNotes(eq(2L), isNull(), isNull(), eq(today.atStartOfDay()), eq(today.plusDays(1).atStartOfDay()), any());
        verifyNoInteractions(ai);
    }
    @Test void scopeSwitchDropsOldConversationAndFollowUpKeepsNewScope() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
            .thenReturn(List.of(note(1,"Thanh toán giao cho Minh.")));
        rag.answer(2L, room, "Tóm tắt tất cả lịch sử ghi chú");
        rag.answer(2L, room, "Vậy trong cuộc họp hiện giờ");
        var contexts = ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai,times(2)).answerRag(anyString(), contexts.capture());
        assertTrue(contexts.getAllValues().get(1).conversation().isEmpty());
        assertEquals("Cuộc họp hiện tại", contexts.getAllValues().get(1).scope());
        rag.answer(2L, room, "Thêm chi tiết");
        verify(notes,times(2)).findAiNotes(eq(2L),eq(5L),isNull(),isNull(),isNull(),any());
    }
    @Test void oversizedSummaryDoesNotPretendToCoverEverythingOrCallModel() {
        when(notes.findAiNotes(eq(2L),eq(5L),isNull(),isNull(),isNull(),any()))
            .thenReturn(List.of(note(1,"A".repeat(10000)),note(2,"B".repeat(10000))));
        var result = rag.answer(2L,room,"Tổng hợp cuộc họp hiện tại");
        assertFalse(result.generated()); assertTrue(result.answer().contains("quá lớn")); verifyNoInteractions(ai);
    }
    @Test void sessionsAreIsolatedByUserAndRoom() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
            .thenReturn(List.of(note(1,"Thanh toán giao cho Minh.")));
        rag.answer(2L,room,"Tóm tắt tất cả lịch sử ghi chú");
        when(notes.findAiNotes(eq(3L),isNull(),isNull(),isNull(),isNull(),any()))
                .thenReturn(List.of(note(3,"An xử lý API.")));
        rag.answer(3L,room,"Ai xử lý API?");
        verify(notes).findAiNotes(eq(3L),isNull(),isNull(),isNull(),isNull(),any());
        verify(ai).answerRag(eq("Tóm tắt tất cả lịch sử ghi chú"), any());
        var context=ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai).answerRag(eq("Ai xử lý API?"),context.capture());
        assertFalse(context.getValue().memory().continuing()); assertTrue(context.getValue().conversation().isEmpty());
        assertEquals("An xử lý API.",context.getValue().sources().get(0).excerpt());
        verifyNoMoreInteractions(ai);
    }
    @Test void fallbackNeverSearchesAnotherRoomWhenCurrentRoomWasExplicit() {
        var reply=rag.answer(2L,room,"Trong cuộc họp này ai đảm nhiệm phần xác thực?");
        assertFalse(reply.generated());
        verify(notes).findAiNotes(eq(2L),eq(5L),isNull(),isNull(),isNull(),any());
        verifyNoMoreInteractions(notes); verifyNoInteractions(ai);
    }
    @Test void largeHistoryScanIsBoundedAndReportsIncompleteCoverage() {
        var page=LongStream.rangeClosed(1,200).mapToObj(id->note(id,"Ghi chú mẫu.")).toList();
        when(notes.findAiNotes(eq(2L),isNull(),isNull(),isNull(),isNull(),any())).thenReturn(page);
        var reply=rag.answer(2L,room,"Ai đảm nhiệm phần xác thực?");
        verify(notes,times(10)).findAiNotes(eq(2L),isNull(),isNull(),isNull(),isNull(),any());
        assertTrue(reply.generated()); assertTrue(reply.coverage().contains("chưa đại diện toàn bộ"));
        var context=ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai).answerRag(anyString(),context.capture());
        assertFalse(context.getValue().completeCoverage());
    }
    @Test void plannerDistinguishesTaskModesAndPluralHistory() {
        var plan = MeetingQuestionPlanner.resolve("Đề xuất kế hoạch tuần này",null,today);
        assertEquals(MeetingQuestionPlanner.Intent.PLAN,plan.intent()); assertEquals(today.minusDays(1),plan.from());
        assertEquals(MeetingQuestionPlanner.Intent.ANALYSIS,MeetingQuestionPlanner.resolve("Phân tích rủi ro cuộc họp hiện tại",null,today).intent());
        assertEquals(MeetingQuestionPlanner.Scope.HISTORY,MeetingQuestionPlanner.resolve("Tóm tắt các cuộc họp trước",null,today).scope());
        assertEquals(MeetingQuestionPlanner.Intent.HELP,MeetingQuestionPlanner.resolve("Làm sao lưu ghi chú?",null,today).intent());
        assertNotEquals(MeetingQuestionPlanner.Intent.CLOCK,MeetingQuestionPlanner.resolve("Hôm nay là ngày kiểm thử không?",null,today).intent());
    }
    @Test void invalidOrUnclearDatesAskForClarification() {
        assertFalse(MeetingQuestionPlanner.resolve("Tóm tắt cuộc họp ngày 31/02/2026",null,today).clarification().isEmpty());
        assertFalse(MeetingQuestionPlanner.resolve("Tổng hợp tháng trước",null,today).clarification().isEmpty());
        var plan=MeetingQuestionPlanner.resolve("Tóm tắt từ 01/12/2026 đến 07/12/2026",null,today);
        assertEquals(LocalDate.of(2026,12,1),plan.from()); assertEquals(today,plan.until());
    }
    @Test void workSequenceKeepsTopicScopeAndDraftWithoutExtraModelCalls() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
                .thenReturn(List.of(note(1,"An kiểm thử đăng nhập; Bình chốt tài liệu.")));
        rag.answer(2L, room, "Tổng hợp công việc tuần này");
        rag.answer(2L, room, "Việc nào cần ưu tiên?");
        rag.answer(2L, room, "Lập kế hoạch cho những việc đó");
        var contexts = ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai,times(3)).answerRag(anyString(), contexts.capture());
        var second = contexts.getAllValues().get(1); var third = contexts.getAllValues().get(2);
        assertEquals("PLAN", second.intent());
        assertTrue(second.memory().continuing());
        assertEquals("Tổng hợp công việc tuần này", third.memory().topic());
        assertEquals("Việc nào cần ưu tiên?", third.memory().lastRequest());
        assertEquals(List.of(1L), third.memory().focusNoteIds());
        assertEquals("Theo ghi chú [N1].", third.memory().lastDraft());
        assertEquals(today.minusDays(1).toString(), third.periodFrom());
    }
    @Test void changedNotesDiscardOldDraftAndConversationButKeepTopic() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
                .thenReturn(List.of(note(1,"An kiểm thử.")), List.of(note(1,"Bình kiểm thử.")));
        rag.answer(2L,room,"Tổng hợp công việc tuần này");
        rag.answer(2L,room,"Lập kế hoạch cho những việc đó");
        var contexts = ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai,times(2)).answerRag(anyString(),contexts.capture());
        var current = contexts.getValue();
        assertTrue(current.conversation().isEmpty()); assertEquals("",current.memory().lastDraft());
        assertTrue(current.sources().get(0).excerpt().contains("Bình"));
        assertEquals("Tổng hợp công việc tuần này",current.memory().topic());
    }
    @Test void independentTopicAndDifferentRoomDoNotReuseMemory() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
                .thenReturn(List.of(note(1,"An kiểm thử; Bình chốt tài liệu.")));
        rag.answer(2L,room,"Tổng hợp công việc tuần này");
        rag.answer(2L,room,"Tóm tắt tài liệu tuần này");
        var another = new Meeting(); another.setId(8L); another.setTitle("Khác");
        rag.answer(2L,another,"Lập kế hoạch cho những việc đó");
        var contexts = ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai,times(3)).answerRag(anyString(),contexts.capture());
        assertFalse(contexts.getAllValues().get(1).memory().continuing());
        assertTrue(contexts.getAllValues().get(1).conversation().isEmpty());
        assertFalse(contexts.getValue().memory().continuing());
    }
    @Test void failedCallDoesNotReplaceLastSuccessfulWorkContext() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
                .thenReturn(List.of(note(1,"An kiểm thử.")));
        rag.answer(2L,room,"Tổng hợp công việc tuần này");
        when(ai.answerRag(anyString(),any())).thenThrow(new IllegalStateException("provider unavailable"));
        assertThrows(IllegalStateException.class,()->rag.answer(2L,room,"Việc nào cần ưu tiên?"));
        doReturn("Đề xuất [N1].").when(ai).answerRag(anyString(),any());
        rag.answer(2L,room,"Lập kế hoạch cho những việc đó");
        var contexts=ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai,times(3)).answerRag(anyString(),contexts.capture());
        assertEquals("Tổng hợp công việc tuần này",contexts.getValue().memory().lastRequest());
    }
    @Test void missingEvidenceDoesNotReuseCachedDraftOrCallGemini() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
                .thenReturn(List.of(note(1,"An kiểm thử.")),List.of());
        rag.answer(2L,room,"Tổng hợp công việc tuần này");
        var result=rag.answer(2L,room,"Lập kế hoạch cho những việc đó");
        assertFalse(result.generated()); assertTrue(result.sources().isEmpty());
        verify(ai,times(1)).answerRag(anyString(),any());
    }
    @Test void conversationHasBoundedSizeAndClockDoesNotReplaceWorkTopic() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
                .thenReturn(List.of(note(1,"An kiểm thử.")));
        rag.answer(2L,room,"Tổng hợp công việc tuần này");
        for(int i=0;i<6;i++) rag.answer(2L,room,"Thêm chi tiết");
        rag.answer(2L,room,"Hôm nay ngày mấy?");
        rag.answer(2L,room,"Lập kế hoạch cho những việc đó");
        var contexts=ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai,times(8)).answerRag(anyString(),contexts.capture());
        assertEquals(8,contexts.getValue().conversation().size());
        assertEquals("Tổng hợp công việc tuần này",contexts.getValue().memory().topic());
    }
    private MeetingTaskDraft taskDraft(String deadline,List<String> adjusted) {
        return new MeetingTaskDraft(List.of(new MeetingTaskDraft.Item("T1","Kiểm thử","An",deadline,"UNKNOWN",
                List.of(new MeetingTaskDraft.Evidence("N1","An kiểm thử.")),adjusted)));
    }
    @Test void extractEditPlanWorkInChatAndSaveNeverWritesOrCallsModel() {
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
                .thenReturn(List.of(note(1,"An kiểm thử.")));
        var original=taskDraft("",List.of()); var changed=taskDraft("15/12/2026",List.of("dueDate"));
        when(ai.draftTasks(anyString(),any(),any())).thenReturn(original,changed);
        var result=rag.answer(2L,room,"Trích xuất công việc từ ghi chú tuần này");
        assertTrue(result.answer().contains("T1. Kiểm thử")); assertTrue(result.generated());
        var edited=rag.answer(2L,room,"Đổi deadline T1 sang 15/12/2026");
        assertTrue(edited.answer().contains("bạn chỉnh trong bản nháp"));
        verify(ai).draftTasks(eq("Đổi deadline T1 sang 15/12/2026"),any(),eq(original));
        rag.answer(2L,room,"Lập kế hoạch cho những việc đó");
        var context=ArgumentCaptor.forClass(MeetingRagService.Context.class);
        verify(ai).answerRag(anyString(),context.capture());
        assertEquals(changed.items(),context.getValue().memory().taskDraft());
        assertEquals(today.minusDays(1).toString(),context.getValue().periodFrom());
        clearInvocations(notes,ai);
        var save=rag.answer(2L,room,"Xác nhận lưu danh sách này");
        assertFalse(save.generated()); assertTrue(save.answer().contains("chưa hỗ trợ lưu"));
        verifyNoInteractions(notes,ai);
    }
    @Test void editingWithoutDraftOrWithChangedSourceAsksToExtractAgain() {
        var initial=rag.answer(2L,room,"Đổi deadline T1 sang 15/12/2026");
        assertFalse(initial.generated()); verifyNoInteractions(notes,ai);
        when(notes.findAiNotes(anyLong(), nullable(Long.class), nullable(Long.class), nullable(LocalDateTime.class), nullable(LocalDateTime.class), any()))
                .thenReturn(List.of(note(1,"An kiểm thử.")),List.of(note(1,"Bình kiểm thử.")));
        when(ai.draftTasks(anyString(),any(),any())).thenReturn(taskDraft("",List.of()));
        rag.answer(2L,room,"Trích xuất công việc tuần này");
        var changed=rag.answer(2L,room,"Đổi deadline T1 sang 15/12/2026");
        assertFalse(changed.generated()); assertTrue(changed.answer().contains("trích xuất lại"));
        verify(ai,times(1)).draftTasks(anyString(),any(),any());
    }
    @Test void deadlineValueDoesNotChangeOriginalMeetingPeriod() {
        var previous=MeetingQuestionPlanner.resolve("Trích xuất công việc tuần trước",null,today);
        var edit=MeetingQuestionPlanner.resolve("Đổi deadline T1 sang hôm nay",previous,today);
        assertEquals(MeetingQuestionPlanner.Intent.TASK_EDIT,edit.intent());
        assertEquals(previous.scope(),edit.scope()); assertEquals(previous.from(),edit.from());
        assertEquals(previous.until(),edit.until());
    }
    @Test void conversationalCurrentlyDoesNotOverrideYesterdayAndEventsUseSummary() {
        String question="Hiện tại xác định được ngày hôm qua có sự kiện gì không";
        var plan=MeetingQuestionPlanner.resolve(question,null,today);
        assertEquals(MeetingQuestionPlanner.Scope.YESTERDAY,plan.scope());
        assertEquals(MeetingQuestionPlanner.Intent.SUMMARY,plan.intent());
        when(notes.findAiNotes(eq(2L),isNull(),isNull(),eq(today.minusDays(1).atStartOfDay()),eq(today.atStartOfDay()),any()))
                .thenReturn(List.of(note(1,"An đã chốt tài liệu.")));
        var result=rag.answer(2L,room,question);
        assertTrue(result.generated()); assertEquals(1,result.sources().size());
        assertEquals(MeetingQuestionPlanner.Scope.CURRENT,MeetingQuestionPlanner.resolve("Nội dung cuộc họp hiện tại so với hôm qua",null,today).scope());
    }
}
