// Tracker personal de autobuz pe ESP32-C3 Super Mini (tema 04).
//
// Aplicația Java calculează cât de aproape este autobuzul față de stația aleasă și
// trimite plăcii un mesaj  TRACK;<NIVEL>;<metri>;<secunde>  la fiecare 5 s.
// Placa arată nivelul prin LED și trimite înapoi confirmarea de la butonul BOOT.
//
// Taskuri FreeRTOS (prioritate mai mare = număr mai mare):
//   task_button  (4)  SPORADIC   deblocat de ISR-ul butonului BOOT; publică BOARDED
//   task_led     (3)  PERIODIC   100 ms; aprinde/stinge LED-ul după nivel
//   task_control (2)  APERIODIC  așteaptă comenzi în coadă; actualizează starea
//   task_status  (1)  PERIODIC   5 s; publică starea plăcii

#include "config.h"
#include "connection.h"

// ---------------------------------------------------------------- niveluri și LED

enum Level : uint8_t { LVL_NONE, LVL_FAR, LVL_SOON, LVL_LEAVE, LVL_AT_STOP, LVL_COUNT };

// identice cu enum-ul Level din aplicația Java
const char* const LEVEL_NAMES[LVL_COUNT] = {"NONE", "FAR", "SOON", "LEAVE", "AT_STOP"};

// Model de clipire: 20 de pași de 100 ms (2 s), '1' = LED aprins.
const char* const PATTERNS[LVL_COUNT] = {
    "00000000000000000000",  // NONE: stins
    "10000000000000000000",  // FAR: o clipire la 2 s
    "10000100001000010000",  // SOON: o clipire la 0,5 s
    "10101010101010101010",  // LEAVE: clipire rapidă (0,2 s)
    "11111111111111111111",  // AT_STOP: aprins continuu
};
const char* const PATTERN_BOARDED = "10100000000000000000";  // două clipiri scurte la 2 s
const int PATTERN_LEN = 20;

// ---------------------------------------------------------------- starea comună

struct TrackerState {
    Level level;       // ultimul nivel primit de la aplicația Java
    int32_t distM;     // distanța până la autobuz, m
    int32_t etaS;      // timpul estimat, s
    bool boarded;      // utilizatorul a apăsat BOOT: a urcat în autobuz
    uint32_t lastTrackMs;  // millis() la ultimul TRACK primit
};

static TrackerState g_state = {LVL_NONE, 0, 0, false, 0};
static SemaphoreHandle_t g_mutex;     // protejează g_state (scris de control/button, citit de led/status)
static QueueHandle_t g_cmdQueue;      // comenzile MQTT primite, de la clientul MQTT spre task_control
static TaskHandle_t g_buttonTask;     // taskul sporadic, notificat din ISR

static TrackerState snapshot() {
    TrackerState copy;
    xSemaphoreTake(g_mutex, portMAX_DELAY);
    copy = g_state;
    xSemaphoreGive(g_mutex);
    return copy;
}

// ---------------------------------------------------------------- ISR + task sporadic (buton)

// Rutina de întrerupere a butonului BOOT: face cât mai puțin. Verifică intervalul minim
// între sosiri (anti-zgomot) și deblochează taskul sporadic printr-o notificare.
void IRAM_ATTR button_isr() {
    static TickType_t last = 0;
    TickType_t now = xTaskGetTickCountFromISR();
    if ((now - last) < pdMS_TO_TICKS(BUTTON_MIN_INTERARRIVAL_MS)) return;
    last = now;

    BaseType_t woken = pdFALSE;
    vTaskNotifyGiveFromISR(g_buttonTask, &woken);
    if (woken) portYIELD_FROM_ISR();
}

void task_button(void* arg) {
    (void)arg;
    for (;;) {
        ulTaskNotifyTake(pdTRUE, portMAX_DELAY);  // doarme până la o apăsare

        xSemaphoreTake(g_mutex, portMAX_DELAY);
        g_state.boarded = true;
        xSemaphoreGive(g_mutex);

        char msg[96];
        snprintf(msg, sizeof(msg), "%s;%lld;BOARDED", DEVICE_ID, (long long)epoch_ms());
        mqtt_publish("button", msg);
        Serial.printf("[button] BOOT apasat -> %s\n", msg);
    }
}

// ---------------------------------------------------------------- task periodic (LED)

void task_led(void* arg) {
    (void)arg;
    TickType_t lastWake = xTaskGetTickCount();
    uint32_t step = 0;
    for (;;) {
        TrackerState s = snapshot();
        const char* pattern = s.boarded ? PATTERN_BOARDED : PATTERNS[s.level];
        bool on = pattern[step % PATTERN_LEN] == '1';
        digitalWrite(LED_PIN, on ? LOW : HIGH);  // LED-ul plăcii este aprins pe LOW
        step++;
        xTaskDelayUntil(&lastWake, pdMS_TO_TICKS(LED_TICK_MS));  // perioadă fixă, fără derivă
    }
}

