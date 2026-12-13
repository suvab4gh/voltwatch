# VoltWatch low-level design (LLD)

The **low-level design** explains how the code is put together: which classes exist, what each
one does, how one request moves through them, and how the database is laid out. It describes
the code as it is today (`api/src/main/java/com/voltwatch/` and `V1__init.sql`).
The "what" (user stories, validation, tests) is in [requirements.md](requirements.md).

## Diagrams

The three diagrams are written in Mermaid, so GitHub draws them straight from this file and they
are easy to change when the code changes: architecture (below), one reading through the code
(section 4) and the database tables (section 7).

```mermaid
flowchart LR
    esp["ESP32 node<br/>INA219 + DS18B20"]
    sim["sim.py<br/>(test tool only)"]
    dash["Dashboard<br/>HTML/JS + Chart.js"]
    subgraph boot["Spring Boot :8080"]
        key["ApiKeyFilter<br/>X-API-KEY on POST"]
        ctrl["Controllers<br/>Device, Reading, Alert"]
        svc["Services"]
        eng["AlertEngine<br/>ThresholdRule, RateOfChangeRule"]
        mon["OfflineMonitor<br/>@Scheduled every 30 s"]
        repo["Repositories<br/>Spring Data JPA"]
    end
    db[("H2 / PostgreSQL 16<br/>Flyway V1__init.sql")]

    esp -- "POST /readings" --> key
    sim -. "POST devices, readings" .-> key
    key -- "key OK" --> ctrl
    dash -- "GET, PATCH ack (no key)" --> ctrl
    ctrl --> svc
    svc -- "check reading" --> eng
    mon -- "raise OFFLINE" --> eng
    svc -- "lock, save, query" --> repo
    eng -- "de-dup, save alert" --> repo
    mon -- "all devices" --> repo
    repo -- SQL --> db
```

---

## 1. The big picture

VoltWatch is **one Spring Boot program** (one Java process on port 8080) plus a separate Python
script.

- `simulator/sim.py` pretends to be 10 devices. On start it calls `GET /devices`, registers any
  device it does not find (`POST /devices`), then sends one reading per device every 2 s
  (`POST /readings`). Both POSTs carry the `X-API-KEY` header.
- The dashboard (`static/index.html`, `app.js`, `style.css`) is served by the same Spring Boot
  program but runs in the browser. Every 5 s it calls `GET /devices` and `GET /alerts`, loads
  `GET /devices/{id}/readings?limit=100` for the chart, and calls
  `PATCH /alerts/{id}/acknowledge` when the operator clicks the button.
- Inside Spring Boot the code is in **layers**:
  **controller** (talks HTTP) -> **service** (the rules) -> **repository** (talks to the database).
- A **scheduler** (`OfflineMonitor`) wakes up every 30 s on its own to look for silent devices.
- The database is **H2** (a small database that runs inside the Java program and stores its data
  in `api/data/`) or **PostgreSQL 16** with the `postgres` profile. **Flyway** creates the tables
  from `db/migration/V1__init.sql` on the first start.

---

## 2. Packages

The code is **packaged by feature**: everything about devices sits in one folder, everything about
alerts in another. Inside each folder there is a controller, a service and a repository.

| Package | What lives there |
| --- | --- |
| `com.voltwatch` | `VoltWatchApplication`: the `main` method. `@EnableScheduling` switches on `@Scheduled` jobs. |
| `com.voltwatch.device` | Registering and listing devices, and the device status logic. |
| `com.voltwatch.reading` | Receiving readings and returning recent readings. |
| `com.voltwatch.health` | Board health reports: keeps the latest one per board and raises SENSOR_FAULT / BROWNOUT. |
| `com.voltwatch.alert` | The alert rules, the engine that runs them, the offline scheduler, listing and acknowledging alerts. |
| `com.voltwatch.common` | Things every feature uses: the API key check and the error format. |

---

## 3. Key classes and what each one does

Some Spring words first:

