# VoltWatch

Wireless health page for Wi-Fi boards. An ESP32 with an INA219 in its USB supply and a DS18B20 sends
voltage / current / temperature readings every 2 s and a health report every 10 s (chip, Wi-Fi signal,
uptime, free memory, last reset reason, sensors answering or not) to a Spring Boot REST API. A rule
engine raises alerts for a sagging supply, overheating, a silent board, a failed sensor and a brownout
reset, and a web dashboard shows it all. The same node can also watch a battery or solar panel.

**Stack:** Java 21, Spring Boot 3 (Web, Data JPA, Validation, Actuator), Flyway, H2 / PostgreSQL,
springdoc-openapi, JUnit 5 + MockMvc + Testcontainers, ESP32 firmware (Arduino C++), HTML/CSS/JS +
Chart.js dashboard, Docker Compose. A Python simulator is kept only as a test tool for fault injection.

```
[ESP32 sensor nodes]  --POST /readings, /health (X-API-KEY)----> +----------------------------+
                                                                  | VoltWatch API (Spring Boot)|
[Dashboard - polls every 5 s] --GET /devices, /alerts-----------> | controller -> service ->   |
                                                                  | repository + OfflineMonitor|
                                                                  +-------------+--------------+
                                                                                |
                                                                   H2 (local) / PostgreSQL
```

**Real device:** wiring and setup in [firmware/README.md](firmware/README.md).

