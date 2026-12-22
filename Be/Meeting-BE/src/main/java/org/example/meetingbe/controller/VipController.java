package org.example.meetingbe.controller;
import org.example.meetingbe.security.AccountAccess;
import org.example.meetingbe.service.vip.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import java.util.*;
@RestController @RequestMapping("/api/vip")
public class VipController {
    private final VipPolicy policy; private final VipQuotaService quota; private final AccountAccess access;
    public VipController(VipPolicy policy,VipQuotaService quota,AccountAccess access){this.policy=policy;this.quota=quota;this.access=access;}
    @GetMapping("/plan") public Map<String,Object> plan() {
        return Map.of("code",VipPolicy.PLAN,"name","VIP 30 ngày","priceVnd",policy.price,"days",policy.days,
            "freeChatDaily",policy.freeChat,"vipChatDaily",policy.vipChat,"freeSummary30Days",policy.freeSummary,
            "vipSummary30Days",policy.vipSummary,"freeRoomMinutes",VipPolicy.FREE_ROOM_MINUTES,"vipRoomMinutes",VipPolicy.VIP_ROOM_MINUTES);
    }
    @GetMapping("/me") public Map<String,Object> me(Authentication auth) {
        var user=access.current(auth);
        return Map.of("vip",Boolean.TRUE.equals(user.getVip()),"legacyPermanent",user.isLegacyVip(),
            "expiresAt",Objects.toString(user.getEffectiveVipExpiresAt(),""),"roomMinutes",VipPolicy.roomMinutes(user),
            "canExportSummary",Boolean.TRUE.equals(user.getVip()),"chat",quota.view(user,"AI_CHAT"),"summary",quota.view(user,"SUMMARY"));
    }
}
