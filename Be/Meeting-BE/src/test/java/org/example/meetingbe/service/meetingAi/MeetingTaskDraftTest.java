package org.example.meetingbe.service.meetingAi;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MeetingTaskDraftTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private final String quote="An phụ trách kiểm thử đăng nhập trước ngày 12/12/2026.";
    private List<MeetingRagService.Source> sources() {
        return List.of(new MeetingRagService.Source("N1",1L,5L,"room","Kiểm thử",LocalDateTime.of(2026,12,8,9,0),Instant.EPOCH,quote));
    }
    private Map<String,Object> item(String assignee,String dueDate,String status,String sourceId,String evidence,List<String> adjusted) {
        return Map.of("id","T1","title","Kiểm thử đăng nhập","assignee",assignee,"dueDate",dueDate,"status",status,
                "evidence",List.of(Map.of("sourceId",sourceId,"quote",evidence)),"userAdjustedFields",adjusted);
    }
    private MeetingTaskDraft parse(Map<String,Object> item,MeetingTaskDraft previous,String question) throws IOException {
        return MeetingTaskDraft.parse(mapper.valueToTree(Map.of("tasks",List.of(item))),sources(),previous,question);
    }
    @Test void extractsGroundedFieldsAndDoesNotInferStatusFromAssignment() throws Exception {
        var draft=parse(item("An","12/12/2026","UNKNOWN","N1",quote,List.of()),MeetingTaskDraft.empty(),"Trích xuất công việc");
        assertEquals("An",draft.items().get(0).assignee());
        assertTrue(draft.render().contains("Trạng thái: Chưa xác định"));
        assertTrue(draft.render().contains("[N1]")); assertTrue(draft.render().contains("chưa lưu"));
    }
    @Test void missingAssigneeAndDeadlineRemainUnknown() throws Exception {
        String evidence="Cần làm kiểm thử đăng nhập.";
        var source=new MeetingRagService.Source("N1",1L,5L,"room","Kiểm thử",null,Instant.EPOCH,evidence);
        var draft=MeetingTaskDraft.parse(mapper.valueToTree(Map.of("tasks",List.of(item("","","TODO","N1",evidence,List.of())))),
                List.of(source),MeetingTaskDraft.empty(),"Trích xuất");
        assertTrue(draft.render().contains("Người phụ trách: Chưa xác định"));
        assertTrue(draft.render().contains("Hạn hoàn thành: Chưa xác định"));
    }
    @Test void rejectsInventedEvidenceFieldsAndCompletion() {
        for(var data:List.of(item("An","12/12/2026","UNKNOWN","N99",quote,List.of()),
                item("An","12/12/2026","UNKNOWN","N1","Trích dẫn không có thật",List.of()),
                item("Minh","12/12/2026","UNKNOWN","N1",quote,List.of()),
                item("An","30/12/2026","UNKNOWN","N1",quote,List.of()),
                item("An","12/12/2026","DONE","N1",quote,List.of())))
            assertThrows(IOException.class,()->parse(data,MeetingTaskDraft.empty(),"Trích xuất công việc"));
    }
    @Test void userDeadlineEditIsMarkedAsDraftAndRetainedOnNextEdit() throws Exception {
        var original=parse(item("An","12/12/2026","UNKNOWN","N1",quote,List.of()),MeetingTaskDraft.empty(),"Trích xuất");
        var changed=parse(item("An","15/12/2026","UNKNOWN","N1",quote,List.of("dueDate")),original,"Đổi deadline T1 sang 15/12/2026");
        assertTrue(changed.render().contains("15/12/2026 (bạn chỉnh trong bản nháp)"));
        var next=parse(item("Bình","15/12/2026","UNKNOWN","N1",quote,List.of("dueDate","assignee")),changed,"Đổi người phụ trách T1 sang Bình");
        assertEquals("15/12/2026",next.items().get(0).dueDate());
        assertEquals("Bình",next.items().get(0).assignee());
    }
    @Test void rejectsUnrequestedChangesAndChangedTaskIdentity() throws Exception {
        var original=parse(item("An","12/12/2026","UNKNOWN","N1",quote,List.of()),MeetingTaskDraft.empty(),"Trích xuất");
        assertThrows(IOException.class,()->parse(item("An","30/12/2026","UNKNOWN","N1",quote,List.of("dueDate")),original,"Đổi deadline T1 sang 15/12/2026"));
        assertThrows(IOException.class,()->parse(item("An","15/12/2026","UNKNOWN","N1",quote,List.of("dueDate")),original,"Đổi deadline T2 sang 15/12/2026"));
        var changed=new HashMap<>(item("An","12/12/2026","UNKNOWN","N1",quote,List.of())); changed.put("id","T2");
        assertThrows(IOException.class,()->parse(changed,original,"Đổi deadline T1"));
    }
    @Test void emptyTasksHaveExplicitNoEvidenceResponse() throws Exception {
        var empty=MeetingTaskDraft.parse(mapper.readTree("{\"tasks\":[]}"),sources(),MeetingTaskDraft.empty(),"Trích xuất");
        assertTrue(empty.items().isEmpty()); assertTrue(empty.render().contains("Chưa tìm thấy công việc"));
    }
    @Test void actualSyntheticGeminiResponsesPassBackendValidation() throws Exception {
        // Captured from a synthetic-only real-provider trial, not from personal database notes.
        try(var stream=getClass().getResourceAsStream("/ai/task-trial-response.json")) {
            assertNotNull(stream); var responses=mapper.readTree(stream);
            var source=new MeetingRagService.Source("N1",1L,5L,"qa","Synthetic QA",null,Instant.EPOCH,
                    "An phụ trách kiểm thử đăng nhập trước ngày 12/12/2026. Bình đang viết tài liệu. Thời tiết hôm nay trời nắng.");
            var original=MeetingTaskDraft.parse(responses.get(0),List.of(source),MeetingTaskDraft.empty(),"Trích xuất công việc từ ghi chú cuộc họp này");
            assertEquals(2,original.items().size());
            assertEquals("UNKNOWN",original.items().get(0).status());
            assertEquals("IN_PROGRESS",original.items().get(1).status());
            var edited=MeetingTaskDraft.parse(responses.get(1),List.of(source),original,"Đổi deadline T1 sang 15/12/2026");
            assertEquals("15/12/2026",edited.items().get(0).dueDate());
            assertEquals(List.of("dueDate"),edited.items().get(0).userAdjustedFields());
            assertEquals(original.items().get(1),edited.items().get(1));
        }
    }
}