**Docs:** [requirements](docs/requirements.md) · [low-level design](docs/lld.md) ·
[diagrams](docs/lld.md#diagrams) · [build log](docs/BUILD_LOG.md)

## Run it locally

Needs only **Java 21+** and **Python 3**. Maven comes with the project (`mvnw`), and the database is a
local H2 file, so nothing else has to be installed.

```bash
# 1. Start the API (first run downloads dependencies)
cd api
./mvnw spring-boot:run          # Windows PowerShell: .\mvnw.cmd spring-boot:run
# wait for "Started VoltWatchApplication" and keep this terminal open

# 2. Connect a real ESP32 node (see firmware/README.md), or, for testing only, start the simulator
cd simulator
pip install -r requirements.txt
python sim.py
```

Then open:

- Dashboard: http://localhost:8080
- Swagger UI: http://localhost:8080/swagger-ui.html
- Health: http://localhost:8080/actuator/health

### Or run everything with Docker

Needs Docker. Starts PostgreSQL 16 and the API together; the database is not exposed outside Docker.

```bash
cp .env.example .env            # then put your own DB_PASSWORD and VOLTWATCH_API_KEY in .env
docker compose up --build -d    # first build takes a few minutes
cd simulator && python sim.py   # same simulator, same port 8080
docker compose down             # stop (add -v to also delete the database volume)
```

### Demo a fault

```bash
python sim.py --fault overheat Battery-03   # THRESHOLD alert, device turns WARNING
python sim.py --fault spike Inverter-01     # RATE_OF_CHANGE alert
python sim.py --fault silent Node-07        # OFFLINE alert after ~60 s
python sim.py --fault bad Node-05           # API answers 400 for invalid data
```

### Run the tests

```bash
cd api
./mvnw test
```

41 tests: unit tests for each alert rule and the device status logic, API tests that run the
whole stack (HTTP -> controller -> service -> H2 with the real Flyway schema, including board health
and its two alerts), and 3 integration
tests that start a real PostgreSQL 16 in Docker with Testcontainers (migration, reading query,
overheat -> exactly one alert). The Testcontainers tests are skipped if Docker is not running.

GitHub Actions (`.github/workflows/ci.yml`) runs `./mvnw verify` (all tests, including
Testcontainers) on every push and pull request.

## API (base path `/api/v1`)

| Method | Path | Purpose | Success | Errors |
| --- | --- | --- | --- | --- |
| POST | /devices | Register a device (needs API key) | 201 | 400 invalid, 401 key, 409 duplicate name |
| GET | /devices | List devices with status | 200 | |
| GET | /devices/{id}/readings?limit=100 | Recent readings (limit 1-500) | 200 | 400, 404 |
| POST | /readings | Ingest one reading (needs API key) | 201 | 400 invalid, 401 key, 404 device |
| POST | /health | Board health report, keeps only the latest per device (needs API key) | 204 | 400 invalid, 401 key, 404 device |
| GET | /alerts?status=OPEN | List alerts (status optional) | 200 | 400 bad status |
| PATCH | /alerts/{id}/acknowledge | Acknowledge an alert | 200 | 404, 409 already acknowledged |

Errors always have one shape: `{ "status": 400, "error": "VALIDATION_FAILED", "details": ["tempC must be less than or equal to 150"] }`

## Alert rules

| Rule | Fires when |
| --- | --- |
| THRESHOLD | temp > max_temp_c, or voltage outside min_voltage..max_voltage (a value exactly at the limit is OK) |
| RATE_OF_CHANGE | temp rises more than 10 °C between two consecutive readings that are at most 5 s apart |
| OFFLINE | no reading for 60 s (checked every 30 s); a device that never reported is counted from registration |
| SENSOR_FAULT | a health report says the INA219 or DS18B20 stopped answering (only on the change, so an acknowledged alert is not re-opened every 10 s) |
| BROWNOUT | the first health report after a reboot says the reset reason was BROWNOUT |

Each rule is one class implementing `AlertRule` (Strategy pattern). Spring injects all of them into
`AlertEngine`, so a new rule is one new class.

## Design decisions

- **One open alert per device and rule.** `AlertEngine` checks before saving, and the database enforces
  it too with `UNIQUE (device_id, rule, open_marker)`: `open_marker` is TRUE while open and NULL after
  acknowledge, and NULLs never clash in a unique constraint (works on both H2 and PostgreSQL).
- **Readings for one device are processed one at a time.** `ReadingService` loads the device with
  `SELECT ... FOR UPDATE`, so two readings arriving together can't both create an alert or race on
  `last_seen_at`.
- **Device status is computed, not stored.** OFFLINE if silent for 60 s, otherwise WARNING if it has an
  open alert, otherwise OK. A stored status column would go stale.
- **Out-of-order readings** never move `last_seen_at` backwards and never trigger RATE_OF_CHANGE.
- **Input checks:** temp -40..150 °C, voltage 0..1000 V, current ±500 A, `recordedAt` at most 60 s in
  the future, and `minVoltage < maxVoltage` on registration.
- **API key only on device-facing writes** (`POST /devices`, `POST /readings`). Acknowledge is open,
  because the dashboard runs in the browser and a key in its JavaScript would be public anyway.
  Proper operator login is out of scope for v1.
- **Package by feature** (`device`, `reading`, `alert`, `common`) with controller -> service -> repository
  inside each.

## Configuration

| Setting | Default | Notes |
| --- | --- | --- |
| `VOLTWATCH_API_KEY` | `dev-key-change-me` | Change it for anything beyond local use |
| Database | H2 file in `api/data/` | Delete the folder to start fresh |

### Using PostgreSQL instead of H2

The Flyway migration is written to run on both. With PostgreSQL 16 running and a `voltwatch` database
created:

```bash
DB_PASSWORD=yourpassword ./mvnw spring-boot:run -Dspring-boot.run.profiles=postgres
```

Windows PowerShell:

```powershell
$env:DB_PASSWORD="yourpassword"
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=postgres"
```

`DB_URL` and `DB_USER` can be overridden the same way. One-time database setup (as the `postgres` admin):

```sql
CREATE ROLE voltwatch LOGIN PASSWORD 'yourpassword';
CREATE DATABASE voltwatch OWNER voltwatch;
```

Flyway creates the tables on the first start.

## Known limits (v1)

- Alerts don't auto-close when a reading is normal again; an operator acknowledges them.
- Readings are kept forever (~430k rows/day at 5 readings/s); a retention job would be the next step.
- Locally it is plain HTTP; the AWS server runs behind HTTPS (Caddy), and the ESP32 checks the certificate.
- Acknowledging an alert needs no key: the dashboard runs in the browser, so a key there would be public.
  Anyone who can open the dashboard can acknowledge alerts. A login is the fix (out of scope for v1).
- A newly registered device shows OK for up to 60 s before its first reading (then OFFLINE if nothing arrives).
- `GET /alerts` returns every alert (no paging yet).

## Next steps

Live on AWS EC2 behind HTTPS: see [docs/DEPLOY_EC2.md](docs/DEPLOY_EC2.md).

## Project layout

```
api/
  src/main/java/com/voltwatch/
    device/    DeviceController, DeviceService, DeviceRepository, Device, DeviceStatus
    reading/   ReadingController, ReadingService, ReadingRepository, Reading
    alert/     AlertEngine, AlertRule, ThresholdRule, RateOfChangeRule, OfflineMonitor, AlertService
    common/    ApiKeyFilter, GlobalExceptionHandler, ApiException, ErrorResponse
  src/main/resources/
    application.yml, db/migration/V1__init.sql, static/ (dashboard)
  src/test/java/...
  Dockerfile
firmware/    voltwatch-node/ (ESP32 sketch), README.md (wiring + setup)
design/      styleguide.html, screenshots/, history/   (UI design reference)
docs/        requirements.md, lld.md (with diagrams), BUILD_LOG.md, DEPLOY_EC2.md
simulator/   sim.py, devices.json, requirements.txt   (test tool: fault injection)
docker-compose.yml, .env.example, .github/workflows/ci.yml
```
