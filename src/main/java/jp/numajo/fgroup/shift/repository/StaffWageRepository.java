package jp.numajo.fgroup.shift.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jp.numajo.fgroup.shift.entity.StaffWage;

/**
 * 時給（staff_wages）のリポジトリ。
 */
public interface StaffWageRepository extends JpaRepository<StaffWage, Long> {

    /** その人の時給の行（SM-03-1 の表）。適用開始日の新しい順。 */
    List<StaffWage> findByUserIdOrderByStartDateDesc(Long userId);

    /** その人の1行（SM-03-1 の編集・削除）。ほかの人の行は見つからない。 */
    Optional<StaffWage> findByIdAndUserId(Long id, Long userId);

    /**
     * 期間 from〜to と1日でも重なる行（SM-03-1 の重なりの確認、SB-07 の時給）。適用開始日の古い順。
     * 終わりのない行（end_date が NULL）は、ずっと続くものとして扱う。excludeId の行は除く（null なら除かない）。
     */
    @Query("""
            SELECT w FROM StaffWage w
            WHERE w.user.id = :userId
              AND w.startDate <= :to
              AND (w.endDate IS NULL OR w.endDate >= :from)
              AND (:excludeId IS NULL OR w.id <> :excludeId)
            ORDER BY w.startDate ASC
            """)
    List<StaffWage> findOverlapping(@Param("userId") Long userId, @Param("from") LocalDate from,
            @Param("to") LocalDate to, @Param("excludeId") Long excludeId);
}
