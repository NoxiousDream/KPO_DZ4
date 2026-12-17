package vyshmarket.payments.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI paymentsOpenApi() {
        return new OpenAPI().info(new Info()
                .title("ВышМаркет — Payments Service")
                .version("1.0.0")
                .description("Счета и деньги: CAS-баланс, Transactional Inbox + Outbox, exactly-once списание."));
    }
}