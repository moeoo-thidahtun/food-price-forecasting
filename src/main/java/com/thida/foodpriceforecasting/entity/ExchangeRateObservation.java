package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "exchange_rate_observation", uniqueConstraints =
@UniqueConstraint(name = "uk_exchange_market_date",
        columnNames = {"geo_id", "observation_date"}),
        indexes = @Index(name = "ix_exchange_region_date",
                columnList = "region_id, observation_date"))
@Check(constraints = "exchange_rate_unofficial >= 0 "
        + "and lower(cast(exchange_rate_unofficial as varchar)) not in ('nan', 'infinity')")
@Getter
@Setter
@NoArgsConstructor
public class ExchangeRateObservation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "exchange_rate_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "region_id")
    private Region region;

    @Column(name = "geo_id", nullable = false)
    private String geoId;

    @Column(name = "adm1_name")
    private String adm1Name;

    @Column(name = "adm2_name")
    private String adm2Name;

    @Column(name = "market_name", nullable = false)
    private String marketName;

    @Column(name = "observation_date", nullable = false)
    private LocalDate observationDate;

    @Column(name = "exchange_rate_unofficial", nullable = false, columnDefinition = "numeric")
    private BigDecimal exchangeRateUnofficial;
}
