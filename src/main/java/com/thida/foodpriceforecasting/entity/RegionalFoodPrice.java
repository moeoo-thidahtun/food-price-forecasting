package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "regional_food_price", uniqueConstraints = @UniqueConstraint(columnNames = {"region_id", "food_id", "observation_month", "unit"}))
@Getter
@Setter
@NoArgsConstructor
public class RegionalFoodPrice {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long regionalPriceId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "food_id", nullable = false)
    private Food food;

    @Column(nullable = false)
    private LocalDate observationMonth;

    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal representativePrice;

    @Column(nullable = false)
    private String unit;
}

