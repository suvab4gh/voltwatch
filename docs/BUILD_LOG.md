# VoltWatch build log

A running diary of how VoltWatch was built: what was done, why, and what comes next.
Written so that someone who has never built a backend can follow it.

---

## Step 0 – The idea (from the white paper)

**What:** Many machines (batteries, solar inverters, small sensors) send numbers like voltage and
temperature. We want a program that collects those numbers, notices when something is wrong
(too hot, voltage too low, a device gone silent), and shows everything on a web page.

**Why this project:** it shows the classic "three-tier" design used in real companies:
a web page (front), a server with the rules (middle) and a database (back).

---

## Step 1 – Review of the white paper (before writing code)

**What we found and fixed in the design:**

| Problem in the first design | Why it matters | Fix we chose |
| --- | --- | --- |
| The API key would sit inside the dashboard's JavaScript | Anyone can open the browser's developer tools and read it | Only the device-facing "write" endpoints need the key; acknowledging an alert does not |
| "Check, then save" for duplicate alerts | Two readings at the same moment could both create an alert | Lock the device row while a reading is processed, plus a database rule that allows only one open alert per device and rule |
| A stored `status` column (OK / WARNING / OFFLINE) | Nobody updated it, so it would show wrong values | Work out the status every time from "last seen" time and open alerts |
| Rate-of-change rule ignored time | A normal warm-up over an hour looked like a sudden jump | Only compare readings at most 5 seconds apart |
| A device that never reported was never flagged | A dead device would look fine forever | Count from the time it was registered |
| A late reading could move "last seen" backwards | Dashboard would show wrong times | Only move "last seen" forwards |

---

## Step 2 – First working version (runs on a laptop with only Java + Python)

**What was built:**
- `api/` – the Spring Boot server (Java). Folders by feature: `device`, `reading`, `alert`, `common`.
  Inside each: *controller* (talks HTTP), *service* (the rules), *repository* (talks to the database).
- `api/src/main/resources/db/migration/V1__init.sql` – creates the 3 tables (Flyway runs it on start).
- `api/src/main/resources/static/` – the dashboard (plain HTML, CSS, JavaScript + Chart.js).
- `simulator/sim.py` – pretends to be 10 devices and can fake faults (`--fault overheat Battery-03`).
- 30 automated tests.

**Why H2 instead of PostgreSQL for now:** PostgreSQL was not installed. H2 is a small database
that lives inside the Java program, and in "PostgreSQL mode" it understands the same SQL, so the
same table script will work on real PostgreSQL later.

**Why the Maven wrapper (`mvnw`):** anyone can build the project without installing Maven;
the wrapper downloads the right version by itself.

**Proof it works:** with `--fault overheat Battery-03` the battery got hotter and hotter (82 °C)
but exactly **one** alert was created, and the device showed WARNING.

---

## Step 3 – Dashboard upgrade

Added a fleet summary (how many devices are OK / WARNING / OFFLINE), and a device detail panel:
gauges, min / average / max of the last 100 readings, device info, the alert history of that
device and a chart with the safe limits drawn as dashed lines.

---

## Step 4 – Real PostgreSQL 16

**What:** VoltWatch now also runs on PostgreSQL 16, the database named in the white paper.
Start it with the `postgres` profile:
`.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=postgres"`.

**How it was installed:** the laptop's C: drive was almost full (0.3 GB free), so we used the
"portable" zip version of PostgreSQL and put everything on D: — the program, the data and the log.
No installer, no Windows service, no admin rights needed. Maven's download cache was also moved
from C: to D: (`D:\DevCache\m2`) to free space.

**Why not Docker yet:** Docker needs several GB and parts of it always land on C:. It comes back
later for `docker compose up` and Testcontainers, once C: has space.

**Proof it works:** on PostgreSQL, Flyway created the tables by itself, the simulator stored
180 readings, and the overheat test still made exactly **one** alert. This also proved that the
"one open alert" database rule (the `open_marker` trick) works on real PostgreSQL, not only on H2.

**Interesting problem we hit:** `pg_ctl start` never returned when run from a script. The
database server it starts keeps the script's output window "open", so the script waits forever.
Fix: start it as a separate hidden process and then wait until `pg_isready` says it accepts
connections.

---

## Step 5 – Design documents and diagrams

