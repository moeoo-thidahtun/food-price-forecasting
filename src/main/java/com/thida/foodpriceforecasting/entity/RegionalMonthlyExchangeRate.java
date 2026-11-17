package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "regional_monthly_exchange_rate", uniqueConstraints =
@UniqueConstraint(name = "uk_monthly_exchange_region_month",
        columnNames = {"region_id", "observation_month"}))
@Check(constraints = "average_exchange_rate >= 0 "
        + "and lower(cast(average_exchange_rate as varchar)) not in ('nan', 'infinity') "
        + "and extract(day from observation_month) = 1")
@Getter
@Setter
@NoArgsConstructor
public class RegionalMonthlyExchangeRate {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "monthly_exchange_rate_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;

    @Column(name = "observation_month", nullable = false)
    private LocalDate observationMonth;

    @Column(name = "average_exchange_rate", nullable = false, columnDefinition = "numeric")
    private BigDecimal averageExchangeRate;
}
