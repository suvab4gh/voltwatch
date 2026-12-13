# VoltWatch requirements (v1)

This document says **what** VoltWatch does and how we check it. It describes the system
as it is built today. Where the build is different from the first plan in the white paper,
this document follows the build, and the difference is listed in section 6.

**Some words used below:**

- **Device**: a machine that sends measurements. In v1 the devices are fake ones run by
  `simulator/sim.py`.
- **Reading**: one set of measurements from a device at one moment: voltage (V),
  current (A), temperature (°C) and the time it was measured (`recordedAt`).
- **Alert**: a record saying "something is wrong with this device".
- **Operator**: the person watching the dashboard.
- **API**: the set of web addresses (URLs) that other programs call to talk to VoltWatch.
  All of them start with `/api/v1`.
- **API key**: a secret password sent in the `X-API-KEY` header of a request.

---

## 1. Functional requirements (user stories, as built)

A user story has the form "As a ___, I can ___, so that ___".

| # | User story | Endpoint | Done when |
| --- | --- | --- | --- |
| US-1 | As an operator (or the simulator), I can register a device with a name, a type (`BATTERY`, `SOLAR_INVERTER`, `SENSOR_NODE`) and safe limits (`minVoltage`, `maxVoltage`, `maxTempC`), so that VoltWatch knows what "normal" is for it. | `POST /devices` (API key needed) | 201 with the new device. 400 if data is invalid, 401 if the key is wrong or missing, 409 if the name is taken. |
| US-2 | As a device, I can send one reading, so that it is stored and checked. | `POST /readings` (API key needed) | 201 with the saved reading. 400 if invalid, 401 for a bad key, 404 if the device does not exist. |
| US-3 | As the system, I reject bad data with a clear message, so that wrong numbers never reach the database. | all endpoints | Every error has the same JSON shape: `{ "status", "error", "details": [...] }`. |
| US-4 | As the system, I raise an alert when a reading breaks a limit (THRESHOLD), when temperature jumps too fast (RATE_OF_CHANGE), or when a device goes quiet (OFFLINE), so that the operator does not have to watch every number. | runs inside `POST /readings` and every 30 s | Exactly one OPEN alert per device and rule, however many bad readings arrive. |
| US-5 | As an operator, I can list alerts, optionally only `OPEN` or only `ACKNOWLEDGED` ones, newest first. | `GET /alerts?status=OPEN` | 200. 400 if `status` is not a real status. |
| US-6 | As an operator, I can acknowledge an alert ("I have seen it"). | `PATCH /alerts/{id}/acknowledge` (no key) | 200 with the alert now `ACKNOWLEDGED`. 404 if it does not exist, 409 if already acknowledged. |
| US-7 | As an operator, I can see every device with its status `OK`, `WARNING` or `OFFLINE`. | `GET /devices` | Status is worked out on every request (see rule below). |
| US-8 | As an operator, I can see the most recent readings of one device, so the dashboard can draw a chart. | `GET /devices/{id}/readings?limit=100` | 200, newest first. `limit` is 1 to 500 (default 100). 404 for an unknown device. |
| US-9 | As an operator, I can open a web dashboard that refreshes every 5 seconds and shows the fleet, the alerts and a chart per device. | `/` (static page) | Page loads from the same server at `http://localhost:8080`. |
| US-10 | As a developer, I can run a simulator that pretends to be 10 devices and can fake faults (`overheat`, `spike`, `silent`, `bad`). | `simulator/sim.py` | Each fault leads to the expected alert or 400 (see README "Demo a fault"). |

### How device status is decided (US-7)

1. If the device has been silent for more than 60 seconds, it is **OFFLINE**.
   "Silent since" means `last_seen_at`, or `created_at` if the device has never sent anything.
2. Otherwise, if it has at least one OPEN alert, it is **WARNING**.
3. Otherwise it is **OK**.

The status is never stored in the database. It is calculated each time, so it can never be out of date.

### The three alert rules (US-4)

