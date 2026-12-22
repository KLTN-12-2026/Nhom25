package org.example.meetingbe.service.vip;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;

@Service
public class VipQuotaService {
    private final IUserRepo users; private final VipUsageRepository usage; private final VipPolicy policy;
    private final VipBudgetRepository budget;
    public VipQuotaService(IUserRepo users,VipUsageRepository usage,VipPolicy policy,VipBudgetRepository budget) {
        this.users=users;this.usage=usage;this.policy=policy;this.budget=budget;
    }
    private Instant since(String feature, Instant now) {
        return "AI_CHAT".equals(feature) ? now.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate()
            .atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant() : now.minus(Duration.ofDays(30));
    }
    private int limit(User user,String feature) {
        boolean vip=Boolean.TRUE.equals(user.getVip());
        return "AI_CHAT".equals(feature)?(vip?policy.vipChat:policy.freeChat):(vip?policy.vipSummary:policy.freeSummary);
    }
    public Map<String,Object> view(User user,String feature) {
        Instant now=Instant.now(); int limit=limit(user,feature);
        long used=usage.used(user.getId(),feature,since(feature,now),now.minus(Duration.ofMinutes(10)));
        return Map.of("limit",limit,"used",used,"remaining",Math.max(0,limit-used),
                "period","AI_CHAT".equals(feature)?"Ngày Việt Nam":"30 ngày gần nhất");
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Long reserve(Long userId,String feature) {
        if(!Set.of("AI_CHAT","SUMMARY").contains(feature))throw new IllegalArgumentException();
        budget.ensureExists();budget.lockBudget();
        User user=users.lockRewardUser(userId).orElseThrow();
        Instant now=Instant.now();
        if(policy.globalDailyLimit>0 && usage.used(null,null,since("AI_CHAT",now),now.minus(Duration.ofMinutes(10)))>=policy.globalDailyLimit)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Hệ thống đã đạt hạn mức AI hôm nay. Vui lòng thử lại ngày mai; lượt cá nhân chưa bị trừ.");
        if(usage.used(userId,feature,since(feature,now),now.minus(Duration.ofMinutes(10)))>=limit(user,feature))
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Đã hết lượt "
                +("AI_CHAT".equals(feature)?"trợ lý AI trong ngày":"tóm tắt trong 30 ngày gần nhất")
                +". Hãy xem hạn mức trong trang VIP hoặc nâng cấp gói.");
        VipFeatureUsage v=new VipFeatureUsage();v.userId=userId;v.feature=feature;v.state="RESERVED";v.createdAt=now;
        return usage.saveAndFlush(v).id;
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void finish(Long id, boolean success) {
        usage.findById(id).ifPresent(v->{v.state=success?"SUCCESS":"FAILED";usage.save(v);});
    }
}