**What:** three documents the white paper asked for, so a reader (or interviewer) can understand
the system without reading the code first:
- `docs/requirements.md` – what the system must do (user stories), how well (speed, tests), every
  input check, and a table that links every edge case to the test that proves it.
- `docs/lld.md` – "low-level design": every class and its job, the path of one reading through
  the code in 13 steps, every table and index, and the reason behind each design decision.
- Diagrams (architecture, database tables, "reading to alert" sequence) written in Mermaid
  inside `docs/lld.md`, so GitHub draws them and they change together with the text.

**Why:** companies expect requirements and a design document before code. Diagrams are also the
fastest way to explain the project in an interview: draw the architecture, then walk one reading
through it.

**What the review found:** a few honest limits, now written down in `lld.md` — while a
temperature alert is open, a second (voltage) fault on the same device does not open another
THRESHOLD alert; an OFFLINE alert stays open after the device comes back; `GET /alerts` has no
paging yet.

---

## Step 6 – Dashboard usability and accessibility check

**What:** the dashboard was checked with an automatic accessibility audit (Lighthouse: 100/100)
and by hand, with a keyboard and at phone width. Problems the automatic audit could not see:

| Problem | Fix |
| --- | --- |
| Every 5 s refresh rebuilt the buttons, so keyboard focus jumped back to the top | The page remembers which button had focus and puts it back after each refresh |
| On a phone the page scrolled sideways (alerts table too wide) | Tables scroll inside their own box; the page stays phone-width |
| When the server was down, only small grey text said so, and old numbers still looked live | A clear red banner appears, saying the data may be out of date |
| An over-heated device showed "-31 °C headroom" | It now says "OVER by 31 °C" |
| Empty screen before the first data arrives | "Loading devices…" / "No devices yet" messages |
| Chart colours were typed into the JavaScript | They come from the same CSS colour variables as the rest of the page |

**Why it matters:** an operations dashboard is used for hours; if keyboard users lose their
place every 5 seconds, it is unusable for them. Accessibility is also part of the job description
of most frontend work.

## Step 7 – Docker, Testcontainers and the CI file

**What:** Installed Docker Desktop with its program in `D:\Docker\Program` and its virtual disk in
`D:\Docker\wsl`, so the full C: drive is not touched more than needed. Then added:

- `api/Dockerfile` – two stages. Stage 1 uses a full JDK to build the jar; stage 2 copies only the
  jar into a smaller Java runtime image and runs it as a normal (non-root) user.
- `docker-compose.yml` – starts two containers: `db` (PostgreSQL 16) and `api`. The api waits until
  the database says it is healthy. The database has no port open to the outside world.
- `.env.example` – shows which secrets are needed. The real `.env` is never committed.
- `PostgresIntegrationTest` – 3 tests that start a throw-away PostgreSQL in Docker (Testcontainers),
  run the real Flyway migration, and check the reading query and "overheat -> exactly one alert".
- `.github/workflows/ci.yml` – when the code is on GitHub, every push runs all tests.
  (A second job that published the Docker image to GitHub Container Registry was removed later:
  the server builds its own image, so nothing used it.)
- `.gitattributes` – keeps `mvnw` with Linux line endings, otherwise it breaks inside Linux containers.

**Why:** H2 in "PostgreSQL mode" is close to PostgreSQL but not the same (row locks, how NULL works in
unique constraints). Testing on the real database removes that doubt. Docker makes "it works on my
machine" become "it works on every machine": one command, same versions everywhere.

**Problem we hit:** Testcontainers 1.21.3 (the version Spring Boot picks) could not talk to the new
Docker Engine 29 – it asked using an old API version and Docker answered "400 Bad Request". The tests
were silently *skipped*, not failed. Fix: one line in `pom.xml` raising it to 1.21.4.
Lesson: a skipped test is not a passed test – always read the test report.

**Result:** 33 tests pass (0 skipped). `docker compose up --build` started both containers; the
simulator sent 180 readings into the containerised PostgreSQL, and an overheat on Battery-03 raised
exactly one THRESHOLD alert (60.8 °C over 60.0 °C) while the other 9 devices stayed OK.

## Step 8 – Real devices instead of fake ones, and a modern dashboard

