package org.example.meetingbe.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import com.github.benmanes.caffeine.cache.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api/meeting")
public class MeetingAiController {
    private final IMeetingRepo meetings;
    private final IUserRepo users;
    private final IParticipantsRepo participants;
    private final org.example.meetingbe.service.meeting.MeetingResourceAccess access;
    private final org.example.meetingbe.service.meetingAi.MeetingRagService rag;
    private final org.example.meetingbe.service.vip.VipQuotaService quota;
    private final java.util.concurrent.Semaphore generationSlots = new java.util.concurrent.Semaphore(4);
    private final Cache<Long, AtomicBoolean> requests = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofMinutes(5)).build();

    public MeetingAiController(IMeetingRepo meetings, IUserRepo users, IParticipantsRepo participants,
                               org.example.meetingbe.service.meeting.MeetingResourceAccess access,
                               org.example.meetingbe.service.meetingAi.MeetingRagService rag,
                               org.example.meetingbe.service.vip.VipQuotaService quota) {
        this.meetings = meetings; this.users = users; this.participants = participants;
        this.access = access;
        this.rag = rag;
        this.quota=quota;
    }
    public record Question(@NotBlank @Size(max = 2000) String question, @Size(max = 2000) String previousQuestion) {
        public Question(String question) { this(question, null); }
    }
    public record Answer(String answer) {}

    @PostMapping("/rooms/{code}/ai-chat")
    public org.example.meetingbe.service.meetingAi.MeetingRagService.Reply ask(@PathVariable String code, @Valid @RequestBody Question body, Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập.");
        Meeting meeting = meetings.findByCode(code);
        if (meeting == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Phòng họp không tồn tại.");
        User user = users.findByUserName(auth.getName());
        if (user == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập lại.");
        Participants member = user == null ? null : participants.findByUserIdAndMeetingId(user.getId(), meeting.getId());
        if (member == null || member.isRemoved() || member.getJoinAt() == null || member.getLeftAt() != null
                || meeting.getEndTime() != null || Boolean.TRUE.equals(user.getStatus()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn cần tham gia phòng họp để hỏi AI.");
        access.requireForAi(meeting, user);
        AtomicBoolean busy = requests.get(user.getId(), id -> new AtomicBoolean());
        if (!busy.compareAndSet(false, true)) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                "Vui lòng chờ AI trả lời câu hỏi trước.");
        if (!generationSlots.tryAcquire()) {
            busy.set(false);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trợ lý đang xử lý nhiều yêu cầu. Vui lòng thử lại sau.");
        }
        Long reservation=null;boolean charged=false;
        try {
            String question = body.question().trim();
            reservation=quota.reserve(user.getId(),"AI_CHAT");
            var reply=rag.answer(user.getId(), meeting, question);
            charged=reply.generated();
            return reply;
        }
        finally {
            try {if(reservation!=null)quota.finish(reservation,charged);}
            finally {generationSlots.release(); busy.set(false);}
        }
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> error(ResponseStatusException e) {
        if (e.getStatusCode().value() == 409)
            return ResponseEntity.status(e.getStatusCode()).body(Map.of("code", "MEETING_CONNECTION_REQUIRED",
                    "message", Objects.requireNonNullElse(e.getReason(), "Hãy kết nối lại phòng họp.")));
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",
                Objects.requireNonNullElse(e.getReason(), "Xử lý AI thất bại.")));
    }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalidQuestion() {
        return ResponseEntity.badRequest().body(Map.of("message", "Câu hỏi phải có từ 1 đến 2000 ký tự."));
    }
}
