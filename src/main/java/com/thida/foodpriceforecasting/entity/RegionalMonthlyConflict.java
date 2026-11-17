package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.time.LocalDate;

@Entity
@Table(name = "regional_monthly_conflict", uniqueConstraints =
@UniqueConstraint(name = "uk_monthly_conflict_region_month",
        columnNames = {"region_id", "observation_month"}))
@Check(constraints = "total_events >= 0 and total_fatalities >= 0 "
        + "and extract(day from observation_month) = 1")
@Getter
@Setter
@NoArgsConstructor
public class RegionalMonthlyConflict {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "regional_conflict_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;

    @Column(name = "observation_month", nullable = false)
    private LocalDate observationMonth;

    @Column(name = "total_events", nullable = false)
    private long totalEvents;

    @Column(name = "total_fatalities", nullable = false)
    private long totalFatalities;
}