package jp.numajo.fgroup.shift.entity;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 時給（staff_wages）のエンティティ。
 */
@Entity
@Table(name = "staff_wages")
@Getter
@Setter
@NoArgsConstructor
public class StaffWage {

    /** 主キー */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    /** バイト */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    /** 適用開始日 */
    @Column(name = "start_date")
    private LocalDate startDate;

    /** 適用終了日（null＝終わりなし） */
    @Column(name = "end_date")
    private LocalDate endDate;

    /** 時給（円） */
    @Column(name = "hourly_wage")
    private int hourlyWage;

    /** 登録日時 */
    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    /** 更新日時 */
    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;
}