- `@RestController`: a class whose methods answer HTTP requests and return JSON.
- `@Service` / `@Component`: a class Spring creates once and hands to whoever needs it
  (this is called **dependency injection**: classes get their helpers through the constructor
  instead of creating them).
- `@Transactional`: everything inside the method is one **transaction**, which means all database
  changes are saved together, or none are saved if something fails.
- **Entity**: a Java class that maps to one database table (one object = one row).
- **DTO** (data transfer object): a small class that only carries the JSON body of a request.
- **Repository**: an interface; Spring Data JPA writes the SQL for it from the method name.

### device

| Class | Kind | Responsibility |
| --- | --- | --- |
| `Device` | Entity (`device` table) | Name, type, limits, `lastSeenAt`, `createdAt`. Sets `createdAt` itself when created. |
| `DeviceType` | enum | `BATTERY`, `SOLAR_INVERTER`, `SENSOR_NODE`. |
| `DeviceRequest` | DTO (Java `record`) | Body of `POST /devices`, with range checks (`@NotBlank`, `@DecimalMin`, ...). |
| `DeviceView` | DTO (record) | What the API returns for a device: the stored fields **plus** the calculated `status`. |
| `DeviceStatus` | enum + logic | `OK` / `WARNING` / `OFFLINE`. `isSilent(device, now)` and `of(device, hasOpenAlert, now)` decide the status. `OFFLINE_AFTER` = 60 s. |
| `DeviceController` | REST controller | `POST /api/v1/devices` (201), `GET /api/v1/devices`. |
| `DeviceService` | Service | `register`: checks `minVoltage < maxVoltage` and that the name is free, then saves. `listWithStatus`: loads all devices and the set of device ids that have an OPEN alert (one query), and works out each status. |
| `DeviceRepository` | Repository | `existsByName`, and `findByIdForUpdate`, which locks the row (see 4). |

### reading

| Class | Kind | Responsibility |
| --- | --- | --- |
| `Reading` | Entity (`reading` table) | `deviceId`, `voltage`, `currentA`, `tempC`, `recordedAt`. |
| `ReadingRequest` | DTO (record) | Body of `POST /readings`, with range checks. |
| `ReadingController` | REST controller | `POST /api/v1/readings` (201) and `GET /api/v1/devices/{id}/readings?limit=` (limit 1 to 500, checked with `@Min`/`@Max`). |
| `ReadingService` | Service | `ingest`: the whole reading flow in one transaction (section 4). `recent`: 404 if the device is unknown, else the newest `limit` readings. |
| `ReadingRepository` | Repository | `findTopByDeviceIdOrderByRecordedAtDesc` (latest reading) and `findByDeviceIdOrderByRecordedAtDesc(deviceId, page)` (newest N). |

### alert

| Class | Kind | Responsibility |
| --- | --- | --- |
| `Alert` | Entity (`alert` table) | `Alert.open(deviceId, rule, message)` creates an OPEN alert with `openMarker = TRUE`. `acknowledge()` sets `ACKNOWLEDGED` and `openMarker = null`. `openMarker` is hidden from the JSON. |
| `RuleType` / `AlertStatus` | enums | `THRESHOLD`, `RATE_OF_CHANGE`, `OFFLINE` / `OPEN`, `ACKNOWLEDGED`. |
| `AlertRule` | interface | One method: `Optional<Alert> evaluate(Device device, Reading current, Reading previous)`. `Optional` means "maybe an alert, maybe nothing". |
| `ThresholdRule` | `AlertRule` | Temperature above max, else voltage above max, else voltage below min. Strictly greater / less, so a value on the limit is safe. Returns at most one alert, for the first problem found. |
| `RateOfChangeRule` | `AlertRule` | Alert if the temperature rose more than 10 °C (`MAX_RISE_C`) since the previous reading, only if the current reading is newer and at most 5 s (`MAX_GAP`) after it. |
| `AlertEngine` | Service | `check(device, current, previous)` runs **every** `AlertRule` bean. `raise(alert)` saves the alert only if no OPEN alert exists for the same device and rule. |
| `OfflineMonitor` | Component, `@Scheduled(fixedRate = 30_000)` | Every 30 s: for each device that `DeviceStatus.isSilent` says is silent, calls `AlertEngine.raise` with an OFFLINE alert. |
| `AlertService` | Service | `list(status)`: all alerts or only one status, newest first. `acknowledge(id)`: 404 if missing, 409 if already acknowledged, else acknowledge. |
| `AlertController` | REST controller | `GET /api/v1/alerts?status=` and `PATCH /api/v1/alerts/{id}/acknowledge`. |
| `AlertRepository` | Repository | `existsByDeviceIdAndRuleAndStatus` (the de-dup check), `findByStatusOrderByCreatedAtDesc`, `findAllByOrderByCreatedAtDesc`, `findDeviceIdsWithOpenAlerts`. |

