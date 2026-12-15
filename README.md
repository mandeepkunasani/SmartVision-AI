# SmartVision+ — AI Face Recognition Attendance for Colleges

SmartVision+ is a college attendance system with real-time face recognition. Faculty start a class period, the webcam recognises the students of that class and marks them present, and everyone not marked is recorded absent when the class is closed. Admins run the college, and students see their own subject-wise attendance and 75% shortage status.

**Made by Mandeep** · 📞 9573462444 · ✉ mandeepkunasani@gmail.com

**Live demo:** https://smartvision-ai-r8ys.onrender.com (it can take about a minute to wake up)

| Demo login | Username | Password |
|---|---|---|
| Admin | `admin@smartvision.demo` | `Admin@123` |
| Faculty | `faculty@smartvision.demo` | `Faculty@123` |
| Student | `RA2311003010001` | `Student@123` |

---

## Features

### Three portals
- **Admin**: college profile and academic settings, departments with HODs, faculty, subjects, students, staff account approvals and roles, all reports.
- **Faculty**: take period-wise attendance with the camera, manage their classes, enrol students, see reports for their subjects.
- **Student**: overall and subject-wise attendance, how many classes they can miss or must attend to stay above the minimum, and a history of recent classes.

### Accounts and security
- **Faculty sign-up with admin approval.** On a fresh install, the first account becomes the college admin.
- **Student logins** are created automatically at enrolment: username and first password are the register number, and the student is asked to change it.
- Passwords are hashed with PBKDF2 (SHA-256, 120,000 rounds). Sessions use an HttpOnly cookie, and every API route checks the user's role.

### College structure
- **College profile**: name, code, university, address, academic year, semester, minimum attendance % and periods per day.
- **Departments**, with heads of department.
- **Faculty profiles**: employee ID, designation, qualification, contact details and joining date.
- **Subjects**: mapped to a department, year and section (or all sections), with semester, credits, Theory/Lab type and assigned faculty.
- **Students**: register number, department, year, section, batch, contact and parent phone.

### Period-wise attendance
- A faculty member starts a class (subject + period + topic). Only students of that class are loaded into the face matcher.
- **Real-time face recognition** runs in the browser with face-api.js (TensorFlow.js): 68-point landmarks and a 128-number face embedding per face.
- A student is marked **Present** after being recognised in 3 frames in a row. Unknown faces are boxed in red.
- A live roster with one-tap **P / A / OD** (on duty) buttons, search and "All present".
- **Close class** records everyone not marked as Absent. Classes can be reopened to correct mistakes.

### Reports
- Dashboard: today's classes, AI-marked count, overall %, department-wise and last-7-days charts, and the students below the minimum.
- Student-wise report filtered by subject, department, year, section and date range, with a **"below 75%" shortage filter** and **CSV export**.
- Subject-wise average attendance.
- Only closed classes count towards percentages, and OD counts as present.

### Other
- Face enrolment from the webcam stores 5 embeddings per student, never photos, and warns when a face looks like another enrolled student.
- AI models, face-api.js and Bootstrap are bundled, so nothing loads from a CDN.
- The database, tables and default departments are created automatically on first start. Older versions are upgraded in place.
- Dark mode, and a mobile-friendly layout.

## Tech stack

Java 11+ (built-in `HttpServer`, no framework) · MySQL 8 / MariaDB / TiDB · JDBC · Vanilla JavaScript single-page app · Bootstrap 5 · face-api.js / TensorFlow.js · Docker (for deployment)

## Run it locally

Requirements: **Java JDK 11+**, **MySQL 8** (or MariaDB), **Chrome or Edge** and a webcam.

1. Start MySQL.
2. Copy `config.example.properties` to `config.properties` and set `db.user` / `db.pass`. (The run scripts make this copy for you.)
3. Start the app:
   - **Windows:** double-click `run.bat`
   - **macOS / Linux:** `./run.sh`

   The script downloads the MySQL driver into `lib/` the first time, compiles and starts the server.
4. Open **http://localhost:8080**. On a fresh database you'll be asked to create the admin account.

Every setting can also come from an environment variable, for example `SV_DB_HOST`, `SV_DB_PASS` or `SV_SERVER_PORT`.

| Variable | Meaning |
|---|---|
| `SV_DB_SSL=true` | Use TLS for cloud MySQL such as TiDB Cloud |
| `SV_DEMO=true` | Add a demo college (accounts, subjects and two weeks of attendance) to an empty database |

## Deploy (Render + TiDB Cloud)

The `Dockerfile` compiles the server and downloads the JDBC driver. On Render, create a **Web Service** with runtime **Docker**, and set `SV_DB_HOST`, `SV_DB_PORT=4000`, `SV_DB_USER`, `SV_DB_PASS`, `SV_DB_NAME` and `SV_DB_SSL=true`. The camera needs HTTPS, which Render provides.

## Troubleshooting

| Problem | Fix |
|---|---|
| "Database offline" | MySQL isn't running, or the login in `config.properties` is wrong. The server console shows the exact error. |
| `MySQL JDBC driver not found` | Put `mysql-connector-j-*.jar` in `lib/`. |
| Camera blocked | Use `http://localhost:8080` or an HTTPS site, and allow camera access in the address bar. |
| A student isn't recognised | Re-enrol their face in good light, or loosen the match strictness slider. |
| Slow (low fps) | Use the **Fast** detector and Chrome with hardware acceleration on. |

## Limitations and next steps

- No liveness check yet, so a printed photo could be recognised. Blink or head-movement liveness detection is next.
- Recognition accuracy depends on lighting and camera quality.
- Timetable import and SMS alerts to parents for shortage are planned.

## Credits

- Made by **Mandeep** · 9573462444 · mandeepkunasani@gmail.com
- [face-api.js](https://github.com/vladmandic/face-api) by Vladimir Mandic (MIT), built on TensorFlow.js
- [Bootstrap 5](https://getbootstrap.com) (MIT)
