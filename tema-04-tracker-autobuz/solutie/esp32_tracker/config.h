// Setările tracker-ului de autobuz și numele topic-urilor MQTT.
//
// Brokerul este partajat de toți studenții. STUDENT trebuie să fie identic cu
// Config.STUDENT din aplicația Java (fără spații sau diacritice).

#pragma once

#include <Arduino.h>

// Rețeaua Wi-Fi. ESP32-C3 merge doar pe 2.4 GHz. "iot-demo" este rețeaua din
// laborator; acasă puneți aici rețeaua voastră sau hotspot-ul telefonului.
// ATENȚIE: înainte de commit, puneți la loc valorile de mai jos (NU parola de acasă).
const char* const WIFI_SSID = "iot-demo";
const char* const WIFI_PASSWORD = "demo123!";

const char* const BROKER_URI = "mqtt://control.aut.utcluj.ro:11188";

// serverul de la care placa ia ora exactă (SNTP), pentru timestamp-uri
const char* const NTP_SERVER = "pool.ntp.org";

const char* const STUDENT = "butcovan-amalia";

// ID-ul device-ului: "esp32-" + ultimele 6 cifre hexa ale adresei MAC.
// Se citește la pornire (connection.cpp) și se afișează pe Serial.
extern const char* const DEVICE_ID;

// Pinii plăcii ESP32-C3 Super Mini
const int BUTTON_PIN = 9;  // butonul BOOT: LOW cât timp este apăsat (INPUT_PULLUP)
const int LED_PIN = 8;     // LED-ul albastru de pe placă: aprins pe LOW

// Taskul LED este periodic: un "pas" de 100 ms; un model de clipire are 20 de pași (2 s)
const uint32_t LED_TICK_MS = 100;
// Taskul de status este periodic: o dată la 5 s
const uint32_t STATUS_PERIOD_MS = 5000;
// Dacă nu sosește niciun mesaj TRACK un timp, placa trece singură pe NONE
// (aplicația Java trimite TRACK la fiecare 5 s)
const uint32_t DATA_TIMEOUT_MS = 30000;
// Intervalul minim între două apăsări luate în seamă (anti-zgomot al butonului)
const uint32_t BUTTON_MIN_INTERARRIVAL_MS = 300;

// Scrie în buf topic-ul "ssatr/<STUDENT>/devices/<DEVICE_ID>/<kind>". kind este:
//   "commands"  Java -> placă:  TRACK;<NIVEL>;<metri>;<secunde>   sau   RESET
//   "button"    placă -> Java:  "deviceId;timestamp;BOARDED"
//   "status"    placă -> Java:  "deviceId;timestamp;NIVEL;metri;secunde;urcat(0/1)"
inline void make_topic(char* buf, size_t size, const char* kind) {
    snprintf(buf, size, "ssatr/%s/devices/%s/%s", STUDENT, DEVICE_ID, kind);
}