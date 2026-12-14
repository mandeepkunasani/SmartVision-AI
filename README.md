# SmartVision+ — Real-Time Face Recognition Attendance

SmartVision+ marks classroom attendance automatically. A webcam sees the class, the browser recognises each enrolled student's face in real time, and the Java server records them as present in MySQL, once per student per day.

**Built by Mandeep Kunasani (MANDY)** · B.Tech CSE, SRM Institute of Science and Technology

---

## Features

- **Real-time face recognition** in the browser with face-api.js (TensorFlow.js): 68-point landmarks plus a 128-number face embedding for every face.
- **Student enrolment from the webcam**: captures 5 face samples per student and stores the embeddings, never the photos.
- **Automatic attendance**: a student is marked present after being recognised in 3 frames in a row, and only once per day.
- **Unknown-face detection**: faces that aren't enrolled are boxed in red and labelled "Unknown".
- **Live dashboard**: enrolled students, present today, AI-marked today, faces in view and recognised in view.
- **Adjustable matching**: a fast or accurate detector, plus a strictness slider for the match threshold.
- **Manual entry** for students who can't be recognised; saving again updates the day's status.
- **Records**: filter by date, export to CSV and delete entries.
- **Headcount history**: save snapshots of faces in view and how many were recognised.
- **Works offline**: the AI models, face-api.js and Bootstrap are all bundled, so no CDN is needed.
- **Automatic database setup**: the database and tables are created on first run, and tables from the old Phase 1 version are upgraded.
- **Dark mode**.

## Requirements

- **Java JDK 11 or newer**
- **MySQL 8** (or MariaDB) running locally
- **Chrome or Edge**, plus a webcam

## Run it

1. Start MySQL.
2. Copy `config.example.properties` to `config.properties` and set `db.user` / `db.pass` to your MySQL login. (The run scripts make this copy for you on the first run.)
3. Start the app:
   - **Windows:** double-click `run.bat`
   - **macOS / Linux:** `./run.sh`

   The script downloads the MySQL driver into `lib/` the first time, compiles and starts the server.
4. Open **http://localhost:8080** and press **Start camera**, then allow camera access.

> Browsers only allow the camera on `localhost` or `https://`. Opening the app from another PC by IP address (`http://192.168…`) will block the camera.

### From IntelliJ IDEA

1. Put the MySQL driver jar in `lib/` (copy your `mysql-connector-j-8.x.jar` there, or let `run.bat` download it once). The module already picks up any jar in `lib/`.
2. Run `SmartVisionServer.main()`.
3. In **Run › Edit Configurations**, set **Working directory** to the project folder (the one containing `public/`).

## How to use

1. **Enrol students.** Open the **Enrol student** tab, type the name and register number, and with only that student in front of the camera press **Capture 5 face samples**. Ask them to turn their head slightly between samples, then press **Save student**.
2. **Take attendance.** Stay on the **Recognition** tab with **Auto-mark attendance** switched on. Recognised students are boxed in yellow, turn green once marked present, and appear under "Marked this session".
3. **Review.** The **Attendance records** table shows who was marked and how ("AI recognition" or "Manual"), with the match score. Use **Export CSV** to download it.

### Tips for accuracy

- Good, even front lighting matters most.
- Enrol in the same room and lighting you'll use for attendance.
- If two students get confused, move the slider towards **Stricter** (lower values, e.g. 0.45).
- If a student isn't recognised, re-enrol them; new samples are added to the old ones, keeping up to 30.
- **Accurate (SSD MobileNet)** catches smaller or farther faces but is slower than **Fast**.

## Project structure

```
src/
  SmartVisionServer.java   HTTP server: serves public/ and routes /api/
  Api.java                 REST API (students, attendance, face log, stats, CSV)
  Database.java            MySQL connection + automatic schema creation/upgrade
  Config.java              Reads config.properties (env vars SV_DB_PASS etc. override)
  HttpUtil.java            Request/response helpers
public/
  index.html               Dashboard
  js/app.js                Camera, recognition loop, enrolment, UI
  css/app.css              Styles (light + dark)
  models/                  face-api.js model weights (detector, landmarks, recognition)
  vendor/                  face-api.js and Bootstrap (bundled for offline use)
database/schema.sql        Reference schema (created automatically anyway)
config.example.properties  Database and port settings (copied to config.properties, which git ignores)
run.bat / run.sh           Build-and-run scripts
lib/                       MySQL JDBC driver goes here
```

## How it works

```
Webcam ──► face-api.js (browser)
            1. Detect faces (Tiny Face Detector / SSD MobileNet)
            2. 68 facial landmarks → align the face
            3. 128-D embedding (ResNet-34 based FaceRecognitionNet)
            4. Compare with enrolled embeddings (Euclidean distance < threshold)
            5. 3 stable frames ──► POST /api/attendance/mark
                                         │
                       Java HttpServer ◄─┘ ──JDBC──► MySQL (students, face_descriptors,
                                                         attendance, face_log)
```

Only the embeddings travel to the server, so no face images are stored.

## REST API

| Method | Route | Purpose |
|---|---|---|
| GET | `/api/health` | Server and database status |
| GET | `/api/stats` | Enrolled, present today, AI-marked today |
| GET | `/api/students` | List enrolled students |
| GET | `/api/students/descriptors` | Face embeddings for the matcher |
| POST | `/api/students` | Enrol a student / add samples (`name`, `reg`, `department`, `descriptors`) |
| POST | `/api/students/delete` | Remove a student and their samples (`reg`) |
| POST | `/api/attendance/mark` | Mark attendance (`reg`, `method`=auto/manual, `status`, `confidence`, `name`) |
| GET | `/api/attendance?date=YYYY-MM-DD` | Records, optionally for one day |
| GET | `/api/attendance/export.csv?date=` | CSV download |
| POST | `/api/attendance/delete` | Delete a record (`id`) |
| POST | `/api/facelog` | Save a headcount snapshot (`count`, `recognized`) |
| GET | `/api/facelog` | Last 100 snapshots |
| POST | `/api/facelog/clear` | Clear headcount history |

## Troubleshooting

| Problem | Fix |
|---|---|
| "Database: offline" | MySQL isn't running, or the user/password in `config.properties` is wrong. Check the server console for the exact error. |
| `MySQL JDBC driver not found` | Put `mysql-connector-j-*.jar` in `lib/`. |
| "Can't find the public/ folder" | Run from the project root (set the IntelliJ working directory). |
| Camera blocked | Use `http://localhost:8080` in Chrome/Edge and allow camera access in the address bar. |
| Port 8080 in use | Change `server.port` in `config.properties`. |
| Slow (low fps) | Use the **Fast** detector, close other camera apps, and use Chrome with hardware acceleration on. |

## Limitations and next steps

- No liveness check yet, so a printed photo could be recognised. Blink or head-movement liveness detection is the next step.
- No login yet; anyone who can open the page can use it. Faculty login and per-class sessions are planned.
- Recognition accuracy depends on lighting and camera quality.

## Credits

- [face-api.js](https://github.com/vladmandic/face-api) by Vladimir Mandic (MIT), built on TensorFlow.js
- [Bootstrap 5](https://getbootstrap.com) (MIT)
