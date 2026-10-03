package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "wfp_food_price", uniqueConstraints = @UniqueConstraint(columnNames = {"market_id", "food_id", "observation_date", "unit", "currency", "price_type", "price_flag"}))
@Getter
@Setter
@NoArgsConstructor
public class WfpFoodPrice {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long foodPriceId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_id", nullable = false)
    private Market market;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "food_id", nullable = false)
    private Food food;
    @Column(nullable = false)
    private LocalDate observationDate;
    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal price;
    @Column(nullable = false)
    private String unit;
    @Column(nullable = false)
    private String currency;
    @Column(nullable = false)
    private String priceType;
    @Column(nullable = false)
    private String priceFlag;
}

