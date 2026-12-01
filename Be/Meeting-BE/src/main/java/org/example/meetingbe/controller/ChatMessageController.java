package org.example.meetingbe.controller;

import org.example.meetingbe.model.ChatMessage;

import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.SendTo;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/chat")
@CrossOrigin(origins = "http://localhost:4200/", allowedHeaders = "*")
public class ChatMessageController {

    public record PublicMessage(String sender, String content, String type) {}
    @MessageMapping("/chat.sendMessage")
    @SendTo("/topic/public")
    public PublicMessage sendMessage(@Payload PublicMessage chatMessage, java.security.Principal principal) {
        if (principal == null) throw new org.springframework.security.access.AccessDeniedException("Vui lòng đăng nhập.");
        if (chatMessage.content() == null || chatMessage.content().isBlank() || chatMessage.content().length() > 255)
            throw new IllegalArgumentException("Tin nhắn phải có từ 1 đến 255 ký tự.");
        return new PublicMessage(principal.getName(), chatMessage.content().trim(), "CHAT");
    }

//    @MessageMapping("/chat.addUser")
//    @SendTo("/topic/public")
//    public ChatMessage addUser(@Payload ChatMessage chatMessage,
//                               SimpMessageHeaderAccessor headerAccessor) {
//        // Add username in web socket session
//        headerAccessor.getSessionAttributes().put("username", chatMessage.getUser());
//        return chatMessage;
//    }

}
