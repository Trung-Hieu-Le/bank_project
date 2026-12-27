package vn.mini.bank;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Điểm vào của modular monolith. Mỗi package con trực tiếp (iam, account...) là một module. */
@SpringBootApplication
public class BankCoreApplication {

    public static void main(String[] args) {
        SpringApplication.run(BankCoreApplication.class, args);
    }
}
