package vyshmarket.orders.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vyshmarket.orders.api.dto.CreateOrderRequest;
import vyshmarket.orders.api.dto.OrderResponse;
import vyshmarket.orders.domain.Order;
import vyshmarket.orders.service.OrderService;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Заказы: создание с асинхронной оплатой, список, статус")
public class OrderController {

    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "Создать заказ (202: оплата запущена асинхронно)")
    public ResponseEntity<OrderResponse> create(@RequestHeader("X-User-Id") String userId,
                                                @Valid @RequestBody CreateOrderRequest request) {
        Order order = service.createOrder(userId, request.amount(), request.description());
        return ResponseEntity.accepted()
                .location(URI.create("/api/orders/" + order.id()))
                .body(OrderResponse.from(order));
    }

    @GetMapping
    @Operation(summary = "Список заказов пользователя")
    public List<OrderResponse> list(@RequestHeader("X-User-Id") String userId) {
        return service.listOrders(userId).stream().map(OrderResponse::from).toList();
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Статус отдельного заказа")
    public OrderResponse get(@RequestHeader("X-User-Id") String userId, @PathVariable UUID orderId) {
        return OrderResponse.from(service.getOrder(userId, orderId));
    }
}