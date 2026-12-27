package vn.mini.bank.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Điểm vào của cầu nối liên ngân hàng. */
@SpringBootApplication
public class InterbankGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(InterbankGatewayApplication.class, args);
    }
}
