package com.voltwatch.health;

/** Why the board last restarted, as the ESP32 reports it (esp_reset_reason()). */
public enum ResetReason {
    POWERON,
    BROWNOUT,     // supply voltage dropped too low and the chip reset itself
    PANIC,        // the sketch crashed
    WATCHDOG,
    SOFTWARE,     // ESP.restart()
    EXTERNAL,     // EN / reset button
    DEEPSLEEP,
    OTHER
}
