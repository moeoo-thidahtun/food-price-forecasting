package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name ="market")
@Getter
@Setter
@NoArgsConstructor
public class Market {
    @Id
    @Column(name = "market_id")
    private Long marketId; //WFP market_id

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "region_id",nullable = false)
    private Region region;

    @Column(name = "market_name")
    private String marketName;

    @Column(name = "admin2")
    private String admin2;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

}
