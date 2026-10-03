package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "spike_detection", uniqueConstraints = @UniqueConstraint(columnNames = {"region_id", "food_id", "observation_month", "unit"}))
@Getter
@Setter
@NoArgsConstructor
public class SpikeDetection {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long spikeId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "food_id", nullable = false)
    private Food food;

    @Column(nullable = false)
    private LocalDate observationMonth;

    @Column(nullable = false)
    private String unit;

    @Column(precision = 19, scale = 6)
    private BigDecimal percentageChange;

    @Column(nullable = false)
    private boolean spike;
}

