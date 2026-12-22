package org.example.meetingbe.repository;
import org.example.meetingbe.model.VipBudget;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
public interface VipBudgetRepository extends JpaRepository<VipBudget,Long> {
    @Modifying @Query(value="insert into vip_budget (id) values (1) on duplicate key update id=1",nativeQuery=true) void ensureExists();
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select b from VipBudget b where b.id=1") VipBudget lockBudget();
}
