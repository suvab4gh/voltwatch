// Copy this file to secrets.h (same folder) and fill in real values.
// secrets.h is git-ignored, so your Wi-Fi password and API key never reach GitHub.
#pragma once

#define WIFI_SSID     "your-wifi-name"
#define WIFI_PASSWORD "your-wifi-password"

// The server:  "https://54-66-146-199.sslip.io/api/v1"  (checked with the certificate in root_ca.h)
// Or, for testing, your laptop's LAN IP (run ipconfig), not localhost: localhost on the ESP32 is
// the ESP32 itself:  "http://192.168.1.10:8080/api/v1"
#define API_URL       "http://192.168.1.10:8080/api/v1"
#define API_KEY       "same value as VOLTWATCH_API_KEY on the server"

// id returned when you registered this device (POST /api/v1/devices)
#define DEVICE_ID     1

// Uncomment to run without the INA219 and DS18B20 (see BARE_BOARD in voltwatch-node.ino)
// #define BARE_BOARD
