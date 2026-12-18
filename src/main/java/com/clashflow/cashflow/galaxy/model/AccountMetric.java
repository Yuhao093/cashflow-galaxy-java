package com.clashflow.cashflow.galaxy.model;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class AccountMetric {

    private String tail;
    private String bankName;
    private String companyShort;
    private BigDecimal inflow;
    private BigDecimal outflow;
    private BigDecimal balance;
    private int txCount;

    public BigDecimal getNet() {
        BigDecimal in = inflow == null ? BigDecimal.ZERO : inflow;
        BigDecimal out = outflow == null ? BigDecimal.ZERO : outflow;
        return in.subtract(out).setScale(2, java.math.RoundingMode.HALF_UP);
    }
}