### common

| Class | Kind | Responsibility |
| --- | --- | --- |
| `ApiKeyFilter` | Servlet filter (runs before any controller) | Only for `POST /api/v1/devices` and `POST /api/v1/readings`: compares `X-API-KEY` with the configured key using `MessageDigest.isEqual` (constant time). Wrong or missing: writes a 401 JSON error and stops. |
| `ApiException` | Exception | Thrown by services with a status and an error code. Helpers: `badRequest` (400), `notFound` (404), `conflict` (409). |
| `ErrorResponse` | record | The one error shape: `status`, `error`, `details[]`. |
| `GlobalExceptionHandler` | `@RestControllerAdvice` | Turns every known exception into an `ErrorResponse` (section 6). |

**Strategy pattern.** Each alert rule is its own class behind the `AlertRule` interface. Spring
finds every class that implements it and gives the whole list to `AlertEngine`. To add a new rule,
write one new class with `@Component`; `AlertEngine` does not change.

---

## 4. Reading ingest flow, step by step

This is the most important path in the system. It is drawn in the sequence diagram:

```mermaid
sequenceDiagram
    participant N as ESP32 node
    participant F as ApiKeyFilter
    participant C as ReadingController
    participant S as ReadingService
    participant E as AlertEngine
    participant R as AlertRule beans
    participant D as Database
    N->>F: POST /api/v1/readings
    F->>C: key matches
    C->>S: ingest(request)
    S->>D: SELECT device FOR UPDATE
    D-->>S: device row (locked)
    S->>D: latest reading
    D-->>S: previous or null
    S->>D: INSERT reading
    S->>E: check(device, saved, previous)
    loop each rule
        E->>R: evaluate
        R-->>E: Optional<Alert>
    end
    E->>D: OPEN alert exists?
    D-->>E: false
    E->>D: INSERT alert (OPEN)
    E-->>S: done
    S->>D: COMMIT
    S-->>C: saved Reading
    C-->>N: 201 Created
```

1. **`sim.py`** sends `POST /api/v1/readings` with the header `X-API-KEY` and a JSON body, for example
   `{"deviceId": 3, "voltage": 12.6, "currentA": 1.8, "tempC": 41.2, "recordedAt": "2027-01-10T10:15:30Z"}`.
2. **`ApiKeyFilter`** checks the key. Wrong or missing: **401**, nothing else runs.
3. **`ReadingController.ingest`** turns the JSON into a `ReadingRequest`. `@Valid` checks every field
   (required, ranges). Any failure: **400** with one line per bad field.
4. **`ReadingService.ingest`** starts one `@Transactional` transaction. Everything below is saved
   together or not at all.
5. **Future check.** If `recordedAt` is more than 60 s ahead of the server clock: **400** "recordedAt is in the future".
6. **Lock the device.** `DeviceRepository.findByIdForUpdate` runs `SELECT ... FOR UPDATE`. This
   **row lock** means another transaction that wants the same device row must wait until this
   one ends. So two readings for the same device are handled one after the other; readings for
   different devices still run in parallel. No row: **404**.
