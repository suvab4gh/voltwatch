# Board health: design

## Why

VoltWatch becomes a **wireless health page for one Wi-Fi board** (ESP32 family). The INA219 sits
between the laptop's USB 5 V and the board's 5V/VIN pin, so it measures the power the board itself
draws. The DS18B20 measures board temperature. The page must answer: is the board alive, how much
power does it take, did the supply sag, did a sensor or its wiring fail, and did the board reset
because of a brownout.

## Goals

- Show which board is connected: chip model, revision, MAC, Wi-Fi signal.
- Live V, I, power (V x I) and temperature (exists, power is new).
- Scope with Vmin, Vmax, drop (Vmax - Vmin), Iavg, Imax over the readings on screen.
- Sensor status: INA219 and DS18B20 OK, missing, or not fitted.
- Board health: uptime, free memory, last reset reason, failed sends.
- Alerts: supply out of range (exists, threshold rule), board silent (exists), **sensor fault**
  and **brownout reset** (new).

## Non-goals

- No history of health messages; only the latest one per board is kept.
- No "leak" detection: the server cannot know what current is normal for the user's sketch.
  Iavg / Imax are shown; a max-current limit can be added later.
- No generic GPIO self-test: an ESP cannot tell a dead pin from an empty one.
- No support for other sensors or boards without Wi-Fi.

## Approaches considered

| | How | Trade-off |
|---|---|---|
| **A (chosen)** | Separate health message every 10 s; server keeps only the latest per board | Small and clean; readings table unchanged |
| B | Health fields on every reading (every 2 s) | Repeats static data about 43,000 times a day |
| C | One JSON column on the device | Fewer files, but untyped and H2/PostgreSQL treat JSON differently |

## Design

### Firmware (`voltwatch-node.ino`)

- Never halts. A missing INA219 or DS18B20 is reported instead of stopping the board.
  Readings are only sent when both sensors answer (a reading needs V, I and °C).
- Every 10 s: `POST /api/v1/health` with `X-API-KEY`:
  `deviceId, chipModel, chipRevision, mac, rssi, uptimeS, freeHeap, resetReason, ina219Ok,
  ds18b20Ok, sendFailures`.
  - `resetReason` from `esp_reset_reason()`: POWERON, BROWNOUT, PANIC, WATCHDOG, SOFTWARE, EXTERNAL,
    DEEPSLEEP, OTHER.
  - `ina219Ok` / `ds18b20Ok`: true, false, or null when the sensor is not fitted (`BARE_BOARD`).
  - `sendFailures`: readings that did not get a 201 since boot.
- `firmware/README.md`: wiring with the INA219 inline on 5V/VIN; power the board through VIN, not its
  own USB port, or the current bypasses the sensor.

### API

- New table `board_health` (Flyway `V2__board_health.sql`): one row per device, primary key
  `device_id` (FK to `device`), the fields above, plus `reported_at`.
- `POST /api/v1/health`: validated like readings (404 unknown device, 400 bad fields), API key
  required (add the path to `ApiKeyFilter`). Updates the row (insert if missing) and
  `device.last_seen_at`. Answers 204.
- Alerts, raised through the existing `AlertEngine.raise` (one OPEN alert per device and rule):
  - `SENSOR_FAULT` when a sensor goes from OK (or no earlier report) to false. Message names the
    sensor and its pins.
  - `BROWNOUT` when the board has rebooted (no earlier row, or uptime smaller than last time)
    and `resetReason` is BROWNOUT.
  - Only on the change, so an acknowledged alert is not raised again every 10 s.
- `GET /api/v1/devices`: each device gets a `health` object (null before the first report).
  The dashboard already polls this, so no new GET endpoint.

### Dashboard

- Board panel: chip model and revision, MAC, RSSI with bars, uptime, free memory, last reset
  (highlighted when BROWNOUT), sensor rows with pins and a tick or cross.
- Live readouts gain power in W.
- Scope stats line: Vmin, Vmax, drop, Iavg, Imax, computed in the browser from the readings already
  loaded (last 100, about 3 minutes).
- Alert list shows the two new rules with their own labels.

### Tests

- `POST /health` without key: 401. With key: 204, and `GET /devices` shows the health.
- Unknown device: 404. Bad body: 400.
- Sensor goes false: exactly one `SENSOR_FAULT`; the same report again: still one.
- Report with BROWNOUT after a reboot: one `BROWNOUT`; next report with larger uptime: no new alert.
- `PostgresIntegrationTest`: expects 2 migrations.

## Left to the builder

Column sizes, exact labels and the panel layout within the existing schematic-sheet style.
