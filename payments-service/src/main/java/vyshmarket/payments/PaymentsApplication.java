package vyshmarket.payments;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Счета и деньги: CAS-баланс, Transactional Inbox + Outbox, exactly-once списание. */
@SpringBootApplication
@EnableScheduling
public class PaymentsApplication {
    public static void main(String[] args) {
        SpringApplication.run(PaymentsApplication.class, args);
    }
}