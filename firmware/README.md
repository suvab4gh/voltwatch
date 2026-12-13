# VoltWatch sensor node (ESP32)

A real device for VoltWatch. It measures a battery (or solar panel) and sends one reading every 2 s:

- **INA219** – voltage (0–26 V) and current (±3.2 A with the default 0.1 Ω shunt)
- **DS18B20** – temperature, taped to the battery

## Parts

| Part | Notes |
|---|---|
| ESP32 dev board (ESP32-WROOM-32) | any board with Wi-Fi |
| INA219 module | I2C current/voltage sensor |
| DS18B20 (waterproof probe is easiest) | + one 4.7 kΩ resistor |
| The battery you want to monitor | e.g. 12 V lead-acid or a 3S Li-ion pack; must stay under 26 V |
| A load (bulb, motor, resistor) | so current actually flows |

## Wiring

```
ESP32 3V3    -> INA219 VCC, DS18B20 VDD (red)
ESP32 GND    -> INA219 GND, DS18B20 GND (black), battery minus
ESP32 GPIO21 -> INA219 SDA
ESP32 GPIO22 -> INA219 SCL
ESP32 GPIO4  -> DS18B20 DATA (yellow), plus 4.7 kΩ from DATA to 3V3

Battery plus -> INA219 VIN+
INA219 VIN-  -> load -> battery minus      (the INA219 sits in series on the high side)
```

The ESP32 is powered from USB; only the grounds are shared. Never connect the battery plus to an ESP32 pin.

### Which board?

| Board | Works as a node? | INA219 SDA / SCL | DS18B20 data |
|---|---|---|---|
| ESP32 DevKit (WROOM-32) | yes | GPIO21 / GPIO22 | GPIO4 |
| Seeed XIAO ESP32-C3 / S3 / C6 | yes | D4 / D5 | D2 |
| Seeed XIAO SAMD21 / RP2040 | no – no Wi-Fi | – | – |
| Arduino Uno / Nano | no – no Wi-Fi | – | – |

The sketch picks the right DS18B20 pin by itself from the board you select in the Arduino IDE.
Boards without Wi-Fi are still useful on the breadboard: try the INA219 with the library's
`getcurrent` example over USB serial first, so you know the wiring and the readings are right
before adding Wi-Fi.

### No sensors yet? Bare-board mode

Uncomment `#define BARE_BOARD` in `secrets.h`. The node then sends the ESP32's own chip temperature,
the voltage on GPIO1 (put a jumper wire from GPIO1 to 3V3 for about 3.3 V, or to GND for 0 V) and a current of 0.
Register the device with limits that match, e.g. `"minVoltage":1.0,"maxVoltage":3.6,"maxTempC":55`:
moving the jumper to GND then raises a low-voltage alert on the dashboard.
On an ESP32-S3 N16R8 compile with `arduino-cli compile --fqbn "esp32:esp32:esp32s3:FlashSize=16M,PSRAM=opi"`.

### First breadboard test (no battery needed)

Use a USB 5 V supply or a lab supply as the "battery" and a 220 Ω resistor as the load.
Expected: about 5 V and 23 mA (I = V / R), about 0.11 W in the resistor, so a normal ¼ W part is fine.
If the current shows negative, VIN+ and VIN- are swapped. Then swap in a 470 Ω resistor: the current
should roughly halve (about 11 mA). That proves the measurement chain before you connect anything bigger.

## Setup

1. Start VoltWatch on your laptop (`docker compose up -d` or `.\mvnw.cmd spring-boot:run`).
2. Allow the ESP32 to reach port 8080. In an **admin** PowerShell:
   `New-NetFirewallRule -DisplayName "VoltWatch 8080" -Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow -Profile Private`
   (your Wi-Fi must be set to a *Private* network in Windows).
3. Register the device once, e.g. in Swagger UI (`http://localhost:8080/swagger-ui.html`) with
   `POST /api/v1/devices` and header `X-API-KEY`:
   ```json
   {"name":"Lab-Battery-01","type":"BATTERY","minVoltage":11.8,"maxVoltage":14.4,"maxTempC":45}
   ```
   Set the limits for **your** battery (the example is a 12 V lead-acid). Note the `id` in the answer.
4. Copy `voltwatch-node/secrets.example.h` to `voltwatch-node/secrets.h` and fill in Wi-Fi, your laptop's
   IP (`ipconfig` -> IPv4 Address), the API key and the device id.
   To send to the cloud server instead, set `API_URL` to its `https://` address. The firmware then
   checks the server's certificate against `root_ca.h` (Let's Encrypt root) before it sends the key.
5. Arduino IDE: install the "esp32" board package (Espressif) and the libraries "Adafruit INA219",
   "OneWire", "DallasTemperature". Select **ESP32 Dev Module**, the right COM port, and upload.
6. Open Serial Monitor at 115200 baud. Each line shows the JSON sent and the HTTP status (`201` = stored).

## Troubleshooting

| Serial Monitor says | Meaning |
|---|---|
| `INA219 not found` | SDA/SCL swapped or no 3V3/GND to the module |
| `DS18B20 not responding` | missing 4.7 kΩ pull-up or wrong data pin |
| `-> -1` | can't reach the laptop: wrong IP, firewall, or ESP32 on a different network |
| `-> 401` | API key does not match `VOLTWATCH_API_KEY` |
| `-> 404` | `DEVICE_ID` was never registered |
| `-> 400` with "future" | clock not synced; check that the Wi-Fi has internet for NTP |

## Testing alerts safely

Do not heat a real battery to test the temperature alert. Warm the DS18B20 probe in your hand or in
a cup of warm water instead (set `maxTempC` to about 35 while testing), or use `simulator/sim.py`,
which exists only as a test tool for fault injection.
