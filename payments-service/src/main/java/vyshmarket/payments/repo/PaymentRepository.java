package vyshmarket.payments.repo;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vyshmarket.payments.domain.Payment;
import vyshmarket.payments.domain.PaymentStatus;

import java.sql.Timestamp;
import java.sql.Types;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PaymentRepository {

    private static final RowMapper<Payment> MAPPER = (rs, i) -> new Payment(
            rs.getObject("id", UUID.class),
            rs.getObject("order_id", UUID.class),
            rs.getString("user_id"),
            rs.getBigDecimal("amount"),
            PaymentStatus.valueOf(rs.getString("status")),
            rs.getString("reason"),
            rs.getTimestamp("created_at").toInstant());

    private final NamedParameterJdbcTemplate jdbc;

    public PaymentRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Payment payment) {
        jdbc.update("""
                INSERT INTO payments (id, order_id, user_id, amount, status, reason, created_at)
                VALUES (:id, :orderId, :userId, :amount, :status, :reason, :createdAt)
                """,
                new MapSqlParameterSource()
                        .addValue("id", payment.id())
                        .addValue("orderId", payment.orderId())
                        .addValue("userId", payment.userId())
                        .addValue("amount", payment.amount())
                        .addValue("status", payment.status().name())
                        .addValue("reason", payment.reason(), Types.VARCHAR)
                        .addValue("createdAt", Timestamp.from(payment.createdAt())));
    }

    /** Второй слой идемпотентности: заказ уже оплачен/отклонён? */
    public Optional<Payment> findByOrderId(UUID orderId) {
        return jdbc.query("""
                        SELECT id, order_id, user_id, amount, status, reason, created_at
                          FROM payments WHERE order_id = :orderId
                        """, new MapSqlParameterSource("orderId", orderId), MAPPER)
                .stream().findFirst();
    }
}