**What (real data):** Until now every device was fake, made up by `sim.py`. A monitoring product is
only worth something with real measurements, so we added firmware for a real sensor node:
an ESP32 with an INA219 (measures voltage and current) and a DS18B20 (measures temperature).
It sends a reading every 2 s over Wi-Fi to the same `POST /api/v1/readings` endpoint.
Code and wiring are in `firmware/`. The ESP32 gets the correct time from the internet (NTP), so the
API did not need to change at all – that is the benefit of a clean API contract.
If a sensor is unplugged, the node skips that reading instead of sending a wrong value like −127 °C.

`sim.py` stays, but only as a **test tool**: you cannot safely overheat a real battery just to check
that the alert works, so faults are injected with the simulator (or by warming the probe in your hand).

**What (UI):** The dashboard got a proper design system: named colour/spacing tokens, dark and light
themes (follows the OS, with a toggle that is remembered), status shown with an icon *and* a word
(never colour alone), "Last seen 4 s ago" on every device (important for real hardware that can go
offline), and clearer empty, offline and "server unreachable" states. Still plain HTML/CSS/JS – no
React – so there is no second technology stack to learn and explain.

**Why not React?** It would look more "modern" on a CV, but it adds a Node build, a second deploy and
a lot to defend in an interview. The user's problem was the look and the layout, not the technology.

**Result:** Lighthouse accessibility still 100, works at phone width (375 px) and desktop, all 33
tests pass.

## Step 9 – A dashboard that looks like electronics software

**What:** The Step 8 design was clean but generic – it could have been any admin panel. So the page
was redesigned to look like the tools an electronics engineer already knows:

- The page is a **schematic sheet**: dot grid, zone markers on the border, and a title block in the
  corner, like a KiCad drawing.
- The selected device is drawn as a **live circuit**: battery, the INA219 shunt resistor, the load,
  ground, and the DS18B20 next to the cell. Values sit on the wires like LTspice probe labels
  (`V(bat)=12.51V`, `I(R_shunt)=1.53A`). Moving dashes show current flowing – faster for more
  current, reversed for negative current, frozen and grey when the device is offline.
- The chart is an **oscilloscope screen**: 10 × 8 divisions, CH1 voltage yellow, CH2 current cyan,
  CH3 temperature magenta, a scale per channel (V/div), and the limits as dashed cursor lines.
- The numbers look like a **bench multimeter** (DC V, DC A, TEMP) and say OVER or HOLD in words.
- Devices are listed like a parts list with designators U1, U2, U3…
- Fonts: IBM Plex Mono and IBM Plex Sans Condensed, stored inside the project (`static/fonts`,
  132 KB, SIL Open Font License) so the page needs no internet for fonts.

The `design/` folder is the design reference, like a Figma file: `styleguide.html` shows colours,
fonts, components, symbols and animations; `frames/` has the schematics as SVG (Figma can import
them); `screenshots/` shows the final look; `history/` keeps the older versions.

**Why:** People understand a dashboard faster when it uses pictures they already know. An EC
engineer reads a schematic and a scope screen instantly – a generic card does not say *what* is
being measured or *where* in the circuit.

**Result:** Lighthouse accessibility 100, works at 375 px and desktop, all 33 tests pass.

## Step 10 – Senior review: looking for what breaks

Instead of adding features, we tried to break what we have.

**Security hole found and fixed.** The API key check compared the *raw* URL with `/api/v1/devices`.
But Spring ignores anything after a `;` in a URL when it chooses the controller. So
`POST /api/v1/devices;x=1` *without any key* created a device. We proved it against a running
server, wrote a test that failed first (`pathTricksCannotSkipTheApiKey`), then fixed the filter to
use the same cleaned-up path Spring uses. Now all tricks (`;x=1`, `%64evices`, `;jsessionid=1`) get 401.
Lesson: a security check must look at the request *exactly the way the framework sees it*.

**Things that would have broken later:**
- **CI:** files committed from Windows lose the "executable" flag, so `./mvnw` would fail on GitHub
  with "Permission denied". The workflow now runs `chmod +x mvnw` first.
- **Docker Compose:** if `.env` forgot `VOLTWATCH_API_KEY`, the server silently used the public
  default key. Now compose refuses to start without it (same as `DB_PASSWORD`).
- **No internet in the lab:** the chart library came from a CDN, so on a lab Wi-Fi without internet
  the oscilloscope would be empty. Chart.js (MIT licence) is now stored in `static/vendor/`;
  the page loads nothing from outside.