7. **Previous reading.** `ReadingRepository.findTopByDeviceIdOrderByRecordedAtDesc` loads the
   device's newest reading so far (by `recorded_at`), or `null` if this is the first one. It must
   be loaded **before** the new reading is saved, otherwise it would find the new one.
8. **Save the reading.** `INSERT` into `reading`.
9. **Update `last_seen_at`**, but only if the new `recordedAt` is newer than the stored value
   (or the stored value is empty). A reading that arrives late never moves it backwards. This
   change is made on the Java object; Hibernate (the JPA library) writes the `UPDATE` to the
   database by commit time at the latest.
10. **`AlertEngine.check(device, saved, previous)`** asks every rule:
    - `ThresholdRule` compares the reading with the device's limits.
    - `RateOfChangeRule` compares it with `previous` (skips if no previous, if the reading is
      not newer, or if the gap is over 5 s).
11. **Raise with de-dup.** For each alert a rule returns, `AlertEngine.raise` asks
    `existsByDeviceIdAndRuleAndStatus(deviceId, rule, OPEN)`. If an OPEN alert already exists,
    it does nothing. Otherwise it saves the new alert (`status = OPEN`, `open_marker = TRUE`).
12. **Commit.** The transaction ends: the reading, `last_seen_at` and any new alert are saved
    together, and the row lock is released.
13. **201 Created** with the saved reading as JSON. `sim.py` prints the status code.

If any step throws an exception, the whole transaction is **rolled back** (undone): no reading,
no `last_seen_at` change, no alert.

---

## 5. Other flows

### OfflineMonitor (every 30 s)

1. Spring calls `OfflineMonitor.checkSilentDevices()` every 30 000 ms (`fixedRate`), inside one transaction.
2. It loads all devices.
3. For each device, `DeviceStatus.isSilent(device, now)` checks if the last time we heard from it
   (`last_seen_at`, or `created_at` if it never reported) is more than 60 s ago.
4. If silent, it builds an OFFLINE alert with a message such as
   `"Node-07 silent since 2027-01-10T10:15:30Z"` or `"Node-07 has not reported since it was registered"`,
   and calls `AlertEngine.raise`, so the same de-dup applies: one OPEN OFFLINE alert per device.

Because the check runs every 30 s, the OFFLINE **alert** appears between 60 and 90 s after the
last reading. The OFFLINE **status** in `GET /devices` shows as soon as 60 s have passed, because
it is calculated on every request.

### Listing devices (`GET /devices`)

`DeviceService.listWithStatus` runs three queries: all devices, the set of device ids with at
least one OPEN alert, and all board health rows. Then for each device `DeviceStatus.of` gives
OFFLINE, WARNING or OK, and the device's latest health report (or `null`) is added.
Loading each list once avoids running extra queries per device.

### Board health report (`POST /health`, every 10 s)

1. `ApiKeyFilter` checks the key, `@Valid` checks the body (MAC format, RSSI -120..0, reset reason
   one of POWERON, BROWNOUT, PANIC, WATCHDOG, SOFTWARE, EXTERNAL, DEEPSLEEP, OTHER).
2. `HealthService.report` locks the device row (same lock as readings), loads the previous report.
3. A sensor flag that turns `false` (it was `true`, or there was no report yet) raises
   SENSOR_FAULT. `null` means the sensor is not fitted and never raises anything.
4. A new boot (no earlier report, or the uptime went down) with reset reason BROWNOUT raises BROWNOUT.
5. The row is overwritten with the new report and `last_seen_at` is set to now: a board that
   reports is alive, even if a sensor is broken.

Only changes raise alerts. The same faulty report every 10 s would otherwise re-open an alert
seconds after the user acknowledged it.

### Acknowledging an alert (`PATCH /alerts/{id}/acknowledge`)

