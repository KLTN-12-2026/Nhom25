package org.example.meetingbe.service.meetingAi;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

class MeetingAiServiceTest {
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
            service = new MeetingAiService(new ObjectMapper(), "synthetic-key", "gemini-3.5-flash-lite",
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
