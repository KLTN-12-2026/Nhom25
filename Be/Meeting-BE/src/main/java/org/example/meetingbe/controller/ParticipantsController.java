package org.example.meetingbe.controller;

import org.example.meetingbe.model.Contact;
import org.example.meetingbe.model.Meeting;
import org.example.meetingbe.model.Participants;
import org.example.meetingbe.model.User;
import org.example.meetingbe.repository.IMeetingRepo;
import org.example.meetingbe.repository.IUserRepo;
import org.example.meetingbe.service.meeting.MeetingService;
import org.example.meetingbe.service.participants.ParticipantsService;
import org.example.meetingbe.service.user.IUserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import org.springframework.security.core.Authentication;
import org.example.meetingbe.service.meeting.MeetingRolesService;

@RestController
@RequestMapping("/api/participants")
@CrossOrigin(origins = "http://localhost:4200", allowedHeaders = "*")
public class ParticipantsController {
    @Autowired
    private ParticipantsService participantsService;
    @Autowired
    private IUserRepo userService;
    @Autowired
    private IMeetingRepo meetingService;
    @Autowired
    private MeetingRolesService meetingRoles;
    @Autowired private org.example.meetingbe.repository.IParticipantsRepo history;

    @GetMapping("/me")
    public org.springframework.data.domain.Page<org.example.meetingbe.dto.MeetingHistoryEntry> mine(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "5") int size,
            @RequestParam(defaultValue = "") String search, Authentication auth) {
        User actor = userService.findByUserName(authenticatedName(auth));
        if (actor == null || Boolean.TRUE.equals(actor.getStatus()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (page < 0 || size < 1 || size > 100 || search.length() > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tham số lịch sử không hợp lệ.");
        return history.history(actor.getId(), search.trim(), PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("joinAt"), Sort.Order.desc("id"))))
                .map(org.example.meetingbe.dto.MeetingHistoryEntry::from);
    }

    private String authenticatedName(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập.");
        return auth.getName();
    }
    @PutMapping("/leave")
    public Participants leaveMeeting(@RequestParam("userName") String userName, @RequestParam("meetingCode") String meetingCode,
                                     Authentication auth) {
        String actor = authenticatedName(auth);
        meetingRoles.leave(meetingCode, actor, true);
        User user = userService.findByUserName(actor);
        Meeting meeting = meetingService.findByCode(meetingCode);
        Participants participant = participantsService.findByUserIdAndMeetingId(user.getId(), meeting.getId());
        if (participant == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Participant does not exist");
        }
        return participant;
    }

    @GetMapping("/getPageParticipants")
    public ResponseEntity<Page<Participants>> getPageContactTrue(
            @RequestParam(name = "page",defaultValue = "0") int page,
            @RequestParam(name = "size",defaultValue = "5") int size,
            @RequestParam(name = "sort",defaultValue = "joinAt,asc") String[] sort, Authentication auth
    ) {
        authenticatedName(auth);
        if (auth.getAuthorities().stream().noneMatch(a -> "ADMIN".equals(a.getAuthority())))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        Sort.Direction direction = Sort.Direction.fromString(sort[1]);
        Pageable pageable = PageRequest.of(page, size, Sort.by(direction, sort[0]));

        Page<Participants> participants = participantsService.getAll(pageable);
        return ResponseEntity.ok(participants);
    }
    @GetMapping("/getAllByUserId")
    public ResponseEntity<Page<Participants>> getAllByUserId(
            @RequestParam("userId") Long id,
            @RequestParam(name = "page",defaultValue = "0") int page,
            @RequestParam(name = "size",defaultValue = "5") int size,
            @RequestParam(name = "sort",defaultValue = "leftAt,desc") String[] sort, Authentication auth
    ) {
        User actor = userService.findByUserName(authenticatedName(auth));
        if (actor == null || !actor.getId().equals(id)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        Sort.Direction direction = Sort.Direction.fromString(sort[1]);
        Pageable pageable = PageRequest.of(page, size, Sort.by(direction, sort[0]));

        Page<Participants> participants = participantsService.findAllByUserId(id,pageable);
        return ResponseEntity.ok(participants);
    }

    @PostMapping
    public Participants addNew(@RequestParam("userName") String userName, @RequestParam("meetingCode") String meetingCode,
                               Authentication auth){
        String actor = authenticatedName(auth);
        if (!auth.getName().equals(userName)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn chỉ được tham gia bằng tài khoản của mình.");
        }
        meetingRoles.state(meetingCode, actor);
        User user = userService.findByUserName(actor);
        Meeting meeting = meetingService.findByCode(meetingCode);
        if (user == null || meeting == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tài khoản hoặc phòng họp.");
        }
        Participants participant =participantsService.findByUserIdAndMeetingId(user.getId(), meeting.getId());
        if (participant != null) {
            if (participant.getLeftAt() != null) {
                participant.setJoinAt(LocalDateTime.now());
                participant.setLeftAt(null);
                participantsService.save(participant);
            }
            return participant;
        }
        participant = new Participants(LocalDateTime.now(),null,meeting,user);
        participantsService.save(participant);
        return participant;
    }

}
