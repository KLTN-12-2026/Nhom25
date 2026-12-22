package org.example.meetingbe.repository;

import org.example.meetingbe.model.Payment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface IPaymentRepo extends JpaRepository<Payment, Long> {
    java.util.Optional<Payment> findByReference(String reference);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.reference = :ref")
    java.util.Optional<Payment> findOrder(@Param("ref") String reference);
    @Query("SELECT SUM(p.total) FROM Payment p WHERE p.status = true")
    Double getTotalRevenue();

    @Query("SELECT COUNT(p) FROM Payment p WHERE p.status = true")
    Long countSuccessfulPayments();

    @Query("SELECT SUM(p.total) " +
            "FROM Payment p " +
            "WHERE p.status = true AND FUNCTION('YEAR', p.createAt) = :year")
    Double getTotalRevenueByYear(@Param("year") int year);

    @Query("SELECT SUM(p.total) FROM Payment p WHERE p.status = true AND p.user.id = :userId")
    Double getTotalSpentByUser(@Param("userId") Long userId);

    @Query(
            value = "SELECT MONTH(p.create_at) AS month, SUM(p.total) AS total " +
                    "FROM payment p " +
                    "WHERE p.status = true AND YEAR(p.create_at) = :year " +
                    "GROUP BY MONTH(p.create_at) " +
                    "ORDER BY MONTH(p.create_at)",
            nativeQuery = true
    )
    List<Object[]> getMonthlyTotalsByYear(@Param("year") int year);

    @Query("SELECT DISTINCT FUNCTION('YEAR', p.createAt) FROM Payment p ORDER BY FUNCTION('YEAR', p.createAt)")
    List<Integer> findAllYears();
    @Query("SELECT COUNT(p) FROM Payment p WHERE p.status = true AND FUNCTION('YEAR', p.createAt) = :year")
    long countByYear(int year);

}
