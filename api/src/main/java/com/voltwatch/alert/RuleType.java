package com.voltwatch.alert;

public enum RuleType {
    THRESHOLD,
    RATE_OF_CHANGE,
    OFFLINE,
    SENSOR_FAULT,   // from a board health report
    BROWNOUT
}