// ---------------------------------------------------------------- task aperiodic (comenzi)

// Apelată de clientul MQTT (pe taskul lui) pentru fiecare comandă primită:
// doar o copiem în coadă; prelucrarea se face în task_control.
void command_received(const char* text) {
    char buf[COMMAND_MAX_LEN];
    strncpy(buf, text, COMMAND_MAX_LEN - 1);
    buf[COMMAND_MAX_LEN - 1] = '\0';
    xQueueSend(g_cmdQueue, buf, 0);  // fără blocare; dacă e plină, comanda se pierde
}

static bool level_from_name(const char* name, Level* out) {
    for (int i = 0; i < LVL_COUNT; i++) {
        if (strcmp(name, LEVEL_NAMES[i]) == 0) {
            *out = (Level)i;
            return true;
        }
    }
    return false;
}

static void apply_command(const char* cmd) {
    if (strncmp(cmd, "TRACK;", 6) == 0) {
        char name[16];
        int dist = 0, eta = 0;
        Level level;
        if (sscanf(cmd + 6, "%15[^;];%d;%d", name, &dist, &eta) == 3 && level_from_name(name, &level)) {
            xSemaphoreTake(g_mutex, portMAX_DELAY);
            if (!g_state.boarded) {  // după BOOT, ignorăm urmărirea până la RESET
                g_state.level = level;
                g_state.distM = dist;
                g_state.etaS = eta;
                g_state.lastTrackMs = millis();
            }
            xSemaphoreGive(g_mutex);
            Serial.printf("[control] TRACK %s %d m %d s\n", name, dist, eta);
        } else {
            Serial.printf("[control] TRACK invalid: %s\n", cmd);
        }
    } else if (strcmp(cmd, "RESET") == 0) {
        xSemaphoreTake(g_mutex, portMAX_DELAY);
        g_state = {LVL_NONE, 0, 0, false, millis()};
        xSemaphoreGive(g_mutex);
        Serial.println("[control] RESET");
    } else {
        Serial.printf("[control] comandă necunoscută: %s\n", cmd);
    }
}

void task_control(void* arg) {
    (void)arg;
    char cmd[COMMAND_MAX_LEN];
    for (;;) {
        // așteaptă o comandă cel mult 1 s; în rest verifică dacă datele au "expirat"
        if (xQueueReceive(g_cmdQueue, cmd, pdMS_TO_TICKS(1000)) == pdTRUE) {
            apply_command(cmd);
        }
        xSemaphoreTake(g_mutex, portMAX_DELAY);
        if (!g_state.boarded && g_state.level != LVL_NONE && millis() - g_state.lastTrackMs > DATA_TIMEOUT_MS) {
            g_state.level = LVL_NONE;
            Serial.println("[control] nu mai primesc TRACK -> NONE");
        }
        xSemaphoreGive(g_mutex);
    }
}

// ---------------------------------------------------------------- task periodic (status)

void task_status(void* arg) {
    (void)arg;
    TickType_t lastWake = xTaskGetTickCount();
    for (;;) {
        TrackerState s = snapshot();
        char msg[128];
        snprintf(msg, sizeof(msg), "%s;%lld;%s;%d;%d;%d", DEVICE_ID, (long long)epoch_ms(), LEVEL_NAMES[s.level],
                 (int)s.distM, (int)s.etaS, s.boarded ? 1 : 0);
        mqtt_publish("status", msg);
        xTaskDelayUntil(&lastWake, pdMS_TO_TICKS(STATUS_PERIOD_MS));
    }
}

// ---------------------------------------------------------------- setup / loop

void setup() {
    Serial.begin(115200);
    delay(500);
    pinMode(LED_PIN, OUTPUT);
    digitalWrite(LED_PIN, HIGH);  // stins
    pinMode(BUTTON_PIN, INPUT_PULLUP);
    Serial.printf("\nTracker autobuz, DEVICE_ID = %s\n", DEVICE_ID);

    wifi_connect();
    time_sync();

    // mutexul și coada, înainte de mqtt_start() (comenzile ajung în coadă imediat după conectare)
    g_mutex = xSemaphoreCreateMutex();
    g_cmdQueue = xQueueCreate(8, COMMAND_MAX_LEN);
    mqtt_start();

    xTaskCreate(task_button, "button", 4096, NULL, 4, &g_buttonTask);
    xTaskCreate(task_led, "led", 2048, NULL, 3, NULL);
    xTaskCreate(task_control, "control", 4096, NULL, 2, NULL);
    xTaskCreate(task_status, "status", 4096, NULL, 1, NULL);

    // întreruperea se activează după crearea taskului pe care îl notifică
    attachInterrupt(digitalPinToInterrupt(BUTTON_PIN), button_isr, FALLING);
}

void loop() {
    vTaskDelay(pdMS_TO_TICKS(1000));  // toată munca este în taskuri
}