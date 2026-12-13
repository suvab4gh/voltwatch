// VoltWatch sensor node: ESP32 + INA219 (voltage/current) + DS18B20 (temperature).
// Reads the sensors every 2 s and POSTs one reading to the VoltWatch API over Wi-Fi.
// Every 10 s it also POSTs a health report: chip, Wi-Fi signal, uptime, free memory,
// why it last reset (brownout!) and whether each sensor still answers.
//
// Libraries (Arduino Library Manager): "Adafruit INA219", "OneWire", "DallasTemperature".
// Board: "ESP32 Dev Module" or "XIAO_ESP32C3" / "XIAO_ESP32S3" (esp32 core by Espressif).
// Copy secrets.example.h to secrets.h and fill in your Wi-Fi, API URL, key and device id.

#include <WiFi.h>
#include <HTTPClient.h>
#include <WiFiClientSecure.h>
#include <Wire.h>
#include <Adafruit_INA219.h>
#include <OneWire.h>
#include <DallasTemperature.h>
#include <time.h>
#include <esp_system.h>     // esp_reset_reason()
#include "secrets.h"
#include "root_ca.h"

// DS18B20 data pin (4.7k pull-up to 3.3 V). INA219 uses the board's default I2C pins.
#if defined(ARDUINO_XIAO_ESP32C3) || defined(ARDUINO_XIAO_ESP32S3) || defined(ARDUINO_XIAO_ESP32C6)
const int ONE_WIRE_PIN = D2;                // Seeed XIAO: pad D2 (SDA = D4, SCL = D5)
#else
const int ONE_WIRE_PIN = 4;                 // ESP32 DevKit: GPIO4 (SDA = 21, SCL = 22)
#endif
const unsigned long SEND_EVERY_MS = 2000;   // same rate as the white paper: 1 reading / 2 s
const unsigned long HEALTH_EVERY_MS = 10000;
// BARE_BOARD (set in secrets.h): no sensors yet. Voltage = ADC on this pin (jumper to 3V3 or GND),
// temperature = the ESP32's own chip sensor, current = 0. Still real measurements, no fake data.
const int BARE_VOLT_PIN = 1;                // GPIO1 is on ADC1, which keeps working while Wi-Fi is on

Adafruit_INA219 ina219;
OneWire oneWire(ONE_WIRE_PIN);
DallasTemperature tempSensor(&oneWire);

unsigned long lastSend = 0;
unsigned long lastHealth = 0;
unsigned long sendFailures = 0;   // readings that did not get a 201 since boot
bool inaReady = false;            // ina219.begin() has configured the chip
bool ina219Ok = false;            // answered on I2C in the last check
bool ds18b20Ok = false;           // gave a real temperature in the last check

void connectWifi() {
  if (WiFi.status() == WL_CONNECTED) return;
  Serial.print("Connecting to Wi-Fi");
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  unsigned long start = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - start < 15000) {
    delay(500);
    Serial.print(".");
  }
  Serial.println(WiFi.status() == WL_CONNECTED ? " ok, IP " + WiFi.localIP().toString() : " failed, will retry");
}

// The API needs a real timestamp, so we sync the clock with NTP once at boot
bool syncClock() {
  configTime(0, 0, "pool.ntp.org", "time.google.com");  // UTC
  struct tm now;
  for (int i = 0; i < 20; i++) {
    if (getLocalTime(&now, 500) && now.tm_year > (2024 - 1900)) return true;
  }
  return false;
}

// ISO-8601 UTC, e.g. 2026-12-13T10:15:30Z
String isoTimestamp() {
  time_t t = time(nullptr);
  struct tm utc;
  gmtime_r(&t, &utc);
  char buf[25];
  strftime(buf, sizeof(buf), "%Y-%m-%dT%H:%M:%SZ", &utc);
  return String(buf);
}

// Is the INA219 still answering on I2C? Re-configures it when it comes back (loose wire fixed).
void checkIna219() {
  Wire.beginTransmission(INA219_ADDRESS);   // 0x40, defined by the Adafruit library
  ina219Ok = (Wire.endTransmission() == 0);
  if (!ina219Ok) inaReady = false;
  else if (!inaReady) inaReady = ina219.begin();
}

const char* resetReasonName() {
  switch (esp_reset_reason()) {
    case ESP_RST_POWERON:   return "POWERON";
    case ESP_RST_BROWNOUT:  return "BROWNOUT";
    case ESP_RST_PANIC:     return "PANIC";
    case ESP_RST_INT_WDT:
    case ESP_RST_TASK_WDT:
    case ESP_RST_WDT:       return "WATCHDOG";
    case ESP_RST_SW:        return "SOFTWARE";
    case ESP_RST_EXT:       return "EXTERNAL";
    case ESP_RST_DEEPSLEEP: return "DEEPSLEEP";
    default:                return "OTHER";
  }
}

