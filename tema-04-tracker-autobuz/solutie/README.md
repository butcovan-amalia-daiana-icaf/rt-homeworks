\# Tema 04 – Tracker personal de autobuz pe ESP32-C3



Student: Butcovan Amalia-Daiana (`butcovan-amalia`)



\## Ce face sistemul



Utilizatorul alege într-o aplicație Java \*\*linia\*\*, \*\*sensul\*\* și \*\*stația\*\*, plus cât durează până ajunge la stație.

Aplicația urmărește autobuzele reale de pe acea linie (RabbitMQ) și îi spune plăcii, prin MQTT, cât de aproape este

cel mai apropiat autobuz care urmează să ajungă în stație. Placa arată asta prin \*\*LED\*\*. Când utilizatorul urcă

în autobuz, apasă \*\*BOOT\*\*, iar confirmarea ajunge la aplicația Java.



\## Arhitectura



```mermaid

flowchart LR

&#x20;   L\["CTP Cluj live"]

&#x20;   R(("RabbitMQ<br/>exchange cluj.vehicles"))

&#x20;   J\["Aplicația Java<br/>TrackerApp"]

&#x20;   B(("Broker MQTT<br/>control.aut.utcluj.ro:11188"))

&#x20;   E\["ESP32-C3<br/>taskuri FreeRTOS"]



&#x20;   L -- "poziții vehicule (JSON)" --> R

&#x20;   R -- "coadă proprie" --> J

&#x20;   L -- "API REST: linii, traseu, stații" --> J

&#x20;   J -- "commands: TRACK / RESET" --> B

&#x20;   B -- "commands" --> E

&#x20;   E -- "button: BOARDED<br/>status: la 5 s" --> B

&#x20;   B -- "button, status" --> J

```



Componentele aplicației Java (`aplicatie-java/src/main/java/ssatr/tracker/`):



| Clasă | Rol |

|-------|-----|

| `TrackerApp` | meniul din consolă, bucla periodică (5 s), comenzile `r` / `q` |

| `CtpApi` | API REST: `/api/lines`, `/api/line?route\_id=N` (cheia în headerul `X-API-Key`) |

| `VehicleFeed` | consumator RabbitMQ pe `cluj.vehicles` (coadă proprie), ultima poziție a fiecărui vehicul al liniei |

| `Route` | traseul ca polilinie; proiectează un punct pe traseu și întoarce distanța parcursă |

| `Estimator` | alege autobuzul cel mai apropiat de stație și calculează nivelul |

| `MqttConnection` | client MQTT (Paho) |

| `Config`, `Level`, `Vehicle` | setări, nivelurile, poziția unui vehicul |



\## Cum se calculează apropierea (Java)



1\. Din `/api/line` se ia traseul (`shape`) și stațiile \*\*sensului ales\*\*. Stația se proiectează pe traseu: rezultă

&#x20;  poziția ei, în metri de la începutul traseului.

2\. Din RabbitMQ se păstrează, pentru fiecare vehicul al liniei, cea mai nouă poziție.

3\. Se ignoră vehiculele cu \*\*trip\_id lipsă sau de alt sens\*\*, cu poziție \*\*mai veche de 120 s\*\*, la \*\*mai mult de 150 m

&#x20;  de traseu\*\*, sau care au \*\*trecut deja de stație\*\* (cu peste 30 m).

4\. Fiecare vehicul rămas se proiectează pe traseu; distanța până la stație = poziția stației − poziția vehiculului.

&#x20;  Se alege vehiculul cu distanța minimă.

5\. ETA = distanță / viteză. Viteza raportată se folosește dacă este ≥ 8 km/h (maxim 40 km/h); altfel se

&#x20;  presupune 15 km/h (vehiculul stă în stație sau nu raportează viteza). Sursa nu documentează unitatea vitezei;

&#x20;  am presupus km/h.

6\. Nivelul (cu `walk` = timpul de mers al utilizatorului până la stație):



| Nivel | Condiție | Semnificație |

|-------|----------|--------------|

| `AT\_STOP` | distanță ≤ 100 m sau ETA ≤ 30 s | autobuzul este la stație |

| `LEAVE` | ETA ≤ walk + 60 s | pleacă acum spre stație |

| `SOON` | ETA ≤ walk + 300 s | autobuzul se apropie, pregătește-te |

| `FAR` | altfel | mai ai timp |

| `NONE` | niciun autobuz valid | nu există date utile |



\## Mesajele MQTT



Toate topic-urile au forma `ssatr/butcovan-amalia/devices/<DEVICE\_ID>/<tip>`. Mesajele sunt text, câmpuri separate

prin `;`, doar ASCII.



| Tip (topic) | Sens | Format | Exemplu |

|-------------|------|--------|---------|

| `commands` | Java → placă | `TRACK;<NIVEL>;<metri>;<secunde>` | `TRACK;LEAVE;740;135` |

| `commands` | Java → placă | `RESET` (reia urmărirea după urcare) | `RESET` |

| `button` | placă → Java | `<deviceId>;<timestamp\_ms>;BOARDED` | `esp32-c18c48;1767000000000;BOARDED` |

