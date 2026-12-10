package org.example.meetingbe.service.meetingAi;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.meetingbe.model.Meeting;
import org.example.meetingbe.repository.MeetingNoteRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Explicit opt-in only: two real provider requests with synthetic notes, never database contents. */
@EnabledIfSystemProperty(named="ai.live-notes",matches="true")
class MeetingAiLiveNotesTest {
    @Test void realRagAnswersHistoricalNoteAndContextualFollowUp() throws Exception {
        String key=setting("GEMINI_API_KEY"), model=setting("GEMINI_CHAT_MODEL");
        assumeTrue(!key.isBlank() && !key.contains("${"),"No configured Gemini key available");
        if(model.isBlank()) model="gemini-3.5-flash-lite";
        var provider=new MeetingAiService(new ObjectMapper().findAndRegisterModules(),key,model,
                new ClassPathResource("ai/project-knowledge.txt"));
        var repository=mock(MeetingNoteRepository.class);
        var source=new MeetingNoteRepository.AiNote() {
            public Long getNoteId(){return 1L;}
            public Long getMeetingId(){return 4L;}
            public String getRoomCode(){return "synthetic-previous";}
            public String getMeetingTitle(){return "Synthetic QA";}
            public LocalDateTime getMeetingStartedAt(){return LocalDateTime.of(2026,12,7,9,0);}
            public Instant getUpdatedAt(){return Instant.parse("2026-12-07T02:00:00Z");}
            public String getContent(){return "An phụ trách kiểm thử đăng nhập, hoàn thành trước ngày 12/12/2026.";}
        };
        when(repository.findAiNotes(eq(2L),isNull(),isNull(),isNull(),isNull(),any())).thenReturn(List.of(source));
        var rag=new MeetingRagService(repository,provider,Clock.fixed(Instant.parse("2026-12-10T02:00:00Z"),ZoneOffset.UTC),ZoneId.of("Asia/Ho_Chi_Minh"));
        var room=new Meeting(); room.setId(5L); room.setCode("synthetic-current"); room.setTitle("Synthetic current");
        var reply=rag.answer(2L,room,"Ai đảm nhiệm phần xác thực?");
        assertTrue(reply.generated()); assertTrue(reply.answer().contains("An"));
        assertTrue(reply.answer().contains("[N1]")); assertEquals(4L,reply.sources().get(0).meetingId());
        var followUp=rag.answer(2L,room,"Vậy hạn chót của việc đó?");
        assertTrue(followUp.generated()); assertTrue(followUp.answer().contains("12/12/2026"));
        assertTrue(followUp.answer().contains("[N1]"));
    }
    private static String setting(String name) throws Exception {
        String value=Objects.toString(System.getenv(name),""); if(!value.isBlank()) return value;
        Path workspace=Path.of(".idea/workspace.xml"); if(!Files.exists(workspace)) return "";
        var factory=DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        try(var stream=Files.newInputStream(workspace)) {
            var nodes=factory.newDocumentBuilder().parse(stream).getElementsByTagName("env");
            for(int i=0;i<nodes.getLength();i++) {
                var item=(org.w3c.dom.Element)nodes.item(i);
                if(name.equals(item.getAttribute("name"))) return item.getAttribute("value");
            }
        }
        return "";
    }
}
