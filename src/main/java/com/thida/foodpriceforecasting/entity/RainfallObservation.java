package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "rainfall_observation", uniqueConstraints =
@UniqueConstraint(name = "uk_rainfall_region_date",
        columnNames = {"region_id", "observation_date"}))
@Check(constraints = "rainfall_mm >= 0 "
        + "and lower(cast(rainfall_mm as varchar)) not in ('nan', 'infinity') "
        + "and extract(day from observation_date) in (1, 11, 21)")
@Getter
@Setter
@NoArgsConstructor
public class RainfallObservation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "rainfall_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;

    @Column(name = "observation_date", nullable = false)
    private LocalDate observationDate;

    @Column(name = "rainfall_mm", nullable = false, columnDefinition = "numeric")
    private BigDecimal rainfallMm;

    @Column
    private String version;
}
