package org.example.meetingbe.repository;
import org.example.meetingbe.model.VipGrant;
import org.springframework.data.jpa.repository.JpaRepository;
public interface VipGrantRepository extends JpaRepository<VipGrant,Long> {
    boolean existsBySourceReference(String reference);
}
