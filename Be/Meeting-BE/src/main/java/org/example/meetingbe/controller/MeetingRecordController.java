package org.example.meetingbe.controller;

import org.example.meetingbe.dto.MeetingRecordingDto;
import org.example.meetingbe.model.MeetingRecording;
import org.example.meetingbe.repository.IMeetingRecordingRepo;
import org.example.meetingbe.service.meetingRecording.IMeetingRecordingService;
import org.example.meetingbe.service.meetingRecording.MeetingRecordingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/meetingRecord")
@CrossOrigin(origins = "http://localhost:4200/", allowedHeaders = "*")
public class MeetingRecordController {
    @Autowired private org.example.meetingbe.service.meeting.MeetingResourceAccess access;
    @Autowired
    IMeetingRecordingService meetingRecordingService;
    @GetMapping("/{meetingId}")
    public ResponseEntity<MeetingRecording> findByMeetingId(@PathVariable("meetingId") Long id,
            org.springframework.security.core.Authentication auth){
        access.require(id, auth);
        MeetingRecording recording = meetingRecordingService.findByMeetingId(id);
        return recording == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(recording);
    }

    @PostMapping("/")
    public MeetingRecording addNewRecord(@jakarta.validation.Valid @RequestBody MeetingRecordingDto meetingRecording,
            org.springframework.security.core.Authentication auth){
        access.require(meetingRecording.getMeetingId(), auth);
        return meetingRecordingService.addOrUpdateMeetingRecord(meetingRecording);
    }
}
