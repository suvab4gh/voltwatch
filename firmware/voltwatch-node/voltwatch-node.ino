// VoltWatch sensor node: ESP32 + INA219 (voltage/current) + DS18B20 (temperature).
// Reads the sensors every 2 s and POSTs one reading to the VoltWatch API over Wi-Fi.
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
#include "secrets.h"
#include "root_ca.h"

// DS18B20 data pin (4.7k pull-up to 3.3 V). INA219 uses the board's default I2C pins.
#if defined(ARDUINO_XIAO_ESP32C3) || defined(ARDUINO_XIAO_ESP32S3) || defined(ARDUINO_XIAO_ESP32C6)
const int ONE_WIRE_PIN = D2;                // Seeed XIAO: pad D2 (SDA = D4, SCL = D5)
#else
const int ONE_WIRE_PIN = 4;                 // ESP32 DevKit: GPIO4 (SDA = 21, SCL = 22)
#endif
const unsigned long SEND_EVERY_MS = 2000;   // same rate as the white paper: 1 reading / 2 s
// BARE_BOARD (set in secrets.h): no sensors yet. Voltage = ADC on this pin (jumper to 3V3 or GND),
// temperature = the ESP32's own chip sensor, current = 0. Still real measurements, no fake data.
const int BARE_VOLT_PIN = 1;                // GPIO1 is on ADC1, which keeps working while Wi-Fi is on

Adafruit_INA219 ina219;
OneWire oneWire(ONE_WIRE_PIN);
DallasTemperature tempSensor(&oneWire);

unsigned long lastSend = 0;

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

void setup() {
  Serial.begin(115200);
  delay(200);

#ifndef BARE_BOARD
  if (!ina219.begin()) {
    // Without the INA219 every reading would be wrong, so stop here instead of sending junk
    Serial.println("INA219 not found - check SDA / SCL wiring (see firmware/README.md)");
    while (true) delay(1000);
  }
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

#ifdef BARE_BOARD
  float voltage = analogReadMilliVolts(BARE_VOLT_PIN) / 1000.0;
  float currentA = 0.0;
  float tempC = temperatureRead();
#else
  // Load voltage = bus voltage + drop across the shunt
  float voltage = ina219.getBusVoltage_V() + ina219.getShuntVoltage_mV() / 1000.0;
  float currentA = ina219.getCurrent_mA() / 1000.0;

  tempSensor.requestTemperatures();
  float tempC = tempSensor.getTempCByIndex(0);
  if (tempC == DEVICE_DISCONNECTED_C) {
    // A missing sensor is a wiring problem, not a real -127 °C; skip instead of sending it
    Serial.println("DS18B20 not responding, reading skipped");
    return;
  }
#endif

  String body = "{\"deviceId\":" + String(DEVICE_ID) +
                ",\"voltage\":" + String(voltage, 3) +
                ",\"currentA\":" + String(currentA, 3) +
                ",\"tempC\":" + String(tempC, 2) +
                ",\"recordedAt\":\"" + isoTimestamp() + "\"}";

  static WiFiClientSecure tls;   // only used when API_URL starts with https://
  tls.setCACert(ROOT_CA);        // checking the certificate needs the right time, which syncClock() set
  String url = String(API_URL) + "/readings";

  HTTPClient http;
  http.setTimeout(5000);         // the HTTPS handshake to a server abroad takes about a second
  if (url.startsWith("https://")) http.begin(tls, url);
  else http.begin(url);          // plain http, for testing against a laptop on the same Wi-Fi
  http.addHeader("Content-Type", "application/json");
  http.addHeader("X-API-KEY", API_KEY);
  int status = http.POST(body);
  Serial.printf("%s -> %d\n", body.c_str(), status);
  if (status != 201) Serial.println(http.getString());  // the API explains 400/401/404 in the body
  http.end();
}
