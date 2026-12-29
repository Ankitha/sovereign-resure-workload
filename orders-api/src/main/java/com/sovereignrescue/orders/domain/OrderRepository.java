package com.sovereignrescue.orders.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Long> {

    List<Order> findByBoundaryId(String boundaryId);

    long countByBoundaryIdNot(String boundaryId);
}
