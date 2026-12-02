package org.example.meetingbe.service.user;

import org.example.meetingbe.model.User;
import org.example.meetingbe.repository.IUserRepo;
import org.example.meetingbe.service.mailSender.MailRegister;
import org.junit.jupiter.api.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class PasswordChangeServiceTest {
    IUserRepo users; MailRegister mail; PasswordChangeService service;
    User user; String otp; Instant now;
    final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(4);
    @BeforeEach void setup() {
        users = mock(IUserRepo.class); mail = mock(MailRegister.class);
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        now = Instant.parse("2026-12-02T00:00:00Z");
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return now; }
        };
        service = new PasswordChangeService(users, passwords, mail, new TransactionTemplate(manager), clock);
        user = new User(); user.setId(1L); user.setUserName("alice"); user.setEmail("alice@example.test");
        user.setProvider("local"); user.setPassword(passwords.encode("Current123!"));
        when(users.findByUserName("alice")).thenAnswer(call -> user);
        when(users.lockRewardUserByName("alice")).thenAnswer(call -> Optional.of(user));
        when(users.changePasswordIfUnchanged(eq(1L), anyString(), anyString(), anyLong(), anyString())).thenAnswer(call -> {
            user.setPassword(call.getArgument(2)); user.setTokenVersion(user.getTokenVersion() + 1); return 1;
        });
        doAnswer(call -> { otp = call.getArgument(1); return null; }).when(mail).sendPasswordChangeOtp(anyString(), anyString());
    }
    PasswordChangeService.Sent request() { return service.request("alice", "session-a", "Current123!", "New pass123!", "New pass123!"); }
    void status(int expected, org.junit.jupiter.api.function.Executable action) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, action).getStatusCode().value());
    }
    @Test void changesOnlyAfterValidOtpAndStoresHashWithNewTokenVersion() {
        var value = request();
        assertTrue(otp.matches("[0-9]{6}")); assertEquals("a***@example.test", value.maskedEmail());
        assertTrue(passwords.matches("Current123!", user.getPassword()));
        service.confirm("alice", "session-a", value.requestId(), otp);
        assertTrue(passwords.matches("New pass123!", user.getPassword()));
        assertFalse(passwords.matches("Current123!", user.getPassword())); assertEquals(1, user.getTokenVersion());
        status(400, () -> service.confirm("alice", "session-a", value.requestId(), otp));
    }
    @Test void rejectsWrongCurrentAndInvalidOrUnmatchedNewPasswordsBeforeEmail() {
        status(400, () -> service.request("alice", "s", "wrong", "New12345", "New12345"));
        status(400, () -> service.request("alice", "s", "Current123!", "short", "short"));
        status(400, () -> service.request("alice", "s", "Current123!", "New12345", "different"));
        status(400, () -> service.request("alice", "s", "Current123!", "Current123!", "Current123!"));
        String multibyte = "ế".repeat(25);
        status(400, () -> service.request("alice", "s", "Current123!", multibyte, multibyte));
        verifyNoInteractions(mail);
    }
    @Test void limitsFiveWrongAttemptsAndDoesNotChangePassword() {
        var value = request(); String good = otp; String wrong = "000000".equals(good) ? "111111" : "000000";
        for (int i = 0; i < 5; i++) status(400, () -> service.confirm("alice", "session-a", value.requestId(), wrong));
        status(400, () -> service.confirm("alice", "session-a", value.requestId(), good));
        verify(users, never()).changePasswordIfUnchanged(anyLong(), anyString(), anyString(), anyLong(), anyString());
    }
    @Test void repeatedWrongCurrentPasswordsAreThrottled() {
        for (int i = 0; i < 5; i++) status(400, () -> service.request("alice", "s", "wrong", "New12345", "New12345"));
        status(429, this::request);
        verifyNoInteractions(mail);
    }
    @Test void expiryAndDifferentSessionCannotUseOtp() {
        var value = request();
        status(400, () -> service.confirm("alice", "session-b", value.requestId(), otp));
        now = now.plusSeconds(301);
        status(400, () -> service.confirm("alice", "session-a", value.requestId(), otp));
    }
    @Test void resendHonorsCooldownAndInvalidatesPreviousRequest() {
        var first = request(); String oldOtp = otp;
        status(429, () -> service.resend("alice", "session-a", first.requestId()));
        now = now.plusSeconds(61);
        var second = service.resend("alice", "session-a", first.requestId());
        assertNotEquals(first.requestId(), second.requestId());
        status(400, () -> service.confirm("alice", "session-a", first.requestId(), oldOtp));
        service.confirm("alice", "session-a", second.requestId(), otp);
    }
    @Test void rejectsAnotherAccountAndGoogleAccounts() {
        var value = request(); User other = new User(); other.setId(2L); other.setEmail("b@example.test");
        when(users.findByUserName("bob")).thenReturn(other);
        status(400, () -> service.confirm("bob", "session-a", value.requestId(), otp));
        user.setProvider("google"); status(400, this::request);
    }
    @Test void emailFailureDoesNotCreateUsableChallenge() {
        doThrow(new org.springframework.mail.MailSendException("offline")).when(mail).sendPasswordChangeOtp(anyString(), anyString());
        status(503, this::request);
        verify(users, never()).changePasswordIfUnchanged(anyLong(), anyString(), anyString(), anyLong(), anyString());
    }
    @Test void changedEmailOrPasswordRequiresAnotherRequest() {
        var value = request(); user.setEmail("different@example.test");
        status(409, () -> service.confirm("alice", "session-a", value.requestId(), otp));
    }
}
