package org.example.meetingbe.service.meetingAi;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

class MeetingAiServiceTest {
    @Test void taskExtractionUsesStructuredSchemaAndGroundedSourcesInOneCall() throws Exception {
        var mapper=new ObjectMapper();
        String quote="An phụ trách kiểm thử trước ngày 12/12/2026.";
        var item=java.util.Map.of("id","T1","title","Kiểm thử","assignee","An","dueDate","12/12/2026","status","UNKNOWN",
                "evidence",java.util.List.of(java.util.Map.of("sourceId","N1","quote",quote)),"userAdjustedFields",java.util.List.of());
        String output=mapper.writeValueAsString(java.util.Map.of("tasks",java.util.List.of(item)));
        String body=mapper.writeValueAsString(java.util.Map.of("candidates",java.util.List.of(java.util.Map.of("finishReason","STOP",
                "content",java.util.Map.of("parts",java.util.List.of(java.util.Map.of("text",output)))))));
        var source=new MeetingRagService.Source("N1",8L,2L,"room","Test",null,java.time.Instant.EPOCH,quote);
        var context=new MeetingRagService.Context("2026-12-08","09:00","Asia/Ho_Chi_Minh",2L,"Test","TASKS","Cuộc họp hiện tại","","",
                java.util.List.of(),java.util.List.of(source),true);
        try(var fixture=new Provider(200,body,0)) {
            var draft=fixture.service.draftTasks("Trích xuất công việc",context,MeetingTaskDraft.empty());
            assertEquals("An",draft.items().get(0).assignee());
            var request=mapper.readTree(fixture.request);
            assertTrue(request.path("generationConfig").path("responseSchema").path("properties").has("tasks"));
            var input=mapper.readTree(request.path("contents").path(0).path("parts").path(0).path("text").asText());
            assertEquals("TASKS",input.path("retrieval").path("intent").asText());
            assertTrue(input.path("previousTasks").isEmpty());
        }
    }
    @Test void ragPayloadKeepsScopeAndSourcesAndRejectsInventedCitations() throws Exception {
        var source = new MeetingRagService.Source("N1", 8L, 2L, "room", "Tiến độ",
                java.time.LocalDateTime.of(2026, 12, 8, 9, 0), java.time.Instant.EPOCH, "Chốt tài liệu thứ sáu.");
        var context = new MeetingRagService.Context("2026-12-08", "09:00", "Asia/Ho_Chi_Minh", 2L,
                "Tiến độ", "SUMMARY", "Cuộc họp hiện tại", "", "", java.util.List.of(), java.util.List.of(source), true);
        for (String citation : new String[]{"N1", "N99"}) {
            String body = new ObjectMapper().writeValueAsString(java.util.Map.of("candidates", java.util.List.of(
                    java.util.Map.of("finishReason", "STOP", "content", java.util.Map.of("parts", java.util.List.of(
                            java.util.Map.of("text", "{\"inScope\":true,\"answer\":\"Chốt tài liệu [" + citation + "]\"}")))))));
            try (var fixture = new Provider(200, body, 0)) {
                if (citation.equals("N1")) assertEquals("Chốt tài liệu [N1]", fixture.service.answerRag("Tóm tắt", context));
                else assertEquals(502, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                        () -> fixture.service.answerRag("Tóm tắt", context)).getStatusCode().value());
                var request = new ObjectMapper().readTree(fixture.request);
                var input = new ObjectMapper().readTree(request.path("contents").path(0).path("parts").path(0).path("text").asText());
                assertEquals("2026-12-08", input.path("retrieval").path("currentDate").asText());
                assertEquals(8, input.path("retrieval").path("sources").path(0).path("noteId").asInt());
                assertEquals("SUMMARY", input.path("retrieval").path("intent").asText());
            }
        }
    }
    @Test void featureHelpUsesMenuLabelsWithoutExposingAppPaths() throws Exception {
        var mapper = new ObjectMapper();
        String answer = """
                Mở Điểm thưởng (/pages/components/rewards).
                Chọn [Thông tin cá nhân](https://meet.example/pages/components/user-info).
                Sau đó chọn Đổi mật khẩu (`/pages/components/account-password`).
                Đăng nhập ở mục Đăng nhập /auth/login.
                """;
        String output = mapper.writeValueAsString(java.util.Map.of("inScope", true, "answer", answer));
        String body = mapper.writeValueAsString(java.util.Map.of("candidates", java.util.List.of(
                java.util.Map.of("finishReason", "STOP", "content", java.util.Map.of("parts", java.util.List.of(
                        java.util.Map.of("text", output)))))));
        var context = new MeetingRagService.Context("2026-12-08", "09:00", "Asia/Ho_Chi_Minh", 2L,
                "Tiến độ", "HELP", "Hướng dẫn DTU MEET", "", "", java.util.List.of(), java.util.List.of(), true);
        try (var fixture = new Provider(200, body, 0)) {
            assertEquals("""
                    Mở Điểm thưởng.
                    Chọn Thông tin cá nhân.
                    Sau đó chọn Đổi mật khẩu.
                    Đăng nhập ở mục Đăng nhập.
                    """.strip(), fixture.service.answerRag("Tôi mở các mục này ở đâu?", context));
        }
    }
    @Test void naturalQuestionsAndFollowUpsKeepSavedAndHistoricalNotesInProviderPayload() throws Exception {
        String response = "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{\\\"inScope\\\":true,\\\"answer\\\":\\\"Theo ghi chú của bạn, ngày 07/12/2026.\\\"}\"}]}}]}";
        try (var fixture = new Provider(200, response, 0)) {
            String note = "Ngày 07/12/2026: Ngày kiểm thử và chốt tài liệu lần cuối cùng.";
            var history = java.util.List.of(new MeetingNoteSearch.Excerpt("Họp tiến độ", "Chốt tài liệu ngày 07/12/2026."));
            fixture.service.answer("Ngày chốt tài liệu là khi nào?", note, history);
            var mapper = new ObjectMapper();
            var request = mapper.readTree(fixture.request);
            var input = mapper.readTree(request.path("contents").path(0).path("parts").path(0).path("text").asText());
            assertEquals(note, input.path("savedNote").asText());
            assertEquals("Họp tiến độ", input.path("noteHistory").path(0).path("meetingTitle").asText());
            fixture.service.answer("Câu hỏi tôi hỏi có trong nội dung ghi chú", note, history, "Ngày chốt tài liệu là khi nào?");
            request = mapper.readTree(fixture.request);
            input = mapper.readTree(request.path("contents").path(0).path("parts").path(0).path("text").asText());
            assertEquals("Ngày chốt tài liệu là khi nào?", input.path("previousQuestion").asText());
            assertEquals(note, input.path("savedNote").asText());
        }
    }
    @Test void providerSuccessUsesFastConfig() throws Exception {
        try (var fixture = new Provider(200, "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{\\\"inScope\\\":true,\\\"answer\\\":\\\"Hello\\\"}\"}]}}]}", 0)) {
            assertEquals("Hello", fixture.service.answer("question", "", java.util.List.of()));
            assertTrue(fixture.request.contains("thinkingLevel"));
            assertTrue(fixture.request.contains("LOW"));
        }
    }

    @Test void overloadAndQuotaReturnActionableErrors() throws Exception {
        for (int status : new int[]{429, 503, 404}) {
            try (var fixture = new Provider(status, "{}", 0)) {
                var error = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> fixture.service.answer("question", "", java.util.List.of()));
                assertEquals(status == 404 ? 502 : status, error.getStatusCode().value());
            }
        }
    }

    @Test void slowProviderHasBoundedDeadline() throws Exception {
        try (var fixture = new Provider(200, "{}", 800)) {
            var error = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> fixture.service.answer("question", "", java.util.List.of()));
            assertEquals(504, error.getStatusCode().value());
        }
    }

    private static class Provider implements AutoCloseable {
        final com.sun.net.httpserver.HttpServer server;
        final MeetingAiService service;
        volatile String request = "";
        Provider(int status, String body, int delay) throws Exception {
            server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                request = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                try {
                    if (delay > 0) Thread.sleep(delay);
                    byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(status, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                finally { exchange.close(); }
            });
            server.start();
            service = new MeetingAiService(new ObjectMapper().findAndRegisterModules(), "synthetic-key", "gemini-3.5-flash-lite",
                new ByteArrayResource(new byte[0]), java.net.http.HttpClient.newHttpClient(),
                java.net.URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"),
                java.time.Duration.ofMillis(delay > 0 ? 150 : 3000), "LOW");
        }
        public void close() { server.stop(0); }
    }
    private final MeetingAiService service = new MeetingAiService(new ObjectMapper(), "", "test",
            new ByteArrayResource(new byte[0]));
    MeetingAiServiceTest() throws IOException {}

    @Test void outOfScopeNeverReturnsGeneratedAnswer() throws Exception {
        assertEquals(MeetingAiService.REFUSAL,
                service.parseAnswer("{\"inScope\":false,\"answer\":\"unrelated answer\"}"));
    }
    @Test void inScopeReturnsAnswer() throws Exception {
        assertEquals("Bật mic", service.parseAnswer("{\"inScope\":true,\"answer\":\"Bật mic\"}"));
    }
    @Test void invalidOrAmbiguousOutputIsRejected() {
        for (String output : new String[]{"null", "{}", "{\"inScope\":\"true\",\"answer\":\"x\"}",
                "{\"inScope\":true,\"answer\":\" \"}", "not json"}) {
            assertThrows(IOException.class, () -> service.parseAnswer(output));
        }
    }
}