// POST JSON to API_URL + path, over HTTPS when API_URL starts with https://. Returns the HTTP status.
int postJson(const char* path, const String& body) {
  static WiFiClientSecure tls;   // only used when API_URL starts with https://
  tls.setCACert(ROOT_CA);        // checking the certificate needs the right time, which syncClock() set
  String url = String(API_URL) + path;

  HTTPClient http;
  http.setTimeout(5000);         // the HTTPS handshake to a server abroad takes about a second
  if (url.startsWith("https://")) http.begin(tls, url);
  else http.begin(url);          // plain http, for testing against a laptop on the same Wi-Fi
  http.addHeader("Content-Type", "application/json");
  http.addHeader("X-API-KEY", API_KEY);
  int status = http.POST(body);
  Serial.printf("%s %s -> %d\n", path, body.c_str(), status);
  if (status >= 400) Serial.println(http.getString());  // the API explains 400/401/404 in the body
  http.end();
  return status;
}

void sendHealth() {
#ifdef BARE_BOARD
  const char* ina = "null";      // not fitted: never reported as a fault
  const char* ds = "null";
#else
  const char* ina = ina219Ok ? "true" : "false";
  const char* ds = ds18b20Ok ? "true" : "false";
#endif
  String body = "{\"deviceId\":" + String(DEVICE_ID) +
                ",\"chipModel\":\"" + String(ESP.getChipModel()) + "\"" +
                ",\"chipRevision\":" + String(ESP.getChipRevision()) +
                ",\"mac\":\"" + WiFi.macAddress() + "\"" +
                ",\"rssi\":" + String(WiFi.RSSI()) +
                ",\"uptimeS\":" + String(millis() / 1000) +
                ",\"freeHeap\":" + String(ESP.getFreeHeap()) +
                ",\"resetReason\":\"" + resetReasonName() + "\"" +
                ",\"ina219Ok\":" + ina +
                ",\"ds18b20Ok\":" + ds +
                ",\"sendFailures\":" + String(sendFailures) + "}";
  postJson("/health", body);
}

void setup() {
  Serial.begin(115200);
  delay(200);

#ifndef BARE_BOARD
  // A missing sensor no longer stops the board: the health report tells the dashboard instead
  Wire.begin();
  checkIna219();
  if (!ina219Ok) Serial.println("INA219 not found - check SDA / SCL wiring (see firmware/README.md)");
  tempSensor.begin();
#endif

  connectWifi();
  while (!syncClock()) {
    Serial.println("NTP time sync failed, retrying...");
    connectWifi();
  }
  Serial.println("Clock synced: " + isoTimestamp());
}

void loop() {
  if (millis() - lastSend < SEND_EVERY_MS) return;
  lastSend = millis();

  connectWifi();
  if (WiFi.status() != WL_CONNECTED) return;

  // Sensor checks first, so a health report always has fresh sensor flags
#ifndef BARE_BOARD
  checkIna219();
  tempSensor.requestTemperatures();
  float tempC = tempSensor.getTempCByIndex(0);
  ds18b20Ok = (tempC != DEVICE_DISCONNECTED_C);
#endif

  if (lastHealth == 0 || millis() - lastHealth >= HEALTH_EVERY_MS) {
    lastHealth = millis();
    sendHealth();
  }

#ifdef BARE_BOARD
  float voltage = analogReadMilliVolts(BARE_VOLT_PIN) / 1000.0;
  float currentA = 0.0;
  float tempC = temperatureRead();
#else
  // A reading needs V, I and °C. If a sensor is missing, skip the reading; the health report
  // (every 10 s) tells the dashboard which one, instead of sending a fake -127 °C or 0 V.
  if (!ina219Ok || !inaReady) {
    Serial.println("INA219 not answering, reading skipped");
    return;
  }
  if (!ds18b20Ok) {
    // A missing sensor is a wiring problem, not a real -127 °C; skip instead of sending it
    Serial.println("DS18B20 not responding, reading skipped");
    return;
  }
  // Load voltage = bus voltage + drop across the shunt
  float voltage = ina219.getBusVoltage_V() + ina219.getShuntVoltage_mV() / 1000.0;
  float currentA = ina219.getCurrent_mA() / 1000.0;
#endif

  String body = "{\"deviceId\":" + String(DEVICE_ID) +
                ",\"voltage\":" + String(voltage, 3) +
                ",\"currentA\":" + String(currentA, 3) +
                ",\"tempC\":" + String(tempC, 2) +
                ",\"recordedAt\":\"" + isoTimestamp() + "\"}";

  if (postJson("/readings", body) != 201) sendFailures++;
}
