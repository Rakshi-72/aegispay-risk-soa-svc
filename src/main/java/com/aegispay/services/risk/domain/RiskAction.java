package com.aegispay.services.risk.domain;

public enum RiskAction {
    ALLOW(0),
    REVIEW(1),
    BLOCK(2);

    private final int severity;

    RiskAction(int severity) {
        this.severity = severity;
    }

    public RiskAction max(RiskAction other) {
        return this.severity >= other.severity ? this : other;
    }
}