| Rule | Fires when | Not fired when |
| --- | --- | --- |
| THRESHOLD | `tempC > maxTempC`, or `voltage > maxVoltage`, or `voltage < minVoltage` | A value is exactly on the limit (the limit itself is still safe). |
| RATE_OF_CHANGE | Temperature rises **more than 10 °C** compared with the device's latest earlier reading, and the two readings are **at most 5 s apart** | First reading of a device; a rise of exactly 10 °C; a slow rise over a longer gap; a temperature drop; a reading that is older than the latest one (arrived late). |
| OFFLINE | Checked every 30 s: the device has been silent for more than 60 s | The device reported in the last 60 s. |

**De-duplication** (removing duplicates): while a device already has an OPEN alert for a rule,
the same rule does not open a second one. After the operator acknowledges it, a new fault can
open a new alert.

---

## 2. Non-functional requirements

Non-functional means "how well" rather than "what".

| # | Requirement | Status in v1 |
| --- | --- | --- |
| NFR-1 | Handle 10 devices sending one reading every 2 s (5 readings per second). | Works in local runs. The p95 latency (the time 95 % of requests finish within) has **not been measured yet**, so no number is claimed. |
| NFR-2 | Every endpoint documented in Swagger UI. | Done with springdoc-openapi: `http://localhost:8080/swagger-ui.html`. |
| NFR-3 | At least 20 automated tests; the build fails if one fails. | 30 tests, run with `./mvnw test`. |
| NFR-4 | Runs on a laptop with only Java 21 and Python 3. | Done: Maven wrapper (`mvnw`) and an H2 file database, nothing else to install. |
| NFR-5 | Same schema on the local database and on PostgreSQL 16. | Done: one Flyway script, H2 runs in PostgreSQL mode. Start PostgreSQL with the `postgres` profile. |
| NFR-6 | Writes from devices are protected by one API key. | Done for `POST /devices` and `POST /readings`. The key is compared in constant time (the check takes the same time for every wrong key, so the key cannot be guessed by timing). |
| NFR-7 | Data stays correct when two readings for the same device arrive at the same moment. | Done: the device row is locked while a reading is processed, and the database allows only one OPEN alert per device and rule. |
| NFR-8 | Errors always have one shape. | Done: `{ "status": 400, "error": "VALIDATION_FAILED", "details": [...] }`. |
| NFR-9 | Health check for uptime monitoring. | `GET /actuator/health`. |
| NFR-10 | `docker compose up` starts everything with one command. | **Not done yet** (Docker needs disk space on C:, see BUILD_LOG Step 4). |

---

## 3. Validation rules

"Validation" means checking the input before using it. Each rule below says where it is checked.

### Register a device (`POST /devices`)

| Field | Rule | Error |
| --- | --- | --- |
| `name` | Required, not blank, at most 80 characters | 400 `VALIDATION_FAILED` |
| `name` | Must not already exist | 409 `CONFLICT` (also if two requests race: the database `UNIQUE` on `name` catches it) |
| `type` | Required, one of `BATTERY`, `SOLAR_INVERTER`, `SENSOR_NODE` | 400 `MALFORMED_REQUEST` if the word is not one of these |
| `minVoltage`, `maxVoltage` | Required, 0 to 1000 V | 400 `VALIDATION_FAILED` |
| `minVoltage < maxVoltage` | Checked in `DeviceService`, and again by the database `CHECK` constraint | 400 `VALIDATION_FAILED` |
| `maxTempC` | Required, -40 to 150 °C | 400 `VALIDATION_FAILED` |
| header `X-API-KEY` | Must match the configured key | 401 `UNAUTHORIZED` |

### Send a reading (`POST /readings`)

