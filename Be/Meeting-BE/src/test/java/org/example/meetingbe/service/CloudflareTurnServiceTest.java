package org.example.meetingbe.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class CloudflareTurnServiceTest {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final String payload = """
        {"iceServers":[{"urls":["stun:stun.cloudflare.com:3478"]},
        {"urls":["turn:turn.cloudflare.com:3478?transport=udp","turns:turn.cloudflare.com:443?transport=tcp"],
         "username":"temporary-user","credential":"temporary-password"}]}
        """;
    @Test void generatesAndCachesPerUserWithoutReturningTheKey() {
        server.expect(requestTo("https://rtc.live.cloudflare.com/v1/turn/keys/test-key/credentials/generate-ice-servers"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Bearer synthetic-secret"))
                .andExpect(content().json("{\"ttl\":3600}"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(payload));
        var service = new CloudflareTurnService("test-key", "synthetic-secret", builder.build());
        var reply = service.credentials("user");
        assertSame(reply, service.credentials("user"));
        assertEquals(true, reply.get("turnConfigured"));
        assertEquals("cloudflare", reply.get("turnProvider"));
        assertTrue(Instant.parse((String) reply.get("credentialExpiresAt")).isAfter(Instant.now().plusSeconds(3500)));
        assertFalse(reply.toString().contains("synthetic-secret"));
        assertFalse(reply.toString().contains("test-key"));
        assertTrue(reply.toString().contains("turns:turn.cloudflare.com:443?transport=tcp"));
        server.verify();
    }
    @Test void rejectsPartialConfigurationWithoutHttpCalls() {
        var service = new CloudflareTurnService("test-key", "", builder.build());
        assertTrue(service.configured());
        assertThrows(ResponseStatusException.class, () -> service.credentials("user"));
        server.verify();
    }
    @Test void disabledWithoutEnvironmentVariables() {
        assertFalse(new CloudflareTurnService("", "", builder.build()).configured());
    }
    @Test void upstreamFailureDoesNotLeakResponseOrSecret() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("synthetic-secret private-upstream"));
        var service = new CloudflareTurnService("test-key", "synthetic-secret", builder.build());
        var error = assertThrows(ResponseStatusException.class, () -> service.credentials("user"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
        assertFalse(error.toString().contains("synthetic-secret"));
        assertFalse(error.toString().contains("private-upstream"));
        server.verify();
    }
    @Test void rejectsResponsesWithoutUsableTurnCredentials() {
        server.expect(anything()).andRespond(withSuccess("{\"iceServers\":[{\"urls\":\"turn:turn.cloudflare.com:3478\"}]}", MediaType.APPLICATION_JSON));
        var service = new CloudflareTurnService("test-key", "synthetic-secret", builder.build());
        assertThrows(ResponseStatusException.class, () -> service.credentials("user"));
        server.verify();
    }
}
