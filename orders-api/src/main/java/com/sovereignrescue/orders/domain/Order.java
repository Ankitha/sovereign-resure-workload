package com.sovereignrescue.orders.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "orders")
@Getter
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank
    @Column(nullable = false)
    @Setter
    private String customer;

    @NotBlank
    @Column(nullable = false)
    @Setter
    private String item;

    @Positive
    @Column(nullable = false)
    @Setter
    private int quantity;

    /**
     * Residency tag. The policy pack asserts every row must carry the boundary
     * it was created in, so a restore into the wrong boundary is detectable.
     */
    @Column(name = "boundary_id", nullable = false)
    @Setter
    private String boundaryId;

    @Column(name = "created_at", nullable = false)
    @Setter
    private Instant createdAt = Instant.now();

    protected Order() {
    }

    public Order(String customer, String item, int quantity, String boundaryId) {
        this.customer = customer;
        this.item = item;
        this.quantity = quantity;
        this.boundaryId = boundaryId;
        this.createdAt = Instant.now();
    }
}
