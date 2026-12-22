package com.aidlc.contracts.report;

public enum Severity {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL;

    /** Mức "nghiêm trọng" theo Cổng G: HIGH trở lên. */
    public boolean isSevere() {
        return this == HIGH || this == CRITICAL;
    }
}
