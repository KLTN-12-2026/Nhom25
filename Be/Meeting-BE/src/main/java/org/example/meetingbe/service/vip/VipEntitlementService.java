package org.example.meetingbe.service.vip;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;

@Service
public class VipEntitlementService {
    private final IUserRepo users;
    private final VipGrantRepository grants;
    private final jakarta.persistence.EntityManager entityManager;
    public VipEntitlementService(IUserRepo users, VipGrantRepository grants,jakarta.persistence.EntityManager entityManager) {
        this.users=users; this.grants=grants;this.entityManager=entityManager;
    }
    @Transactional
    public User grant(Long userId, int days, String source, String reference) {
        User user=users.lockRewardUser(userId).orElseThrow();
        // Payment's eager owner may have entered the persistence context before waiting for this lock.
        entityManager.refresh(user,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(grants.existsBySourceReference(reference)) return user;
        if(days<1 || days>365) throw new IllegalArgumentException("Invalid VIP duration");
        Instant now=Instant.now(), base=user.getEffectiveVipExpiresAt();
        if(base==null || base.isBefore(now)) base=now;
        Instant expires=base.plus(Duration.ofDays(days));
        // is_vip remains the legacy perpetual grant. Never clear or repurpose it.
        if(!user.isLegacyVip()) {
            user.setVipExpiresAt(expires);
            if("REWARD".equals(source)) user.setRewardVipExpiresAt(expires);
            users.save(user);
        }
        VipGrant grant=new VipGrant(); grant.userId=userId; grant.source=source;
        grant.sourceReference=reference; grant.days=days; grant.grantedAt=now;
        grant.expiresAt=user.isLegacyVip()?null:expires; grants.save(grant);
        return user;
    }
}
