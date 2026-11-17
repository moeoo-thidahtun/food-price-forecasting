package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "regional_monthly_rainfall", uniqueConstraints =
@UniqueConstraint(name = "uk_monthly_rainfall_region_month",
        columnNames = {"region_id", "observation_month"}))
@Check(constraints = "total_rainfall_mm >= 0 "
        + "and lower(cast(total_rainfall_mm as varchar)) not in ('nan', 'infinity') "
        + "and extract(day from observation_month) = 1")
@Getter
@Setter
@NoArgsConstructor
public class RegionalMonthlyRainfall {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "monthly_rainfall_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;

    @Column(name = "observation_month", nullable = false)
    private LocalDate observationMonth;

    @Column(name = "total_rainfall_mm", nullable = false, columnDefinition = "numeric")
    private BigDecimal totalRainfallMm;
}