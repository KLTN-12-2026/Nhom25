package org.example.meetingbe.repository;

import org.example.meetingbe.model.Contact;
import org.example.meetingbe.model.Payment;
import org.example.meetingbe.model.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
@Transactional
@Repository
public interface IUserRepo extends JpaRepository<User, Long> {
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update User u set u.password = :newHash, u.tokenVersion = u.tokenVersion + 1 "
            + "where u.id = :id and u.password = :oldHash and u.tokenVersion = :version and u.email = :email "
            + "and (u.status is null or u.status = false) and (u.provider is null or u.provider <> 'google')")
    int changePasswordIfUnchanged(@Param("id") Long id, @Param("oldHash") String oldHash,
            @Param("newHash") String newHash, @Param("version") long version, @Param("email") String email);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> lockRewardUser(@Param("id") Long id);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.userName = :name")
    Optional<User> lockRewardUserByName(@Param("name") String name);
    @Query("select u from User as u where u.userName like :userName")
    Page<User> findByUserName(String userName,Pageable pageable);
    User findByUserName(String userName);
    Page<User> findBy(Pageable pageable);
    Boolean existsByUserName(String userName);
    Boolean existsByEmail(String email);
    Optional<User> findByEmail(String email);
    @Query("UPDATE User u SET u.status = true WHERE u.id = :id")
    Boolean updateStatusUser(Long id);
    @Query("SELECT COUNT(u) FROM User u WHERE FUNCTION('YEAR', u.createAt) = :year")
    long countByYear(int year);
    long countByIsVipTrue();
    @Query("select count(u) from User u where u.isVip=true or u.vipExpiresAt>:now or u.rewardVipExpiresAt>:now")
    long countEffectiveVip(@Param("now") java.time.Instant now);
    @Query("select u from User u where u.isVip=true or u.vipExpiresAt>:now or u.rewardVipExpiresAt>:now")
    List<User> effectiveVip(@Param("now") java.time.Instant now);
    @Query("select u from User u where (u.isVip is null or u.isVip=false) and (u.vipExpiresAt is null or u.vipExpiresAt<=:now) and (u.rewardVipExpiresAt is null or u.rewardVipExpiresAt<=:now)")
    List<User> effectiveNormal(@Param("now") java.time.Instant now);
    List<User> getAllByIsVipTrue();
    List<User> getAllByIsVipFalse();
    Page<User> getAllByStatusTrue(Pageable pageable);
    Page<User> getAllByStatusFalse(Pageable pageable);
    @Query("SELECT DISTINCT FUNCTION('YEAR', u.createAt) FROM User u ORDER BY FUNCTION('YEAR', u.createAt)")
    List<Integer> findAllYears();

    @Query("SELECT u FROM User u WHERE FUNCTION('YEAR', u.createAt) = :year")
    List<User> getAllByYear(@Param("year") int year);

    @Query("SELECT FUNCTION('MONTH', u.createAt), COUNT(u) " +
            "FROM User u " +
            "WHERE FUNCTION('YEAR', u.createAt) = :year " +
            "GROUP BY FUNCTION('MONTH', u.createAt) " +
            "ORDER BY FUNCTION('MONTH', u.createAt)")
    List<Object[]> countRegistrationsByMonth(@Param("year") int year);

    @Modifying
    @Query("UPDATE User u SET u.isVip = true WHERE u.userName = :userName")
    int updateUserVip(String userName);
}