`AlertService.acknowledge` loads the alert (404 if missing), refuses if it is already
ACKNOWLEDGED (409), else calls `alert.acknowledge()`, which sets `status = ACKNOWLEDGED` and
`open_marker = NULL`. Hibernate saves the change at commit. From now on, the same rule can open
a new alert for that device.

---

## 6. Error handling

Every error leaves the API in one shape, so the dashboard and the simulator only need one way to
read errors:

```json
{ "status": 400, "error": "VALIDATION_FAILED", "details": ["tempC must be less than or equal to 150"] }
```

| Where it comes from | HTTP status | `error` | `details` |
| --- | --- | --- | --- |
| `ApiKeyFilter` (written directly by the filter) | 401 | `UNAUTHORIZED` | "Missing or wrong X-API-KEY header" |
| `@Valid` on a request body (`MethodArgumentNotValidException`) | 400 | `VALIDATION_FAILED` | One line per bad field, sorted, e.g. "tempC must be less than or equal to 150" |
| `@Min`/`@Max` on a query parameter (`ConstraintViolationException`) | 400 | `VALIDATION_FAILED` | e.g. "recent.limit must be less than or equal to 500" |
| Unreadable JSON, wrong type, unknown enum word, bad date (`HttpMessageNotReadableException`, `MethodArgumentTypeMismatchException`) | 400 | `MALFORMED_REQUEST` | "Request body or parameter has a wrong type or format" |
| `ApiException.badRequest` (min >= max voltage, future time) | 400 | `VALIDATION_FAILED` | The message |
| `ApiException.notFound` (device or alert missing) | 404 | `NOT_FOUND` | The message |
| `ApiException.conflict` (duplicate name, already acknowledged) | 409 | `CONFLICT` | The message |
| Database constraint broken (`DataIntegrityViolationException`), e.g. two requests registering the same name at the same moment | 409 | `CONFLICT` | "Request conflicts with existing data" |

Services throw `ApiException` instead of building HTTP responses themselves, so the service code
stays about business rules, and `GlobalExceptionHandler` is the only place that knows about HTTP
error formats.

---

## 7. Database schema

```mermaid
erDiagram
    device ||--o{ reading : "sends"
    device ||--o{ alert : "raises"
    device ||--o| board_health : "latest report"
    device {
        BIGINT id PK
        VARCHAR name UK
        VARCHAR type
        NUMERIC min_voltage
        NUMERIC max_voltage
        NUMERIC max_temp_c
        TIMESTAMPTZ last_seen_at
        TIMESTAMPTZ created_at
    }
    reading {
        BIGINT id PK
        BIGINT device_id FK
        NUMERIC voltage
        NUMERIC current_a
        NUMERIC temp_c
        TIMESTAMPTZ recorded_at
    }
    alert {
        BIGINT id PK
        BIGINT device_id FK
        VARCHAR rule
        VARCHAR message
        VARCHAR status
        BOOLEAN open_marker
        TIMESTAMPTZ created_at
    }
    board_health {
        BIGINT device_id PK, FK
        VARCHAR chip_model
        VARCHAR mac
        INT rssi
        BIGINT uptime_s
        BIGINT free_heap
        VARCHAR reset_reason
        BOOLEAN ina219_ok
        BOOLEAN ds18b20_ok
        BIGINT send_failures
        TIMESTAMPTZ reported_at
    }
```

Three tables. One device has many readings and many alerts. Both `reading.device_id` and
`alert.device_id` are **foreign keys** to `device.id`, which means the database refuses a
reading or alert for a device that does not exist.

The script is written so it runs on **both** H2 and PostgreSQL. That is why it uses
`BIGINT GENERATED BY DEFAULT AS IDENTITY` (the standard SQL way to get an auto-numbered id)
instead of PostgreSQL's `BIGSERIAL`, and `TIMESTAMP WITH TIME ZONE` instead of `TIMESTAMPTZ`.

### `device`

