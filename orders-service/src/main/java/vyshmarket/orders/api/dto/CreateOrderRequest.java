package vyshmarket.orders.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreateOrderRequest(
        @NotNull(message = "Не указана сумма заказа")
        @DecimalMin(value = "0.01", message = "Сумма заказа должна быть больше нуля")
        @Digits(integer = 16, fraction = 2, message = "Не больше двух знаков после запятой")
        BigDecimal amount,

        @Size(max = 255, message = "Описание не длиннее 255 символов")
        String description
) {
}