| Field | Rule | Error |
| --- | --- | --- |
| `deviceId` | Required, and the device must exist | 400 if missing, 404 `NOT_FOUND` if unknown |
| `voltage` | Required, 0 to 1000 V | 400 `VALIDATION_FAILED` |
| `currentA` | Required, -500 to 500 A (current can flow both ways) | 400 `VALIDATION_FAILED` |
| `tempC` | Required, -40 to 150 °C | 400, for example `"tempC must be less than or equal to 150"` |
| `recordedAt` | Required, ISO-8601 time such as `2027-01-10T10:15:30Z`, not more than 60 s in the future (device clocks drift a little) | 400 `VALIDATION_FAILED` ("recordedAt is in the future"); 400 `MALFORMED_REQUEST` if not a valid time |
| header `X-API-KEY` | Must match the configured key | 401 `UNAUTHORIZED` |

### Query parameters

| Endpoint | Parameter | Rule | Error |
| --- | --- | --- | --- |
| `GET /devices/{id}/readings` | `limit` | Whole number 1 to 500, default 100 | 400 `VALIDATION_FAILED` |
| `GET /alerts` | `status` | Optional, `OPEN` or `ACKNOWLEDGED` | 400 `MALFORMED_REQUEST` |

---

## 4. Edge-case test matrix

An **edge case** is an unusual input at the border of a rule, where bugs like to hide.
Every row maps to a real test method in `api/src/test/java/com/voltwatch/`.

- **Unit tests** check one class on its own, with no web server and no database.
- **API tests** (`VoltWatchApiTest`) run the whole app in memory: a fake HTTP call (MockMvc)
  goes through controller, service and an in-memory H2 database built by the real Flyway script.

### Alert rules: `ThresholdRuleTest` (unit)

| Case | Input | Expected | Test method |
| --- | --- | --- | --- |
| Normal reading | 12.6 V, 35 °C on limits 11 to 14 V, max 60 °C | No alert | `normalReadingRaisesNothing` |
| Temperature exactly at limit | 60.0 °C, limit 60 °C | No alert | `tempExactlyAtLimitIsStillSafe` |
| Just above limit | 60.01 °C | THRESHOLD alert | `tempJustAboveLimitAlerts` |
| Voltage too low | 10.2 V, min 11 V | Alert, message has "below min" | `lowVoltageAlerts` |
| Voltage too high | 15.1 V, max 14 V | Alert, message has "above max" | `highVoltageAlerts` |

### Alert rules: `RateOfChangeRuleTest` (unit)

| Case | Input | Expected | Test method |
| --- | --- | --- | --- |
| First reading of a device | No previous reading | No alert | `firstReadingHasNothingToCompare` |
| Fast jump | 40 °C to 54 °C in 2 s | RATE_OF_CHANGE alert | `fastJumpAlerts` |
| Rise exactly on the limit | 40 °C to 50 °C in 2 s | No alert | `riseOfExactlyTenDegreesIsAllowed` |
| Slow warm-up | 40 °C to 54 °C over 10 minutes | No alert | `sameRiseAfterLongGapIsNormalWarmUp` |
| Out-of-order reading | "Current" reading is older than "previous" | No alert | `outOfOrderReadingDoesNotAlert` |
| Cooling down | 40 °C to 20 °C | No alert | `temperatureDropDoesNotAlert` |

### Device status: `DeviceStatusTest` (unit)

| Case | Input | Expected | Test method |
| --- | --- | --- | --- |
| Fresh and healthy | Seen 5 s ago, no open alert | OK | `recentDeviceWithoutAlertsIsOk` |
| Has a problem | Seen 5 s ago, open alert | WARNING | `openAlertMakesItWarning` |
| Silent | Seen 61 s ago (even with an open alert) | OFFLINE | `silentForOverAMinuteIsOffline` |
| Never reported | Registered 30 s ago: OK. Registered 61 s ago: OFFLINE | OK, then OFFLINE | `neverReportedDeviceGoesOfflineAfterAMinute` |

### Whole API: `VoltWatchApiTest`

