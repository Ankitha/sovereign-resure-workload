package com.sovereignrescue.orders.web;

import com.sovereignrescue.orders.boundary.SovereignProperties;
import com.sovereignrescue.orders.domain.Order;
import com.sovereignrescue.orders.domain.OrderRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/**
 * The critical user journey. If this stops working, the workload is down.
 * Used as the "runtime survivability" signal during a disruption.
 */
@RestController
@RequestMapping("/orders")
public class OrderController {

    private final OrderRepository repository;
    private final SovereignProperties properties;

    public OrderController(OrderRepository repository, SovereignProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    public record CreateOrderRequest(
            @NotBlank String customer,
            @NotBlank String item,
            @Positive int quantity) {
    }

    public record UpdateOrderRequest(
            @NotBlank String customer,
            @NotBlank String item,
            @Positive int quantity) {
    }

    @GetMapping
    public List<Order> list() {
        return repository.findAll();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Order> get(@PathVariable Long id) {
        return repository.findById(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<Order> create(@Valid @RequestBody CreateOrderRequest request) {
        Order saved = repository.save(new Order(
                request.customer(),
                request.item(),
                request.quantity(),
                properties.getBoundary().getId()));
        return ResponseEntity.created(URI.create("/orders/" + saved.getId())).body(saved);
    }

    /**
     * Update an existing order. Rounds out the critical user journey beyond
     * create/read so runtime survivability during a disruption can be shown
     * against a full CRUD workload, not just reads and inserts.
     */
    @PutMapping("/{id}")
    public ResponseEntity<Order> update(@PathVariable Long id, @Valid @RequestBody UpdateOrderRequest request) {
        return repository.findById(id)
                .map(order -> {
                    order.setCustomer(request.customer());
                    order.setItem(request.item());
                    order.setQuantity(request.quantity());
                    return ResponseEntity.ok(repository.save(order));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        if (!repository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        repository.deleteById(id);
        return ResponseEntity.noContent().build();
    }
}