| `status` | placă → Java | `<deviceId>;<timestamp\_ms>;<NIVEL>;<metri>;<secunde>;<urcat 0/1>` | `esp32-c18c48;1767000005000;SOON;1500;270;0` |



`TRACK` se trimite la fiecare 5 s, deci este și un „semn de viață” al aplicației. `status` se trimite la fiecare 5 s,

deci aplicația știe dacă placa este activă.



\## Taskurile de pe placă



| Task | Tip | Perioadă / declanșare | Prioritate | Ce face |

|------|-----|-----------------------|-----------|---------|

| `task\_button` | sporadic | notificat de ISR (interval minim 300 ms) | 4 | marchează „urcat”, publică `BOARDED` |

| `task\_led` | periodic | 100 ms (`xTaskDelayUntil`) | 3 | aprinde/stinge LED-ul după nivel |

| `task\_control` | aperiodic | așteaptă o comandă în coadă (timeout 1 s) | 2 | prelucrează `TRACK` / `RESET`; trece pe `NONE` dacă nu mai primește date 30 s |

| `task\_status` | periodic | 5 s (`xTaskDelayUntil`) | 1 | publică starea plăcii |



\*\*De ce așa:\*\*

\- Apăsarea butonului este un eveniment rar și imprevizibil → \*\*ISR + task sporadic\*\*. ISR-ul face doar verificarea

&#x20; intervalului minim și o notificare; publicarea MQTT (care poate dura) se face în task, nu în ISR. Are cea mai mare

&#x20; prioritate, ca apăsarea să fie tratată imediat.

\- LED-ul trebuie să clipească regulat → \*\*task periodic\*\* cu `xTaskDelayUntil` (perioadă fixă, fără derivă). Are perioada

&#x20; cea mai scurtă (100 ms), deci prioritatea următoare (ca la rate-monotonic).

\- Comenzile sosesc la momente neregulate, de la clientul MQTT → \*\*task aperiodic\*\* care așteaptă într-o \*\*coadă\*\*.

&#x20; Callback-ul MQTT (`command\_received`) doar pune comanda în coadă și iese repede.

\- Starea comună (`g\_state`) este protejată de un \*\*mutex\*\*: este scrisă de `task\_control` și `task\_button`, citită de

&#x20; `task\_led` și `task\_status`.



\## LED-ul și butonul



LED-ul albastru de pe placă (GPIO 8, aprins pe LOW):



| Nivel | LED | Ce înseamnă |

|-------|-----|-------------|

| `NONE` | stins | niciun autobuz urmărit (sau fără date) |

| `FAR` | o clipire scurtă la 2 s | autobuzul e departe |

| `SOON` | o clipire la 0,5 s | se apropie, pregătește-te |

| `LEAVE` | clipire rapidă (0,2 s) | \*\*pleacă acum spre stație\*\* |

| `AT\_STOP` | aprins continuu | autobuzul este la stație |

| după BOOT | două clipiri scurte la 2 s | ai confirmat că ai urcat |



Butonul \*\*BOOT\*\* (GPIO 9): „am urcat în autobuz”. Placa trimite `BOARDED`, aplicația Java oprește urmărirea, iar placa

ignoră `TRACK` până la `RESET` (tasta `r` în aplicație).



\## Cum se rulează



\*\*Aplicația Java\*\* (JDK 17–21, Maven). Secretele se dau prin variabile de mediu, nu sunt în cod:



```powershell

cd tema-04-tracker-autobuz\\solutie\\aplicatie-java

$env:CHEIE\_API="..."        # primită la laborator

$env:RABBIT\_USER="..."

$env:RABBIT\_PASS="..."

mvn -q compile exec:java

```



Opțional: `RABBIT\_HOST` (implicit `control.aut.utcluj.ro`), `RABBIT\_PORT` (implicit `11156`), `URL\_APLICATIE`

(implicit `https://control.aut.utcluj.ro/publictransport`).



\*\*Placa:\*\* în Arduino IDE se deschide `esp32\_tracker/esp32\_tracker.ino`; în `config.h` se verifică `WIFI\_SSID`,

`WIFI\_PASSWORD` și `STUDENT`; placa `ESP32C3 Dev Module` cu \*USB CDC On Boot: Enabled\*; Upload. `DEVICE\_ID` apare pe

Serial Monitor (115200) la pornire; se introduce în aplicația Java când este cerut.



\*\*Testare:\*\* în MQTTX, abonare la `ssatr/butcovan-amalia/devices/+/#`: se văd `TRACK`, `status`, `BOARDED`. Placa

se poate testa și fără aplicația Java, publicând manual pe `.../commands` un mesaj `TRACK;LEAVE;500;60`.



\## Limitări



\- Se folosesc doar vehiculele cu `trip\_id` cunoscut (sensul trebuie să se potrivească).

\- La trasee care trec de două ori prin aceeași zonă, proiectarea pe cel mai apropiat segment poate alege porțiunea greșită.

\- ETA este o estimare simplă (viteză constantă), nu un orar.

\- Datele reale pot avea poziții vechi sau vehicule care dispar; acestea sunt ignorate sau duc la `NONE`.

