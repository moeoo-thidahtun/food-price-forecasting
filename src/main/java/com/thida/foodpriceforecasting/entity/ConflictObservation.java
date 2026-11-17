package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.time.LocalDate;

@Entity
@Table(name = "conflict_observation", uniqueConstraints =
@UniqueConstraint(name = "uk_conflict_district_month",
        columnNames = {"admin2_pcode", "observation_month"}),
        indexes = @Index(name = "ix_conflict_region_month",
                columnList = "region_id, observation_month"))
@Check(constraints = "events >= 0 and fatalities >= 0 "
        + "and extract(day from observation_month) = 1")
@Getter
@Setter
@NoArgsConstructor
public class ConflictObservation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "conflict_observation_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "region_id")
    private Region region;

    @Column(name = "admin1_pcode", nullable = false)
    private String admin1Pcode;

    @Column(name = "admin1_name", nullable = false)
    private String admin1Name;

    @Column(name = "admin2_pcode", nullable = false)
    private String admin2Pcode;

    @Column(name = "admin2_name", nullable = false)
    private String admin2Name;

    @Column(name = "observation_month", nullable = false)
    private LocalDate observationMonth;

    @Column(nullable = false)
    private long events;

    @Column(nullable = false)
    private long fatalities;
}
