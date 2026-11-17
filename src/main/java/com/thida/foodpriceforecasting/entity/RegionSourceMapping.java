package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "region_source_mapping", uniqueConstraints =
@UniqueConstraint(name = "uk_region_source_code",
        columnNames = {"source", "source_region_code"}))
@Getter
@Setter
@NoArgsConstructor
public class RegionSourceMapping {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "mapping_id")
    private Long id;

    @Column(nullable = false, length = 20)
    private String source;

    @Column(name = "source_region_code", nullable = false)
    private String sourceRegionCode;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;
}
