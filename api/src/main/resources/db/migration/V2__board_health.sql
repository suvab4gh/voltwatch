-- Latest health report of each board (one row per device, overwritten every 10 s).
-- No history on purpose: the readings table already keeps the measurements over time.
CREATE TABLE board_health (
  device_id      BIGINT PRIMARY KEY REFERENCES device(id),
  chip_model     VARCHAR(40) NOT NULL,
  chip_revision  INT NOT NULL,
  mac            VARCHAR(17) NOT NULL,
  rssi           INT NOT NULL,                  -- Wi-Fi signal in dBm, e.g. -58
  uptime_s       BIGINT NOT NULL,
  free_heap      BIGINT NOT NULL,               -- bytes
  reset_reason   VARCHAR(12) NOT NULL,          -- POWERON | BROWNOUT | PANIC | WATCHDOG | ...
  ina219_ok      BOOLEAN,                       -- NULL = sensor not fitted
  ds18b20_ok     BOOLEAN,
  send_failures  BIGINT NOT NULL,
  reported_at    TIMESTAMP WITH TIME ZONE NOT NULL
);