- **A brand-new ESP32 with no readings yet** showed `V(bat)=–V`, which looks like a negative
  voltage. It now says `V(bat)=no data`.
- The browser asked for a `favicon.ico` that did not exist (a 404 on every page load). Fixed.

**Known limits we kept on purpose** (listed in the README): acknowledging an alert needs no key,
plain HTTP, no paging on `GET /alerts`.

**Result:** 34 tests pass. Re-checked on the rebuilt Docker image: every bypass attempt answers 401,
no console errors, no external requests. The test data volume was deleted afterwards.

## Step 11 – Online on AWS, with HTTPS

**What:** VoltWatch now runs on one small AWS server (t4g.micro, Ubuntu 24.04, Sydney) at
`https://54-66-146-199.sslip.io`. Steps are in `docs/DEPLOY_EC2.md`.

- **Why not Vercel:** Vercel runs short functions and static pages. VoltWatch needs a Java program
  that is always on (the offline check runs every 30 s), a PostgreSQL database, and a fixed address
  for the ESP32. A normal server does all three.
- **Why Sydney and not Mumbai:** the AWS free-plan account only allows the region its project was
  created in. Mumbai was refused by an AWS policy we cannot change. 2 s between readings makes the
  extra distance unimportant.
- **HTTPS with Caddy:** a third container in `docker-compose.prod.yml`. It gets a free Let's Encrypt
  certificate for the `sslip.io` name (a free DNS name made from the IP) and renews it by itself.
  Port 80 redirects to HTTPS; ports 8080 and 5432 are closed to the internet.
- **ESP32 over HTTPS:** without it, the API key would cross the internet in plain text. The firmware
  now checks the server certificate against the Let's Encrypt root in `root_ca.h` when `API_URL`
  starts with `https://`, and still allows plain `http://` for a laptop on the same Wi-Fi.
- **Small server tricks:** 2 GB swap and a 320 MB Java heap so Java, PostgreSQL and the build fit
  in 1 GB of RAM; an Elastic IP so the address (and the certificate) survive a restart.

**Checked:** `/actuator/health` says UP over HTTPS, the dashboard loads, `http://` redirects to
`https://`, a POST without the key gets 401, port 8080 does not answer from outside, and the served
certificate chain verifies against the root stored in the firmware.

## Step 12 – A health page for the board itself

**What:** VoltWatch is now mainly a wireless health page for one Wi-Fi board. The INA219 sits in the
board's own USB 5 V supply, so the page shows how much power the board takes and whether the supply
sags. Design and the options we compared are in `docs/board-health-design.md`.

- **Health report every 10 s** (`POST /api/v1/health`): chip model, MAC, Wi-Fi signal, uptime, free
  memory, why the board last reset, whether the INA219 and DS18B20 answer, failed sends. Only the
  latest report per board is kept (table `board_health`, migration `V2`), because the readings table
  already keeps the history of the measurements.
- **The firmware no longer stops** when a sensor is missing. Before, a loose SDA wire made the board
  hang in `setup()`, so the page only ever said "offline". Now it keeps reporting and the page names
  the broken sensor.
- **Two new alerts:** `SENSOR_FAULT` (a sensor stopped answering) and `BROWNOUT` (the chip reset
  because the supply dropped). Both are raised only when something changes; otherwise an
  acknowledged alert would come back 10 s later.
- **Dashboard:** a Board health panel, and a "supply drop" row (Vmax − Vmin of the last 100 readings).
- Firmware compiled with `arduino-cli` for ESP32 DevKit, XIAO ESP32-C3 and -S3, and bare-board mode.

**Why:** "offline" is not a useful answer when a board is powered but a sensor wire came loose. A
brownout reset is also invisible without the reset reason: the board just looks like it restarted.

**Result:** 41 tests pass (7 new). Checked in the browser with a test device in an in-memory
database (gone when the server stopped).

---

## What is still missing (from the white paper)

1. ~~Real PostgreSQL 16~~ (done in Step 4)
2. ~~Testcontainers tests~~ (done in Step 7)
3. ~~Docker: `docker compose up` starts everything with one command~~ (done in Step 7)
4. ~~GitHub Actions~~ (runs on every push since the code went to GitHub)
5. ~~Documents: requirements, low-level design, diagrams~~ (done in Step 5)
6. Measuring speed (p95 latency) so the CV number is real
7. ~~Deployment on AWS EC2~~ (done in Step 11)
