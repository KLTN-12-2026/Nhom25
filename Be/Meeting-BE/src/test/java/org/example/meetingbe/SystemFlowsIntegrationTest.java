package org.example.meetingbe;

import com.fasterxml.jackson.databind.*;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.example.meetingbe.security.jwt.JwtTokenProvider;
import org.example.meetingbe.security.userpricipal.UserPrinciple;
import org.example.meetingbe.service.mailSender.MailRegister;
import org.example.meetingbe.service.meetingSummaries.GeminiMeetingService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real HTTP, security filters and MySQL. Email and AI providers are mocked, never sent externally. */
@SpringBootTest(properties={"VNPAY_MODE=sandbox","VNPAY_TMN_CODE=TEST1234","VNPAY_HASH_SECRET=integration-only"}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SystemFlowsIntegrationTest {
    static final String SCHEMA = "nhom25_system_test_" + UUID.randomUUID().toString().replace("-", "");
    @DynamicPropertySource static void database(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> "jdbc:mysql://localhost:3306/" + SCHEMA + "?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true");
        p.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        p.add("PUBLIC_APP_URL", () -> "https://meeting.example.test");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired IUserRepo users;
    @Autowired IRoleRepo roles;
    @Autowired IMeetingRepo meetings;
    @Autowired IParticipantsRepo participants;
    @Autowired IPaymentRepo payments;
    @Autowired IScheduleRepo schedules;
    @Autowired org.example.meetingbe.service.vip.VipEntitlementService vip;
    @Autowired org.example.meetingbe.service.vip.VipQuotaService quota;
    @Autowired org.example.meetingbe.service.vip.VipPolicy vipPolicy;
    @Autowired VipGrantRepository vipGrants;
    @Autowired VipUsageRepository vipUsage;
    @Autowired IMeetingSummariesRepo savedSummaries;
    @Autowired org.example.meetingbe.service.meeting.MeetingRolesService roomRoles;
    @Autowired PasswordEncoder passwords;
    @Autowired JwtTokenProvider jwt;
    @MockBean MailRegister mail;
    @MockBean GeminiMeetingService ai;
    @MockBean org.example.meetingbe.service.meetingAi.MeetingAiService assistant;
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    final List<WebSocket> sockets = new ArrayList<>();
    User member, admin, other;
    @BeforeEach void fixtures() {
        member = account(false); admin = account(true); other = account(false);
    }
    @AfterEach void closeSockets() { sockets.forEach(WebSocket::abort); sockets.clear(); }
    User account(boolean administrator) {
        User u = new User(); String name = "qa_" + UUID.randomUUID().toString().substring(0, 12);
        u.setUserName(name); u.setEmail(name + "@example.test"); u.setPassword(passwords.encode("Test12345"));
        u.setProvider("local"); u.setVip(false); u.setRoles(roles.findByRoleName(administrator ? "ADMIN" : "USER"));
        return users.saveAndFlush(u);
    }
    String token(User u) { return jwt.generateToken(new UsernamePasswordAuthenticationToken(new UserPrinciple(u), null, List.of())); }
    HttpResponse<String> call(String method, String path, User user, Object body) throws Exception {
        HttpRequest.Builder r = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json");
        if (user != null) r.header("Authorization", "Bearer " + token(user));
        return http.send(r.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }
    JsonNode body(HttpResponse<String> response, int status) throws Exception {
        assertEquals(status, response.statusCode(), response.body()); return json.readTree(response.body());
    }
    JsonNode room(User host) throws Exception {
        JsonNode room = body(call("POST", "/api/meetings", host, Map.of("title", "QA " + host.getUserName())), 200);
        String code = room.path("code").asText();
        String ticket = body(call("POST", "/api/meetings/" + code + "/connection-ticket", host, Map.of()), 200).path("ticket").asText();
        CountDownLatch admitted = new CountDownLatch(1);
        WebSocket socket = http.newWebSocketBuilder().header("Origin", "http://localhost:4200")
                .buildAsync(URI.create("ws://localhost:" + port + "/signaling"), new WebSocket.Listener() {
                    final StringBuilder buffer = new StringBuilder();
                    @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                        buffer.append(data);
                        if (last) { if (buffer.toString().contains("meeting-roles-updated")) admitted.countDown(); buffer.setLength(0); }
                        ws.request(1); return null;
                    }
                }).get(10, TimeUnit.SECONDS);
        sockets.add(socket);
        socket.sendText(json.writeValueAsString(Map.of("type", "new-participant", "roomId", code, "ticket", ticket)), true).join();
        assertTrue(admitted.await(10, TimeUnit.SECONDS), "Host did not join"); return room;
    }

    @Test void registrationValidationLoginAndDuplicateAreHandled() throws Exception {
        assertEquals(400, call("POST", "/api/user/register", null, Map.of("userName", "", "email", "bad", "password", "1")).statusCode());
        String name = "reg_" + UUID.randomUUID().toString().substring(0, 12);
        Map<String,String> form = Map.of("userName", name, "email", name + "@example.test", "password", "Test12345");
        assertEquals(200, call("POST", "/api/user/register", null, form).statusCode());
        assertEquals(409, call("POST", "/api/user/register", null, form).statusCode());
        JsonNode login = body(call("POST", "/api/user/login", null, Map.of("userName", name, "password", "Test12345")), 200);
        assertTrue(login.path("token").asText().length() > 20); assertEquals(name, login.path("name").asText());
        assertEquals(401, call("POST", "/api/user/login", null, Map.of("userName", name, "password", "wrong")).statusCode());
        assertEquals(400, call("POST", "/api/user/google", null, Map.of()).statusCode());
        verify(mail).sendEmailRegister(name + "@example.test", name);
    }

    @Test void adminAndUserChangePasswordWithOtpAndRevokeExistingSessions() throws Exception {
        String base = "/api/user/change-password";
        assertEquals(401, call("POST", base + "/otp", null, Map.of(
                "currentPassword", "Test12345", "newPassword", "Changed pass123!", "confirmPassword", "Changed pass123!")).statusCode());
        for (User actor : List.of(member, admin)) {
            String oldToken = token(actor);
            java.util.concurrent.atomic.AtomicReference<String> otp = new java.util.concurrent.atomic.AtomicReference<>();
            doAnswer(invocation -> { otp.set(invocation.getArgument(1)); return null; })
                    .when(mail).sendPasswordChangeOtp(eq(actor.getEmail()), anyString());
            var form = Map.of("currentPassword", "Test12345", "newPassword", "Changed pass123!", "confirmPassword", "Changed pass123!");
            JsonNode sent = body(callWithToken("POST", base + "/otp", oldToken, form), 200);
            assertTrue(otp.get().matches("[0-9]{6}"));
            assertEquals(429, callWithToken("POST", base + "/resend", oldToken, Map.of("requestId", sent.path("requestId").asText())).statusCode());
            var confirm = Map.of("requestId", sent.path("requestId").asText(), "otp", otp.get());
            assertEquals(200, callWithToken("POST", base + "/confirm", oldToken, confirm).statusCode());
            assertFalse(jwt.validateToken(oldToken));
            assertEquals(401, callWithToken("POST", base + "/confirm", oldToken, confirm).statusCode());
            User saved = users.findById(actor.getId()).orElseThrow();
            assertTrue(passwords.matches("Changed pass123!", saved.getPassword()));
            assertFalse(passwords.matches("Test12345", saved.getPassword()));
            assertEquals(1, saved.getTokenVersion());
            assertEquals(401, call("POST", "/api/user/login", null, Map.of("userName", actor.getUserName(), "password", "Test12345")).statusCode());
            JsonNode login = body(call("POST", "/api/user/login", null, Map.of("userName", actor.getUserName(), "password", "Changed pass123!")), 200);
            assertTrue(jwt.validateToken(login.path("token").asText()));
        }
    }

    HttpResponse<String> callWithToken(String method, String path, String token, Object payload) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(60)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void forgotPasswordOtpRemainsSeparateAndRevokesOldSessions() throws Exception {
        String old = token(member);
        java.util.concurrent.atomic.AtomicReference<String> otp = new java.util.concurrent.atomic.AtomicReference<>();
        doAnswer(invocation -> { otp.set(invocation.getArgument(1)); return null; })
                .when(mail).sendOtp(eq(member.getEmail()), anyString());
        assertEquals(200, call("POST", "/api/user/forgot-password?email=" + member.getEmail(), null, Map.of()).statusCode());
        assertTrue(otp.get().matches("[0-9]{4}"));
        assertEquals(400, callWithToken("POST", "/api/user/change-password/confirm", old,
                Map.of("requestId", "unrelated", "otp", otp.get())).statusCode());
        JsonNode verified = body(call("POST", "/api/user/verify-otp", null,
                Map.of("email", member.getEmail(), "otp", otp.get())), 200);
        assertEquals(200, call("PUT", "/api/user/resetPassword", null, Map.of(
                "email", member.getEmail(), "password", "Forgot123!", "resetToken", verified.path("resetToken").asText())).statusCode());
        assertFalse(jwt.validateToken(old));
        assertTrue(passwords.matches("Forgot123!", users.findById(member.getId()).orElseThrow().getPassword()));
    }
    @Test void blockedAccountCannotLoginOrUseOldJwt() throws Exception {
        String old = token(member); member.setStatus(true); users.saveAndFlush(member);
        JsonNode locked = body(call("POST", "/api/user/login", null, Map.of("userName", member.getUserName(), "password", "Test12345")), 403);
        assertTrue(locked.path("message").asText().contains("đã bị khóa"));
        assertEquals(403, call("POST", "/api/user/login", null, Map.of("userName", member.getEmail(), "password", "Test12345")).statusCode());
        JsonNode incorrect = body(call("POST", "/api/user/login", null, Map.of("userName", member.getUserName(), "password", "wrong")), 401);
        assertEquals("Tài khoản hoặc mật khẩu không đúng", incorrect.path("message").asText());
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/participants/me"))
                .header("Authorization", "Bearer " + old).GET().build();
        assertEquals(401, http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
        // Password recovery changes credentials, but must never unlock a blocked account.
        java.util.concurrent.atomic.AtomicReference<String> otp = new java.util.concurrent.atomic.AtomicReference<>();
        doAnswer(invocation -> { otp.set(invocation.getArgument(1)); return null; }).when(mail).sendOtp(eq(member.getEmail()), anyString());
        assertEquals(200, call("POST", "/api/user/forgot-password?email=" + member.getEmail(), null, Map.of()).statusCode());
        JsonNode verified = body(call("POST", "/api/user/verify-otp", null, Map.of("email", member.getEmail(), "otp", otp.get())), 200);
        assertEquals(200, call("PUT", "/api/user/resetPassword", null, Map.of("email", member.getEmail(), "password", "Recovery123!", "resetToken", verified.path("resetToken").asText())).statusCode());
        assertTrue(users.findById(member.getId()).orElseThrow().getStatus());
        assertEquals(403, call("POST", "/api/user/login", null, Map.of("userName", member.getUserName(), "password", "Recovery123!")).statusCode());
        assertEquals(401, call("POST", "/api/user/login", null, Map.of("userName", member.getUserName(), "password", "Test12345")).statusCode());
    }
    @Test void historyReadsDatabaseScopesOwnerAndContainsNoAccountSecrets() throws Exception {
        assertEquals(400, call("POST", "/api/meetings", member, Map.of()).statusCode());
        JsonNode created = room(member); String code = created.path("code").asText();
        JsonNode result = body(call("GET", "/api/participants/me", member, null), 200);
        assertEquals(1, result.path("totalElements").asInt());
        JsonNode entry = result.path("content").get(0);
        assertEquals(code, entry.path("meeting").path("code").asText());
        assertFalse(result.toString().contains("password")); assertFalse(result.toString().contains("passcodeHash"));
        assertEquals(0, body(call("GET", "/api/participants/me", other, null), 200).path("totalElements").asInt());
        assertEquals(1, body(call("GET", "/api/participants/me?search=" + code, member, null), 200).path("totalElements").asInt());
        assertEquals(0, body(call("GET", "/api/participants/me?search=missing", member, null), 200).path("totalElements").asInt());
        assertEquals(401, call("GET", "/api/participants/me", null, null).statusCode());
        assertEquals(403, call("GET", "/api/participants/getAllByUserId?userId=" + member.getId(), other, null).statusCode());
        assertEquals(400, call("GET", "/api/participants/me?page=-1", member, null).statusCode());
        assertEquals(400, call("GET", "/api/participants/me?size=1000", member, null).statusCode());
    }
    @Test void administrationIsDeniedToGuestsAndMembers() throws Exception {
        for (String path : List.of("/api/user/getPageUser", "/api/page/getPageContact", "/api/payment/revenue", "/api/admin/streak/rewards")) {
            assertEquals(401, call("GET", path, null, null).statusCode(), path);
            assertEquals(403, call("GET", path, member, null).statusCode(), path);
            assertEquals(200, call("GET", path, admin, null).statusCode(), path);
        }
        var list = body(call("GET", "/api/user/getPageUser", admin, null), 200);
        assertFalse(list.toString().contains("password"));
    }
    @Test void profileCannotChangeAnotherAccountOrOwnPrivileges() throws Exception {
        assertEquals(403, call("GET", "/api/user/getByUserName/" + other.getUserName(), member, null).statusCode());
        Map<String,Object> profile = Map.of("id", other.getId(), "email", member.getEmail(), "firstName", "Edited",
                "userName", other.getUserName(), "vip", true);
        assertEquals(403, call("PUT", "/api/user/updateProfile/" + other.getId(), member, profile).statusCode());
        assertEquals(200, call("PUT", "/api/user/updateProfile/" + member.getId(), member, profile).statusCode());
        User saved = users.findById(member.getId()).orElseThrow();
        assertEquals(member.getUserName(), saved.getUserName()); assertFalse(Boolean.TRUE.equals(saved.getVip()));
        assertEquals("Edited", saved.getFirstName()); assertEquals(other.getUserName(), users.findById(other.getId()).orElseThrow().getUserName());
    }
    @Test void contactsAreValidatedAndCannotImpersonateUsers() throws Exception {
        assertEquals(400, call("POST", "/api/page/addNewContact", null, Map.of("content", "")).statusCode());
        JsonNode contact = body(call("POST", "/api/page/addNewContact", member,
                Map.of("content", "QA contact", "status", true, "user", Map.of("id", other.getId()))), 201);
        assertFalse(contact.path("status").asBoolean()); assertEquals(member.getId().longValue(), contact.path("user").path("id").asLong());
        assertFalse(contact.toString().contains("password"));
    }
    @Test void scheduleUsesAuthenticatedCreatorAndConfiguredPublicLink() throws Exception {
        Map<String,Object> form = Map.of("title", "QA schedule", "email", "invite@example.test", "userName", other.getUserName(),
                "createAt", LocalDateTime.now().plusDays(1).toString());
        assertEquals(401, call("POST", "/api/schedule/submit", null, form).statusCode());
        assertEquals(200, call("POST", "/api/schedule/submit", member, form).statusCode());
        verify(mail).sendSchedule(eq("invite@example.test"), eq("QA schedule"), any(), startsWith("https://meeting.example.test/"));
        Map<String,Object> past = new HashMap<>(form); past.put("createAt", LocalDateTime.now().minusDays(1).toString());
        assertEquals(400, call("POST", "/api/schedule/submit", member, past).statusCode());
    }
    @Test void scheduleRetryIsIdempotentAndRejectsDifferentPayload() throws Exception {
        String requestId = UUID.randomUUID().toString();
        Map<String,Object> form = new HashMap<>(Map.of("title", "Retry schedule", "email", "invite@example.test",
                "createAt", LocalDateTime.now().plusDays(1).toString(), "requestId", requestId));
        long before = meetings.count();
        assertEquals(200, call("POST", "/api/schedule/submit", member, form).statusCode());
        assertEquals(200, call("POST", "/api/schedule/submit", member, form).statusCode());
        assertEquals(before + 1, meetings.count());
        verify(mail, times(1)).sendSchedule(eq("invite@example.test"), eq("Retry schedule"), any(), anyString());
        form.put("title", "Different schedule");
        assertEquals(409, call("POST", "/api/schedule/submit", member, form).statusCode());
        assertEquals(before + 1, meetings.count());
    }
    @Test void scheduleMailFailureRollsBackRoomAndAllowsRetry() throws Exception {
        String requestId = UUID.randomUUID().toString();
        Map<String,Object> form = Map.of("title", "Mail failure", "email", "failure@example.test",
                "createAt", LocalDateTime.now().plusDays(1).toString(), "requestId", requestId);
        long before = meetings.count();
        doThrow(new jakarta.mail.MessagingException("Simulated delivery failure"))
                .doNothing().when(mail).sendSchedule(eq("failure@example.test"), anyString(), any(), anyString());
        assertTrue(call("POST", "/api/schedule/submit", member, form).statusCode() >= 500);
        assertEquals(before, meetings.count());
        assertTrue(schedules.findByRequestId(requestId).isEmpty());
        assertEquals(200, call("POST", "/api/schedule/submit", member, form).statusCode());
        assertEquals(before + 1, meetings.count());
        assertTrue(schedules.findByRequestId(requestId).isPresent());
    }
    @Test void paymentValidatesOwnerAmountAndRejectsUnsignedCallbacks() throws Exception {
        assertEquals(401, call("POST", "/api/payment/submitOrder?amount=1000000&orderInfo=test&userName=other", null, Map.of()).statusCode());
        assertEquals(400, call("POST", "/api/payment/submitOrder?amount=1&orderInfo=test&userName=other", member, Map.of()).statusCode());
        assertEquals(403, call("GET", "/api/payment/total-spent?userId=" + other.getId(), member, null).statusCode());
        assertEquals("false", call("GET", "/api/payment/vnpay-payment?vnp_TransactionStatus=00", null, null).body());
        assertFalse(Boolean.TRUE.equals(users.findById(member.getId()).orElseThrow().getVip()));
    }
    @Test void paymentReceiptIsBoundToOrderAndReplayDoesNotDuplicateRevenue() throws Exception {
        JsonNode started = body(call("POST", "/api/payment/submitOrder?amount=49000&orderInfo=QA&userName=" + other.getUserName(), member, Map.of()), 200);
        Map<String,String> query = new HashMap<>();
        for (String part : URI.create(started.path("redirectUrl").asText()).getRawQuery().split("&")) {
            String[] kv = part.split("=", 2); query.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        String ref = query.get("vnp_TxnRef");
        Map<String,String> receipt = new HashMap<>(Map.of("vnp_TmnCode","TEST1234","vnp_TransactionNo","test-"+ref,"vnp_PayDate",LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")),"vnp_TxnRef", ref, "vnp_Amount", "4900000",
                "vnp_TransactionStatus", "00", "vnp_ResponseCode", "00", "vnp_OrderInfo", "QA|userName=" + other.getUserName()));
        Map<String,String> encoded = new HashMap<>(); receipt.forEach((k,v) -> encoded.put(k, URLEncoder.encode(v, StandardCharsets.US_ASCII)));
        receipt.put("vnp_SecureHash", org.example.meetingbe.config.VNPayConfig.hashAllFields(encoded,"integration-only"));
        String parameters = receipt.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(java.util.stream.Collectors.joining("&"));
        long before = payments.count();
        assertEquals("false", call("GET", "/api/payment/vnpay-payment?" + parameters, null, null).body());
        assertFalse(users.findById(member.getId()).orElseThrow().getVip());
        assertEquals("00",body(call("GET","/api/payment/ipn?"+parameters,null,null),200).path("RspCode").asText());
        assertEquals("true", call("GET", "/api/payment/vnpay-payment?" + parameters, null, null).body());
        assertEquals(before, payments.count());
        assertTrue(Boolean.TRUE.equals(users.findById(member.getId()).orElseThrow().getVip()));
        assertFalse(Boolean.TRUE.equals(users.findById(other.getId()).orElseThrow().getVip()));
    }
    @Test void rewardsAndRecordEndpointsRespectAuthentication() throws Exception {
        assertEquals(401, call("GET", "/api/rewards/me", null, null).statusCode());
        assertEquals(200, call("GET", "/api/rewards/me", member, null).statusCode());
        assertEquals(403, call("GET", "/api/rewards/admin/rules", member, null).statusCode());
        assertEquals(200, call("GET", "/api/rewards/admin/rules", admin, null).statusCode());
        assertEquals(401, call("GET", "/api/meetingRecord/9999", null, null).statusCode());
        assertEquals(403, call("POST", "/api/client/streak/checkin/" + other.getUserName(), member, Map.of()).statusCode());
    }
    Payment checkout(User owner) throws Exception {
        JsonNode result=body(call("POST","/api/payment/checkout",owner,Map.of("planCode","VIP_30_DAYS")),200);
        String ref=null;
        for(String part:URI.create(result.path("redirectUrl").asText()).getRawQuery().split("&")) {
            String[] kv=part.split("=",2);
            if(kv[0].equals("vnp_TxnRef"))ref=URLDecoder.decode(kv[1],StandardCharsets.UTF_8);
            if(kv[0].equals("vnp_Amount"))assertEquals("4900000",kv[1]);
        }
        return payments.findByReference(ref).orElseThrow();
    }
    String receipt(Payment order,String responseCode,Long amount,LocalDateTime paid) {
        Map<String,String> fields=new HashMap<>(Map.of("vnp_TxnRef",order.getReference(),"vnp_Amount",Long.toString(amount),
            "vnp_ResponseCode",responseCode,"vnp_TransactionStatus",responseCode.equals("00")?"00":"02",
            "vnp_TmnCode","TEST1234",
            "vnp_TransactionNo","test-"+order.getReference(),
            "vnp_PayDate",paid.format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))));
        Map<String,String> encoded=new HashMap<>();fields.forEach((k,v)->encoded.put(k,URLEncoder.encode(v,StandardCharsets.US_ASCII)));
        fields.put("vnp_SecureHash",org.example.meetingbe.config.VNPayConfig.hashAllFields(encoded,"integration-only"));
        return fields.entrySet().stream().map(e->e.getKey()+"="+URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));
    }
    @Test void vipCatalogueAndCheckoutUseServerPriceAndThirtyDaySnapshot() throws Exception {
        var plan=body(call("GET","/api/vip/plan",member,null),200);
        assertEquals(49000,plan.path("priceVnd").asLong());assertEquals(30,plan.path("days").asInt());
        assertEquals(401,call("POST","/api/payment/checkout",null,Map.of("planCode","VIP_30_DAYS")).statusCode());
        assertEquals(400,call("POST","/api/payment/checkout",member,Map.of("planCode","forged")).statusCode());
        Payment order=checkout(member);assertEquals(49000L,order.getAmountVnd());assertEquals(30,order.getPlanDays());
        assertEquals(403,call("GET","/api/payment/status?reference="+order.getReference(),other,null).statusCode());
    }
    @Test void legacyAndRewardVipArePreservedAndCountedInAdministration() throws Exception {
        member.setVip(true);users.saveAndFlush(member);
        assertTrue(body(call("GET","/api/vip/me",member,null),200).path("legacyPermanent").asBoolean());
        assertEquals(409,call("POST","/api/payment/checkout",member,Map.of("planCode","VIP_30_DAYS")).statusCode());
        other.setRewardVipExpiresAt(Instant.now().plus(Duration.ofDays(7)));users.saveAndFlush(other);
        assertTrue(users.effectiveVip(Instant.now()).stream().anyMatch(u->u.getId().equals(other.getId())));
        assertTrue(body(call("GET","/api/vip/me",other,null),200).path("vip").asBoolean());
        other.setRewardVipExpiresAt(Instant.now().minusSeconds(1));users.saveAndFlush(other);
        assertFalse(body(call("GET","/api/vip/me",other,null),200).path("vip").asBoolean());
        assertTrue(users.findById(member.getId()).orElseThrow().isLegacyVip());
    }
    @Test void ipnAndReturnReplayGrantThirtyDaysOnce() throws Exception {
        Payment order=checkout(member);long grants=vipGrants.count();
        String receipt=receipt(order,"00",4900000L,LocalDateTime.now());
        assertEquals("00",body(call("GET","/api/payment/ipn?"+receipt,null,null),200).path("RspCode").asText());
        Instant expires=users.findById(member.getId()).orElseThrow().getVipExpiresAt();
        assertTrue(expires.isAfter(Instant.now().plus(Duration.ofDays(29))));
        assertFalse(users.findById(member.getId()).orElseThrow().isLegacyVip());
        assertEquals("02",body(call("GET","/api/payment/ipn?"+receipt,null,null),200).path("RspCode").asText());
        assertEquals("true",call("GET","/api/payment/vnpay-payment?"+receipt,null,null).body());
        assertEquals(grants+1,vipGrants.count());assertEquals(expires,users.findById(member.getId()).orElseThrow().getVipExpiresAt());
    }
    @Test void concurrentCallbacksCannotExtendOnePurchaseTwice() throws Exception {
        Payment order=checkout(member);String r=receipt(order,"00",4900000L,LocalDateTime.now());
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            var first=pool.submit(()->call("GET","/api/payment/ipn?"+r,null,null));
            var second=pool.submit(()->call("GET","/api/payment/ipn?"+r,null,null));
            assertEquals(200,first.get(20,TimeUnit.SECONDS).statusCode());assertEquals(200,second.get(20,TimeUnit.SECONDS).statusCode());
            assertTrue(users.findById(member.getId()).orElseThrow().getVipExpiresAt().isBefore(Instant.now().plus(Duration.ofDays(31))));
            assertTrue(vipGrants.existsBySourceReference("payment:"+order.getReference()));
        } finally {pool.shutdownNow();}
    }
    @Test void paymentAndRewardsAppendToExistingExpiryWithoutLosingDays() throws Exception {
        Instant old=Instant.now().plus(Duration.ofDays(10));member.setRewardVipExpiresAt(old);users.saveAndFlush(member);
        Payment order=checkout(member);String r=receipt(order,"00",4900000L,LocalDateTime.now());
        assertEquals("00",body(call("GET","/api/payment/ipn?"+r,null,null),200).path("RspCode").asText());
        User paid=users.findById(member.getId()).orElseThrow();
        assertTrue(Math.abs(Duration.between(old.plus(Duration.ofDays(30)),paid.getEffectiveVipExpiresAt()).toMillis())<2);
        vip.grant(member.getId(),7,"REWARD","test-reward:"+UUID.randomUUID());
        assertTrue(Math.abs(Duration.between(old.plus(Duration.ofDays(37)),users.findById(member.getId()).orElseThrow().getEffectiveVipExpiresAt()).toMillis())<2);
    }
    @Test void concurrentDifferentPurchasesAddSixtyDays() throws Exception {
        Payment first=checkout(member),second=checkout(member);
        String r1=receipt(first,"00",4900000L,LocalDateTime.now()),r2=receipt(second,"00",4900000L,LocalDateTime.now());
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->call("GET","/api/payment/ipn?"+r1,null,null));
            var b=pool.submit(()->call("GET","/api/payment/ipn?"+r2,null,null));
            assertEquals("00",body(a.get(20,TimeUnit.SECONDS),200).path("RspCode").asText());
            assertEquals("00",body(b.get(20,TimeUnit.SECONDS),200).path("RspCode").asText());
            Instant expires=users.findById(member.getId()).orElseThrow().getEffectiveVipExpiresAt();
            assertTrue(expires.isAfter(Instant.now().plus(Duration.ofDays(59))));
            assertTrue(expires.isBefore(Instant.now().plus(Duration.ofDays(61))));
        } finally {pool.shutdownNow();}
    }
    @Test void cancellationWrongAmountAndBadSignatureNeverGrantVip() throws Exception {
        Payment order=checkout(member);
        assertEquals("97",body(call("GET","/api/payment/ipn?vnp_TxnRef="+order.getReference()+"&vnp_Amount=4900000&vnp_SecureHash=bad",null,null),200).path("RspCode").asText());
        assertEquals("04",body(call("GET","/api/payment/ipn?"+receipt(order,"00",1L,LocalDateTime.now()),null,null),200).path("RspCode").asText());
        assertEquals("00",body(call("GET","/api/payment/ipn?"+receipt(order,"24",4900000L,LocalDateTime.now()),null,null),200).path("RspCode").asText());
        assertEquals("CANCELLED",body(call("GET","/api/payment/status?reference="+order.getReference(),member,null),200).path("state").asText());
        assertFalse(users.findById(member.getId()).orElseThrow().getVip());
    }
    @Test void delayedIpnUsesPaymentTimeRatherThanCallbackArrival() throws Exception {
        Payment order=checkout(member);order.setCreateAt(LocalDateTime.now().minusMinutes(30));order.setExpiresAt(LocalDateTime.now().minusMinutes(15));payments.saveAndFlush(order);
        assertEquals("00",body(call("GET","/api/payment/ipn?"+receipt(order,"00",4900000L,LocalDateTime.now().minusMinutes(20)),null,null),200).path("RspCode").asText());
        assertTrue(users.findById(member.getId()).orElseThrow().getVip());
    }
    @Test void quotasPersistRefundFailuresAndIncreaseWithVip() throws Exception {
        for(int i=0;i<3;i++)quota.finish(quota.reserve(member.getId(),"AI_CHAT"),true);
        var exhausted=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->quota.reserve(member.getId(),"AI_CHAT"));
        assertEquals(429,exhausted.getStatusCode().value());
        assertEquals(0,body(call("GET","/api/vip/me",member,null),200).path("chat").path("remaining").asInt());
        quota.finish(quota.reserve(other.getId(),"SUMMARY"),false);
        assertEquals(1,body(call("GET","/api/vip/me",other,null),200).path("summary").path("remaining").asInt());
        quota.finish(quota.reserve(other.getId(),"SUMMARY"),true);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->quota.reserve(other.getId(),"SUMMARY"));
        vip.grant(member.getId(),30,"PAYMENT","test:"+UUID.randomUUID());
        assertEquals(12,body(call("GET","/api/vip/me",member,null),200).path("chat").path("remaining").asInt());
    }
    @Test void globalAiBudgetIsSharedAcrossUsersAndDoesNotDebitRejectedUser() {
        int original=vipPolicy.globalDailyLimit;
        try {
            Instant since=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
            vipPolicy.globalDailyLimit=(int)vipUsage.used(null,null,since,Instant.now().minus(Duration.ofMinutes(10)))+1;
            quota.finish(quota.reserve(member.getId(),"AI_CHAT"),true);
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->quota.reserve(other.getId(),"AI_CHAT"));
            assertEquals(3,((Number)quota.view(other,"AI_CHAT").get("remaining")).intValue());
        } finally {vipPolicy.globalDailyLimit=original;}
    }
    @Test void summaryExportRequiresBothVipAndMeetingAccess() throws Exception {
        JsonNode room=room(member);long id=room.path("id").asLong();
        MeetingSummaries summary=new MeetingSummaries();summary.setMeeting(meetings.findById(id).orElseThrow());
        summary.setSummary("Nội dung kiểm thử");summary.setTranscript("Lời thoại");summary.setCreateAt(LocalDateTime.now());savedSummaries.saveAndFlush(summary);
        String path="/api/meeting/"+id+"/summary/export?format=";
        assertEquals(403,call("GET",path+"txt",member,null).statusCode());
        member.setVipExpiresAt(Instant.now().plus(Duration.ofDays(1)));users.saveAndFlush(member);
        var word=call("GET",path+"docx",member,null);assertEquals(200,word.statusCode());assertTrue(word.body().startsWith("PK"));
        assertTrue(call("GET",path+"txt",member,null).body().contains("Nội dung kiểm thử"));
        other.setVip(true);users.saveAndFlush(other);assertEquals(403,call("GET",path+"txt",other,null).statusCode());
        member.setVipExpiresAt(Instant.now().minusSeconds(1));users.saveAndFlush(member);assertEquals(403,call("GET",path+"txt",member,null).statusCode());
    }
    @Test void roomDeadlineIsFrozenAtFirstJoinAndUsesCreatorsPlan() throws Exception {
        JsonNode free=room(member);Meeting first=meetings.findById(free.path("id").asLong()).orElseThrow();
        assertEquals(40,Duration.between(first.getSessionStartedAt(),first.getSessionDeadlineAt()).toMinutes());
        other.setVipExpiresAt(Instant.now().plus(Duration.ofDays(1)));users.saveAndFlush(other);
        JsonNode paid=room(other);Meeting second=meetings.findById(paid.path("id").asLong()).orElseThrow();
        assertEquals(120,Duration.between(second.getSessionStartedAt(),second.getSessionDeadlineAt()).toMinutes());
        other.setVipExpiresAt(Instant.now().minusSeconds(1));users.saveAndFlush(other);
        assertEquals(120,Duration.between(second.getSessionStartedAt(),meetings.findById(second.getId()).orElseThrow().getSessionDeadlineAt()).toMinutes());
        first.setSessionDeadlineAt(Instant.now().minusSeconds(1));meetings.saveAndFlush(first);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(roomRoles,"enforceDuration",first.getCode(),Instant.now());
        assertNotNull(meetings.findById(first.getId()).orElseThrow().getEndTime());
    }
    @Test void notesExportsAiAndSummaryPersistenceUseAuthorizedMeeting() throws Exception {
        JsonNode meeting = room(member); String code = meeting.path("code").asText(); long id = meeting.path("id").asLong();
        String base = "/api/meetings/" + code + "/note";
        assertEquals(200, call("POST", base + "/entries", member, Map.of("content", "QA personal note")).statusCode());
        assertEquals(403, call("GET", base + "/entries", other, null).statusCode());
        assertTrue(call("GET", base + "/export?format=txt", member, null).body().contains("QA personal note"));
        HttpResponse<String> word = call("GET", base + "/export?format=docx", member, null);
        assertEquals(200, word.statusCode()); assertTrue(word.headers().firstValue("Content-Type").orElse("").contains("wordprocessingml"));
        when(assistant.answerRag(eq("Tóm tắt cuộc họp hiện tại"), any())).thenReturn("QA answer");
        assertEquals("QA answer", body(call("POST", "/api/meeting/rooms/" + code + "/ai-chat", member, Map.of("question", "Tóm tắt cuộc họp hiện tại")), 200).path("answer").asText());
        when(ai.summarize(any(), eq("audio/webm"))).thenReturn(new GeminiMeetingService.Result("QA summary", "QA transcript"));
        String boundary = "qa-boundary";
        String multipart = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"meetingId\"\r\n\r\n" + id
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"test.webm\"\r\nContent-Type: audio/webm\r\n\r\nfake-audio\r\n--" + boundary + "--\r\n";
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/meeting/upload-audio"))
                .header("Authorization", "Bearer " + token(member)).header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(multipart)).build();
        body(http.send(request, HttpResponse.BodyHandlers.ofString()), 200);
        assertEquals("QA transcript", body(call("GET", "/api/meeting/" + id + "/summary", member, null), 200).path("transcript").asText());
        assertEquals(403, call("GET", "/api/meeting/" + id + "/summary", other, null).statusCode());
        assertEquals(400, call("POST", "/api/meetingRecord/", member, Map.of("meetingId", id, "recordUrl", "C:/fakepath/test.webm")).statusCode());
    }
}