| Column | Type | Why |
| --- | --- | --- |
| `id` | `BIGINT` identity, primary key | Auto-numbered id. |
| `name` | `VARCHAR(80) UNIQUE NOT NULL` | Human name like `Battery-03`. **UNIQUE** so two devices cannot share a name, even if two requests race past the service check. |
| `type` | `VARCHAR(20) NOT NULL` | `BATTERY`, `SOLAR_INVERTER` or `SENSOR_NODE`, stored as text so the table is readable. |
| `min_voltage`, `max_voltage` | `NUMERIC(6,2) NOT NULL` | Safe voltage range. `NUMERIC(6,2)` = up to 6 digits, 2 after the point (max 9999.99), exact (no floating-point rounding). |
| `max_temp_c` | `NUMERIC(5,2) NOT NULL` | Highest safe temperature. |
| `last_seen_at` | `TIMESTAMP WITH TIME ZONE`, may be NULL | Time of the newest reading. NULL until the first reading arrives. |
| `created_at` | `TIMESTAMP WITH TIME ZONE NOT NULL` | When it was registered. Used for "never reported" devices. |

- **`CHECK chk_voltage_range (min_voltage < max_voltage)`**: the database itself refuses
  impossible limits, as a second safety net after `DeviceService`.
- **No `status` column**, on purpose (see decision D3).

### `reading`

| Column | Type | Why |
| --- | --- | --- |
| `id` | `BIGINT` identity, primary key | |
| `device_id` | `BIGINT NOT NULL`, foreign key to `device(id)` | Which device sent it. |
| `voltage`, `current_a` | `NUMERIC(6,2) NOT NULL` | Volts and amps. |
| `temp_c` | `NUMERIC(5,2) NOT NULL` | Degrees Celsius. |
| `recorded_at` | `TIMESTAMP WITH TIME ZONE NOT NULL` | When the **device** measured it (not when the server got it). |

- **`INDEX idx_reading_device_time ON reading(device_id, recorded_at DESC)`**. An **index** is
  like the index at the back of a book: the database can jump to the right rows instead of reading
  the whole table. This one is sorted by device, then newest time first. It makes the two hot
  queries fast: "latest reading of device X" (every ingest) and "last 100 readings of device X"
  (every dashboard chart). This table grows fastest (about 430 000 rows a day at 5 readings/s),
  so this index matters most.

### `alert`

| Column | Type | Why |
| --- | --- | --- |
| `id` | `BIGINT` identity, primary key | |
| `device_id` | `BIGINT NOT NULL`, foreign key to `device(id)` | Which device. |
| `rule` | `VARCHAR(20) NOT NULL` | `THRESHOLD`, `RATE_OF_CHANGE` or `OFFLINE`. |
| `message` | `VARCHAR(200) NOT NULL` | Human text, e.g. "Battery-03 temp 78.4 °C exceeds 60.0 °C". |
| `status` | `VARCHAR(15) NOT NULL DEFAULT 'OPEN'` | `OPEN` or `ACKNOWLEDGED`. |
| `open_marker` | `BOOLEAN`, may be NULL | `TRUE` while OPEN, `NULL` after acknowledge. Only exists for the constraint below. |
| `created_at` | `TIMESTAMP WITH TIME ZONE NOT NULL` | When it was raised. Lists are sorted by this. |

- **`UNIQUE uq_one_open_alert (device_id, rule, open_marker)`**. A unique constraint says "no two
  rows may have the same values in these columns". The trick: in SQL, `NULL` is never equal to
  `NULL`, so rows with `open_marker = NULL` never clash. Result: a device can have **many
  acknowledged** alerts for a rule, but **at most one OPEN** one. This works the same on H2 and
  PostgreSQL. (PostgreSQL alone could use a "partial index" `WHERE status = 'OPEN'`, but H2 does
  not support that.)
- **`INDEX idx_alert_status ON alert(status)`**: speeds up `GET /alerts?status=OPEN` and the
  "which devices have an open alert" query used for the device status.
