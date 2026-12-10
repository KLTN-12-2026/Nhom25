package org.example.meetingbe.controller;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class MeetingIceControllerTest {
    @Test void cloudflareRequiresLoginAndPreservesTheIceResponseContract() throws Exception {
        var service = org.mockito.Mockito.mock(org.example.meetingbe.service.CloudflareTurnService.class);
        org.mockito.Mockito.when(service.configured()).thenReturn(true);
        org.mockito.Mockito.when(service.credentials("user")).thenReturn(Map.of("iceServers", List.of(), "turnConfigured", true));
        var controller = new MeetingIceController("", "", service);
        assertThrows(ResponseStatusException.class, () -> controller.config(null));
        org.mockito.Mockito.verifyNoInteractions(service);
        var response = controller.config(auth);
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals(true, response.getBody().get("turnConfigured"));
        assertThrows(ResponseStatusException.class, () -> new MeetingIceController("turn:relay", "secret", service).config(auth));
    }
    private final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken("user", "", List.of());
    @Test void anonymousCannotFetchCredentials() {
        assertThrows(ResponseStatusException.class, () -> new MeetingIceController("", "").config(null));
    }
    @Test void unconfiguredUsesStunOnly() throws Exception {
        var response = new MeetingIceController("", "").config(auth);
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals(1, ((List<?>) response.getBody().get("iceServers")).size());
        assertEquals(false, response.getBody().get("turnConfigured"));
    }
    @Test void issuesExpiringCoturnCredentialsWithoutExposingSecret() throws Exception {
        String secret = "synthetic-secret";
        var response = new MeetingIceController("turn:relay.example:3478?transport=udp,turns:relay.example:5349?transport=tcp", secret).config(auth);
        var turn = (Map<?, ?>) ((List<?>) response.getBody().get("iceServers")).get(1);
        String username = (String) turn.get("username");
        long expires = Long.parseLong(username.split(":")[0]);
        assertTrue(expires > java.time.Instant.now().getEpochSecond() + 3500);
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        assertEquals(Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8))), turn.get("credential"));
        assertFalse(response.getBody().toString().contains(secret));
        assertEquals(true, response.getBody().get("turnConfigured"));
        assertTrue(java.time.Instant.parse((String) response.getBody().get("credentialExpiresAt")).isAfter(java.time.Instant.now()));
    }
    @Test void partialOrInvalidConfigIsRejected() {
        assertThrows(ResponseStatusException.class, () -> new MeetingIceController("turn:relay", "").config(auth));
        assertThrows(ResponseStatusException.class, () -> new MeetingIceController("https://relay", "secret").config(auth));
    }
    @Test void rejectsEmptyHostsWhitespaceAndInvalidPorts() {
        for (String url : List.of("turn:", "turn:relay.example:0", "turn:relay.example:65536", "turn:relay example", "turn:relay.example?transport=invalid"))
            assertThrows(ResponseStatusException.class, () -> new MeetingIceController(url, "synthetic-secret").config(auth), url);
    }
    @Test void acceptsIpv6AndTcpTlsAddresses() throws Exception {
        var response = new MeetingIceController("turn:[2001:db8::1]:3478?transport=udp,turns:relay.example:5349?transport=tcp", "synthetic-secret").config(auth);
        assertEquals(true, response.getBody().get("turnConfigured"));
    }
}