| Case | Expected | Test method |
| --- | --- | --- |
| Valid reading is saved and can be read back | 201, then 1 reading in the list | `validReadingIsStored` |
| No API key on `POST /readings` | 401 `UNAUTHORIZED` | `missingApiKeyIs401` |
| Reading for a device that does not exist | 404 | `unknownDeviceIs404` |
| Temperature 151 °C | 400 `VALIDATION_FAILED` with the exact message | `temperatureOutOfRangeIs400WithDetails` |
| `recordedAt` one hour in the future | 400 | `futureTimestampIs400` |
| Same device name twice | 201, then 409 | `duplicateDeviceNameIs409` |
| `minVoltage` above `maxVoltage` | 400 | `minVoltageAboveMaxIs400` |
| Two overheat readings in a row | Exactly **one** OPEN THRESHOLD alert | `twoOverheatReadingsCreateOneAlert` |
| Device with an open alert | Listed as WARNING | `openAlertShowsDeviceAsWarning` |
| Acknowledge the same alert twice (no API key) | 200, then 409 | `acknowledgeTwiceIs409` |
| New fault after acknowledge | A second alert is created | `afterAcknowledgeANewFaultOpensANewAlert` |
| Late reading (20 s older) arrives after a newer one | `last_seen_at` stays at the newer time | `lateReadingDoesNotMoveLastSeenBackwards` |
| Device registered 2 min ago, never reported | OFFLINE alert after one monitor run; listed as OFFLINE | `silentDeviceGetsOfflineAlert` |
| `GET /alerts?status=BROKEN` | 400 | `badAlertStatusFilterIs400` |
| `GET /devices/{id}/readings?limit=501` | 400 | `readingsLimitAbove500Is400` |

Total: 5 + 6 + 4 + 15 = **30 tests**.

**Not covered by an automated test yet:** two readings for the same device arriving at exactly
the same moment (the row lock). The overheat demo in BUILD_LOG Steps 2 and 4 shows one alert on
H2 and on PostgreSQL, but the simulator sends readings one after another, so it does not prove
the lock. A test with two threads (ideally on PostgreSQL with Testcontainers) is planned.

---

## 5. Scope

| In v1 (built) | Out of v1 (later, or not planned) |
| --- | --- |
| 3 alert rules: THRESHOLD, RATE_OF_CHANGE, OFFLINE | Machine-learning anomaly detection |
| One shared API key for device writes | User accounts, login and roles for operators |
| Simulated devices (`sim.py`, 10 devices, 4 fault modes) | A real ESP32 board posting over Wi-Fi |
| Dashboard that polls every 5 s | Live push with WebSockets |
| H2 locally, PostgreSQL 16 with the `postgres` profile | Docker image and `docker compose up` |
| 30 JUnit + MockMvc tests | Testcontainers tests on real PostgreSQL, GitHub Actions CI |
| Runs on one laptop | AWS EC2 deployment, load balancing, Kubernetes |
| Alerts stay OPEN until acknowledged | Alerts that close by themselves when readings are normal again |
| Readings kept forever | A retention job that deletes old readings |
| Plain HTTP | HTTPS |

---

## 6. Differences from the white paper

| White paper said | What was built | Why |
| --- | --- | --- |
| A `status` column on `device` | No status column; status is calculated | A stored status was never updated and would show wrong values. |
| "Check, then save" for duplicate alerts | Same check, **plus** a device row lock **plus** a database unique constraint | Two readings at the same moment could both pass the check. |
| Rate of change between any two readings | Only readings at most 5 s apart | A normal slow warm-up looked like a fault. |
| API key on "write endpoints" | Only `POST /devices` and `POST /readings` | A key inside the browser's JavaScript would be public anyway. |
| PostgreSQL only | H2 locally, PostgreSQL 16 as a profile | PostgreSQL was not installed at first; H2 in PostgreSQL mode runs the same SQL. |
| Mockito + Testcontainers tests | JUnit unit tests + MockMvc tests on H2 | Testcontainers needs Docker; it comes later. |
| A silent device is counted from `last_seen_at` | If it never reported, counted from `created_at` | Otherwise a dead device would never be flagged. |
