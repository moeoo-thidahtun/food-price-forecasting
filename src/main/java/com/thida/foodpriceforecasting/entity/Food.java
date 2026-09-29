package com.thida.foodpriceforecasting.entity;


import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "food")
@Getter
@Setter
@NoArgsConstructor
public class Food {

    @Id
    @Column(name ="food_id")
    private Long foodId; //WFP commodity_id

    @Column(name ="food_name", nullable = false)
    private String foodName;

    @Column(name = "food_category", nullable = false)
    private String foodCategory;
}
