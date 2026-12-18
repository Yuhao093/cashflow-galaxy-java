package com.clashflow.cashflow;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.clashflow.cashflow.sms.mapper")
public class CashFlowGalaxyApplication {

    public static void main(String[] args) {
        SpringApplication.run(CashFlowGalaxyApplication.class, args);
    }
}
