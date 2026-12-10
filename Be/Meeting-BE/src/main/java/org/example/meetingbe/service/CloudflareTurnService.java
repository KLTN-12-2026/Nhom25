package org.example.meetingbe.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.benmanes.caffeine.cache.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;

/** The TURN key stays on the backend; browsers receive short-lived relay credentials only. */
@Service
public class CloudflareTurnService {
    private final String keyId, token;
    private final RestClient client;
    private final Cache<String, Map<String, Object>> cache = Caffeine.newBuilder()
            .maximumSize(1000).expireAfterWrite(Duration.ofMinutes(5)).build();

    @Autowired
    public CloudflareTurnService(@Value("${CLOUDFLARE_TURN_KEY_ID:}") String keyId,
                                 @Value("${CLOUDFLARE_TURN_KEY_API_TOKEN:}") String token) {
        this(keyId, token, http());
    }
    CloudflareTurnService(String keyId, String token, RestClient client) {
        this.keyId = keyId.trim(); this.token = token.trim(); this.client = client;
    }
    private static RestClient http() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000); factory.setReadTimeout(10000);
        return RestClient.builder().requestFactory(factory).build();
    }
    public boolean configured() { return !keyId.isEmpty() || !token.isEmpty(); }
    public Map<String, Object> credentials(String user) {
        if (!keyId.matches("[a-zA-Z0-9_-]{1,128}") || token.isEmpty())
            throw unavailable("Cần cấu hình đủ CLOUDFLARE_TURN_KEY_ID và CLOUDFLARE_TURN_KEY_API_TOKEN.");
        return cache.get(user, ignored -> generate());
    }
    private Map<String, Object> generate() {
        Instant expires = Instant.now().plusSeconds(3600);
        try {
            JsonNode response = client.post()
                    .uri("https://rtc.live.cloudflare.com/v1/turn/keys/" + keyId + "/credentials/generate-ice-servers")
                    .headers(h -> h.setBearerAuth(token)).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("ttl", 3600)).retrieve().body(JsonNode.class);
            if (response == null || !response.path("iceServers").isArray()) throw new IllegalArgumentException();
            List<Map<String, Object>> servers = new ArrayList<>();
            boolean relay = false;
            for (JsonNode server : response.path("iceServers")) {
                List<String> urls = new ArrayList<>();
                JsonNode raw = server.path("urls");
                if (raw.isTextual()) urls.add(raw.asText());
                else if (raw.isArray()) raw.forEach(url -> { if (url.isTextual()) urls.add(url.asText()); });
                urls.removeIf(url -> !url.matches("^(stun|turn|turns):[a-zA-Z0-9.-]+:[0-9]{1,5}(?:\\?transport=(?:udp|tcp))?$"));
                if (urls.isEmpty()) continue;
                boolean turn = urls.stream().anyMatch(url -> url.startsWith("turn:") || url.startsWith("turns:"));
                Map<String, Object> entry = new LinkedHashMap<>(); entry.put("urls", List.copyOf(urls));
                if (turn) {
                    String username = server.path("username").asText("");
                    String credential = server.path("credential").asText("");
                    if (username.isBlank() || credential.isBlank()) throw new IllegalArgumentException();
                    entry.put("username", username); entry.put("credential", credential); relay = true;
                }
                servers.add(Collections.unmodifiableMap(entry));
            }
            if (!relay) throw new IllegalArgumentException();
            return Map.of("iceServers", List.copyOf(servers), "turnConfigured", true,
                    "turnProvider", "cloudflare", "credentialExpiresAt", expires.toString());
        } catch (Exception ignored) {
            // Do not expose upstream response bodies, Authorization headers or key material.
            throw unavailable("Không lấy được cấu hình Cloudflare TURN. Kiểm tra TURN key và kết nối Internet của backend.");
        }
    }
    private static ResponseStatusException unavailable(String message) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
