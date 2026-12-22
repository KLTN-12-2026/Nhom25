package org.example.meetingbe.repository;
import org.example.meetingbe.model.VipFeatureUsage;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
public interface VipUsageRepository extends JpaRepository<VipFeatureUsage,Long> {
    @Query("select count(v) from VipFeatureUsage v where (:userId is null or v.userId=:userId) "
        +"and (:feature is null or v.feature=:feature) and v.createdAt>=:since "
        +"and (v.state='SUCCESS' or (v.state='RESERVED' and v.createdAt>=:active))")
    long used(@Param("userId") Long userId,@Param("feature") String feature,@Param("since") Instant since,@Param("active") Instant active);
}