- The de-dup lookup `(device_id, rule, status)` can use the unique constraint's own index, which
  starts with `device_id, rule`.

---

## 8. Design decisions and the reason for each

| # | Decision | Reason |
| --- | --- | --- |
| D1 | **Three layers** (controller, service, repository) inside **feature packages** | Controllers only do HTTP, services hold the rules, repositories hold the SQL. Each part changes for one reason, and rules can be unit-tested without a web server or a database. Feature packages keep everything about one feature in one folder. |
| D2 | **Lock the device row** (`SELECT ... FOR UPDATE`) during ingest | Without it, two readings for the same device arriving together could both see "no OPEN alert" and both save one, or race on `last_seen_at`. Locking one row only blocks the same device, so different devices still run in parallel. |
| D3 | **No stored device status**; calculate it on every `GET /devices` | A stored status needs something to update it at the right moment (for example when a device goes quiet, nothing happens to trigger an update). A calculated value can never be stale. With 10 devices the cost is tiny. |
| D4 | **`open_marker` + unique constraint** as a second de-dup layer | The service check is the first layer; the database rule is the last word if the code ever has a bug. The NULL trick works on both H2 and PostgreSQL. |
| D5 | **RATE_OF_CHANGE only within 5 s** | A 14 °C rise over 10 minutes is a normal warm-up, not a fault. Only a fast jump is suspicious. |
| D6 | **Out-of-order readings** never move `last_seen_at` back and never trigger RATE_OF_CHANGE | Networks can deliver an older reading late. Comparing it with a newer one would give a fake "jump", and moving `last_seen_at` back would show a wrong time or even OFFLINE. |
| D7 | **Never-reported devices** are counted from `created_at` | Otherwise a device that died before its first reading would look fine forever. |
| D8 | **API key only on `POST /devices` and `POST /readings`** | Those are the writes devices make. The dashboard runs in the browser, so any key in its JavaScript would be visible to everyone; putting a key on acknowledge would add no real security. Proper operator login is out of scope for v1. |
| D9 | **Constant-time key compare** (`MessageDigest.isEqual`) | A normal `equals` stops at the first wrong character, so an attacker could measure response time to guess the key one character at a time. |
| D10 | **Strategy pattern for rules** | A new rule is one new class; `AlertEngine` and its tests do not change. |
| D11 | **One `@Transactional` ingest** | Reading, `last_seen_at` and alert are saved together or not at all, so the data is never half-updated. |
| D12 | **H2 locally, PostgreSQL 16 as a profile**, one Flyway script | The project runs on a laptop with only Java installed. H2 in PostgreSQL mode runs the same SQL, and the same script was proven on real PostgreSQL 16 (BUILD_LOG Step 4). |
| D13 | **Flyway owns the schema** (`ddl-auto: none`) | The tables are created only by versioned SQL scripts, never guessed by Hibernate, so every environment gets exactly the same schema. |
| D14 | **Reject `recordedAt` more than 60 s in the future** | Device clocks drift a little, so a small margin is allowed, but a far-future time would keep the device "online" for ever. |
| D15 | **One error format** from `GlobalExceptionHandler` | Clients need only one way to read errors; services just throw `ApiException`. |
| D16 | **Dashboard polls every 5 s** instead of WebSockets | Much simpler, and 5 s is fast enough to see an alert during a demo. |

---

## 9. Known limits of this design (v1)

- Alerts do not close by themselves. An OFFLINE alert stays OPEN after the device comes back, so
  the device shows WARNING until the operator acknowledges it.
- `ThresholdRule` reports only the first broken limit of a reading, and de-dup is per device and
  **rule**, so while a temperature THRESHOLD alert is OPEN, a voltage problem on the same device
  does not open a second THRESHOLD alert.
- `GET /alerts` returns every alert with no limit or paging, and readings are kept forever.
- A reading with a very old `recordedAt` is accepted (there is no lower limit).
- Plain HTTP, one shared API key, no operator login.
