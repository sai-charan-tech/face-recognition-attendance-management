"""
╔══════════════════════════════════════════════════════════════════════╗
║        AI FACE ATTENDANCE SYSTEM  –  BACKEND v5.0                   ║
║  Algorithms : Haar Cascade (Detection) + LBPH (Recognition)         ║
║  Stack      : Flask + OpenCV + MySQL + smtplib                       ║
║                                                                      ║
║  CHANGES v5.0 vs v4.4                                                ║
║  ─────────────────────────────────────────────────────────────────   ║
║  NEW 1 : today_attendance TABLE                                      ║
║          Dedicated daily table that stores:                          ║
║          • pin, name, college, branch, department, course            ║
║          • attendance_date, attendance_status (Present In/Out)       ║
║          • time_in, time_out, marked_time                            ║
║          • captured_photo (path taken at mark time)                  ║
║          • captured_photo_url (web-accessible URL)                   ║
║          Auto-resets every 24 hours (new day = fresh records)        ║
║                                                                      ║
║  NEW 2 : attendance_report TABLE (permanent, running totals)         ║
║          • photo, pin, name, branch, college                         ║
║          • total_days_present, absent_days, total_working_days       ║
║          • attendance_percentage                                     ║
║          Updated on every attendance mark + on app startup           ║
║                                                                      ║
║  NEW 3 : GET /today_attendance  — reads today_attendance table       ║
║  NEW 4 : GET /report_table      — reads attendance_report table      ║
║  NEW 5 : GET /report_table/<pin>                                     ║
║  NEW 6 : GET /report_summary                                         ║
║  NEW 7 : POST /reset_today      — manual reset (admin use)          ║
║                                                                      ║
║  FIX 8  : mark_attendance writes to BOTH today_attendance AND        ║
║           attendance_report simultaneously                            ║
║  FIX 9  : Attendance % calculated from attendance_report always      ║
╚══════════════════════════════════════════════════════════════════════╝
"""

# ══════════════════════════════════════════════════════════════════════
#  IMPORTS
# ══════════════════════════════════════════════════════════════════════
import os
import io
import cv2
import time
import random
import base64
import logging
import threading
import smtplib
import math
import traceback

import numpy  as np
import pymysql
import pymysql.cursors

from datetime             import datetime, timedelta, date
from email.mime.text      import MIMEText
from email.mime.multipart import MIMEMultipart

from flask      import Flask, request, jsonify, send_file, Response
from werkzeug.security import generate_password_hash, check_password_hash
from itsdangerous import URLSafeTimedSerializer, BadData
from dotenv import load_dotenv
import secrets

load_dotenv()


# ══════════════════════════════════════════════════════════════════════
#  PATHS
# ══════════════════════════════════════════════════════════════════════
BASE_DIR        = os.path.dirname(os.path.abspath(__file__))

CLASSIFIER_PATH = os.path.join(BASE_DIR, "classifier.xml")
CASCADE_PATH    = os.path.join(BASE_DIR, "haarcascade_frontalface_default.xml")

if not os.path.exists(CASCADE_PATH):
    CASCADE_PATH = cv2.data.haarcascades + "haarcascade_frontalface_default.xml"

DATA_DIR        = os.path.join(BASE_DIR, "data", "samples")
PHOTOS_DIR      = os.path.join(BASE_DIR, "data", "photos")
CAPTURES_DIR    = os.path.join(BASE_DIR, "data", "captures")

for _d in (DATA_DIR, PHOTOS_DIR, CAPTURES_DIR):
    os.makedirs(_d, exist_ok=True)


# ══════════════════════════════════════════════════════════════════════
#  EMAIL CONFIG
# ══════════════════════════════════════════════════════════════════════
SENDER_EMAIL = os.getenv("SENDER_EMAIL", "")
SENDER_PASSWORD = os.getenv("SENDER_PASSWORD", "")


# ══════════════════════════════════════════════════════════════════════
#  MYSQL CONFIG
# ══════════════════════════════════════════════════════════════════════
DB_HOST = os.getenv("DB_HOST", "127.0.0.1")
DB_USER = os.getenv("DB_USER", "attendance")
DB_PASSWORD = os.getenv("DB_PASSWORD", "")
DB_NAME = os.getenv("DB_NAME", "attendance_management")


# ══════════════════════════════════════════════════════════════════════
#  ATTENDANCE RULES
# ══════════════════════════════════════════════════════════════════════
ATTENDANCE_START_HOUR = 7
ATTENDANCE_END_HOUR   = 18
FULL_DAY_HOURS        = 6
HALF_DAY_MIN_HOURS    = 3
PRESENT_ONLY_CREDIT   = 0.25
CONFIDENCE_THRESHOLD  = 60


# ══════════════════════════════════════════════════════════════════════
#  GEOFENCE
# ══════════════════════════════════════════════════════════════════════
# A synthetic test point. Replace only through private environment values.
ALLOWED_LOCATIONS = [{"name": "Demo campus", "lat": float(os.getenv("CAMPUS_LAT", "0")),
                      "lon": float(os.getenv("CAMPUS_LON", "0"))}]
MAX_DISTANCE_METERS = int(os.getenv("CAMPUS_RADIUS_M", "1200"))


# ══════════════════════════════════════════════════════════════════════
#  LOGGING
# ══════════════════════════════════════════════════════════════════════
logging.basicConfig(
    level   = logging.INFO,
    format  = "%(asctime)s [%(levelname)s] %(message)s",
    datefmt = "%Y-%m-%d %H:%M:%S",
)
log = logging.getLogger("AttendanceApp")


# ══════════════════════════════════════════════════════════════════════
#  FLASK APP
# ══════════════════════════════════════════════════════════════════════
app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 8 * 1024 * 1024
signer = URLSafeTimedSerializer(os.getenv("SESSION_SECRET") or secrets.token_urlsafe(48), salt="attendance")

@app.before_request
def require_operator():
    if request.path in ("/", "/health", "/ping", "/login", "/create_account"):
        return None
    token = request.headers.get("Authorization", "").removeprefix("Bearer ")
    try:
        signer.loads(token, max_age=8 * 3600)
    except BadData:
        return jsonify(status="error", message="Please sign in again."), 401



# ══════════════════════════════════════════════════════════════════════
#  GLOBAL ERROR HANDLERS
# ══════════════════════════════════════════════════════════════════════
@app.errorhandler(Exception)
def handle_exception(e):
    log.error(f"Unhandled exception: {e}")
    traceback.print_exc()
    return jsonify({"status": "error", "title": "Server Error",
                    "message": "Unexpected server error"}), 500

@app.errorhandler(404)
def handle_404(e):
    return jsonify({"status": "error", "title": "Not Found",
                    "message": "Endpoint not found"}), 404

@app.errorhandler(405)
def handle_405(e):
    return jsonify({"status": "error", "title": "Method Not Allowed",
                    "message": "Method not allowed"}), 405


# ══════════════════════════════════════════════════════════════════════
#  MYSQL HELPERS
# ══════════════════════════════════════════════════════════════════════
def get_db():
    return pymysql.connect(
        host            = DB_HOST,
        user            = DB_USER,
        password        = DB_PASSWORD,
        database        = DB_NAME,
        charset         = "utf8mb4",
        cursorclass     = pymysql.cursors.DictCursor,
        autocommit      = False,
        connect_timeout = 10,
    )


def init_db():
    conn = get_db()
    try:
        with conn.cursor() as c:

            # ── admins ───────────────────────────────────────────────
            c.execute("""
                CREATE TABLE IF NOT EXISTS admins (
                    id        INT AUTO_INCREMENT PRIMARY KEY,
                    login_id  VARCHAR(100) UNIQUE NOT NULL,
                    password  VARCHAR(255)        NOT NULL,
                    name      VARCHAR(200),
                    email     VARCHAR(200),
                    created   DATETIME DEFAULT NOW()
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)

            # ── students_details ─────────────────────────────────────
            c.execute("""
                CREATE TABLE IF NOT EXISTS students_details (
                    id            INT AUTO_INCREMENT PRIMARY KEY,
                    pin_number    VARCHAR(20)  UNIQUE NOT NULL,
                    student_name  VARCHAR(200) NOT NULL,
                    college_name  VARCHAR(300),
                    college_short VARCHAR(100),
                    branch        VARCHAR(200),
                    department    VARCHAR(200),
                    course        VARCHAR(200),
                    semester      VARCHAR(50),
                    year          VARCHAR(50),
                    gender        VARCHAR(20),
                    phone         VARCHAR(20),
                    email         VARCHAR(200),
                    dob           VARCHAR(30),
                    address       TEXT,
                    label         INT UNIQUE,
                    samples       INT     DEFAULT 0,
                    trained       TINYINT DEFAULT 0,
                    photo_path    VARCHAR(500),
                    registered    DATETIME DEFAULT NOW()
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)

            _ensure_columns(c, "students_details", [
                ("college_short", "VARCHAR(100)  DEFAULT NULL AFTER college_name"),
                ("branch",        "VARCHAR(200)  DEFAULT NULL"),
                ("course",        "VARCHAR(200)  DEFAULT NULL"),
                ("semester",      "VARCHAR(50)   DEFAULT NULL"),
                ("year",          "VARCHAR(50)   DEFAULT NULL"),
                ("gender",        "VARCHAR(20)   DEFAULT NULL"),
                ("phone",         "VARCHAR(20)   DEFAULT NULL"),
                ("email",         "VARCHAR(200)  DEFAULT NULL"),
                ("dob",           "VARCHAR(30)   DEFAULT NULL"),
                ("address",       "TEXT          DEFAULT NULL"),
                ("label",         "INT           DEFAULT NULL"),
                ("samples",       "INT           DEFAULT 0"),
                ("trained",       "TINYINT       DEFAULT 0"),
                ("photo_path",    "VARCHAR(500)  DEFAULT NULL"),
            ])

            # ── attendance (legacy / history) ────────────────────────
            c.execute("""
                CREATE TABLE IF NOT EXISTS attendance (
                    id                INT AUTO_INCREMENT PRIMARY KEY,
                    pin_number        VARCHAR(20)  NOT NULL,
                    student_name      VARCHAR(200),
                    college_name      VARCHAR(300),
                    college_short     VARCHAR(100),
                    branch            VARCHAR(200),
                    department        VARCHAR(200),
                    att_date          DATE         NOT NULL,
                    time_in           TIME,
                    time_out          TIME,
                    status            VARCHAR(50)  DEFAULT 'Absent',
                    attendance_type   VARCHAR(50),
                    photo_in_path     TEXT,
                    photo_out_path    TEXT,
                    student_photo_url VARCHAR(500),
                    percentage_credit FLOAT        DEFAULT 0,
                    INDEX idx_pin_date (pin_number, att_date)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)

            _ensure_columns(c, "attendance", [
                ("college_short",     "VARCHAR(100) DEFAULT NULL AFTER college_name"),
                ("branch",            "VARCHAR(200) DEFAULT NULL"),
                ("student_photo_url", "VARCHAR(500) DEFAULT NULL"),
            ])

            # ══════════════════════════════════════════════════════════
            #  v5.0 NEW: today_attendance TABLE
            #  Stores one row per student for the current day.
            #  Resets automatically when a new day begins.
            #  Tracks captured photo at attendance time.
            # ══════════════════════════════════════════════════════════
            c.execute("""
                CREATE TABLE IF NOT EXISTS today_attendance (
                    id                  INT AUTO_INCREMENT PRIMARY KEY,
                    pin_number          VARCHAR(20)  NOT NULL,
                    student_name        VARCHAR(200),
                    college_name        VARCHAR(300),
                    college_short       VARCHAR(100),
                    branch              VARCHAR(200),
                    department          VARCHAR(200),
                    course              VARCHAR(200),
                    attendance_date     DATE         NOT NULL,
                    attendance_status   VARCHAR(50)  DEFAULT 'Present In',
                    time_in             TIME,
                    time_out            TIME,
                    marked_time         TIME,
                    captured_photo      TEXT,
                    captured_photo_url  VARCHAR(500),
                    student_photo_url   VARCHAR(500),
                    created_at          DATETIME     DEFAULT NOW(),
                    updated_at          DATETIME     DEFAULT NOW() ON UPDATE NOW(),
                    UNIQUE KEY uq_pin_date (pin_number, attendance_date),
                    INDEX idx_date       (attendance_date),
                    INDEX idx_dept       (department)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)

            # ══════════════════════════════════════════════════════════
            #  v5.0 NEW: attendance_report TABLE (permanent analytics)
            #  One row per student — updated every attendance mark.
            #  Stores running totals and attendance percentage.
            # ══════════════════════════════════════════════════════════
            c.execute("""
                CREATE TABLE IF NOT EXISTS attendance_report (
                    id                  INT AUTO_INCREMENT PRIMARY KEY,
                    pin_number          VARCHAR(20)  NOT NULL UNIQUE,
                    student_name        VARCHAR(200),
                    college_name        VARCHAR(300),
                    college_short       VARCHAR(100),
                    branch              VARCHAR(200),
                    department          VARCHAR(200),
                    course              VARCHAR(200),
                    photo_url           VARCHAR(500),
                    total_days_present  INT          DEFAULT 0,
                    absent_days         INT          DEFAULT 0,
                    total_working_days  INT          DEFAULT 0,
                    attendance_percentage FLOAT      DEFAULT 0,
                    last_attendance_date DATE,
                    last_status         VARCHAR(50),
                    created_at          DATETIME     DEFAULT NOW(),
                    updated_at          DATETIME     DEFAULT NOW() ON UPDATE NOW(),
                    INDEX idx_dept      (department)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)

            # ── attendance_daily_report (per-day detail, permanent) ──
            c.execute("""
                CREATE TABLE IF NOT EXISTS attendance_daily_report (
                    id                  INT AUTO_INCREMENT PRIMARY KEY,
                    pin_number          VARCHAR(20)  NOT NULL,
                    student_name        VARCHAR(200),
                    college_name        VARCHAR(300),
                    college_short       VARCHAR(100),
                    branch              VARCHAR(200),
                    department          VARCHAR(200),
                    report_date         DATE         NOT NULL,
                    time_in             TIME,
                    time_out            TIME,
                    attendance_status   VARCHAR(50)  DEFAULT 'Absent',
                    attendance_type     VARCHAR(50),
                    photo_in_url        VARCHAR(500),
                    photo_out_url       VARCHAR(500),
                    working_hours       FLOAT        DEFAULT 0,
                    percentage_credit   FLOAT        DEFAULT 0,
                    total_working_days  INT          DEFAULT 0,
                    total_present_days  INT          DEFAULT 0,
                    cumulative_credit   FLOAT        DEFAULT 0,
                    attendance_pct      FLOAT        DEFAULT 0,
                    created_at          DATETIME     DEFAULT NOW(),
                    updated_at          DATETIME     DEFAULT NOW() ON UPDATE NOW(),
                    UNIQUE KEY uq_pin_date (pin_number, report_date),
                    INDEX idx_pin        (pin_number),
                    INDEX idx_date       (report_date),
                    INDEX idx_dept       (department)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)

            # ── locations ────────────────────────────────────────────
            c.execute("""
                CREATE TABLE IF NOT EXISTS locations (
                    id        INT AUTO_INCREMENT PRIMARY KEY,
                    name      VARCHAR(200) NOT NULL,
                    latitude  DOUBLE NOT NULL,
                    longitude DOUBLE NOT NULL,
                    radius_m  INT DEFAULT 300
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)

        conn.commit()

        with conn.cursor() as c:
            c.execute("SELECT COUNT(*) AS cnt FROM locations")
            if c.fetchone()["cnt"] == 0:
                c.executemany(
                    "INSERT INTO locations (name, latitude, longitude, radius_m) "
                    "VALUES (%s, %s, %s, %s)",
                    [(p["name"], p["lat"], p["lon"], MAX_DISTANCE_METERS) for p in ALLOWED_LOCATIONS],
                )

        conn.commit()
        log.info("Database initialised ✔")

    except Exception as e:
        log.error(f"DB init error: {e}")
        traceback.print_exc()
        raise
    finally:
        conn.close()


def _ensure_columns(cursor, table: str, columns: list):
    cursor.execute(f"SHOW COLUMNS FROM {table}")
    existing = {row["Field"].lower() for row in cursor.fetchall()}
    for col_name, col_def in columns:
        if col_name.lower() not in existing:
            try:
                cursor.execute(f"ALTER TABLE {table} ADD COLUMN {col_name} {col_def}")
                log.info(f"Migration: added column '{col_name}' to '{table}'")
            except Exception as e:
                log.warning(f"Could not add column '{col_name}' to '{table}': {e}")




# ══════════════════════════════════════════════════════════════════════
#  v5.0: STARTUP SYNC — rebuild attendance_report from attendance table
#  Ensures report is always current even after manual DB edits.
# ══════════════════════════════════════════════════════════════════════
def sync_attendance_report_on_startup():
    """Rebuild the attendance_report summary table from the attendance history."""
    try:
        conn = get_db()
        try:
            with conn.cursor() as c:
                # Total working days across ALL students
                c.execute("SELECT COUNT(DISTINCT att_date) AS wd FROM attendance")
                row = c.fetchone()
                total_working_days = int(row["wd"]) if row and row["wd"] else 0

                # All students
                c.execute("SELECT * FROM students_details ORDER BY student_name")
                students = c.fetchall()

            for s in students:
                pin = s["pin_number"]

                with conn.cursor() as c:
                    c.execute(
                        "SELECT COUNT(*) AS pd FROM attendance "
                        "WHERE pin_number=%s "
                        "  AND status IN ('Full Day','Half Day','Present In','Present Out')",
                        (pin,)
                    )
                    row = c.fetchone()
                    total_present = int(row["pd"]) if row else 0

                absent_days = max(0, total_working_days - total_present)
                pct = round((total_present / total_working_days) * 100, 1) \
                    if total_working_days > 0 else 0.0

                photo_url = get_student_photo_url(pin)

                with conn.cursor() as c:
                    c.execute("""
                        INSERT INTO attendance_report
                          (pin_number, student_name, college_name, college_short,
                           branch, department, course, photo_url,
                           total_days_present, absent_days, total_working_days,
                           attendance_percentage)
                        VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                        ON DUPLICATE KEY UPDATE
                          student_name        = VALUES(student_name),
                          college_name        = VALUES(college_name),
                          college_short       = VALUES(college_short),
                          branch              = VALUES(branch),
                          department          = VALUES(department),
                          course              = VALUES(course),
                          photo_url           = VALUES(photo_url),
                          total_days_present  = VALUES(total_days_present),
                          absent_days         = VALUES(absent_days),
                          total_working_days  = VALUES(total_working_days),
                          attendance_percentage = VALUES(attendance_percentage),
                          updated_at          = NOW()
                    """, (
                        pin,
                        s.get("student_name", ""),
                        s.get("college_name",  ""),
                        s.get("college_short", ""),
                        s.get("branch",        ""),
                        s.get("department",    ""),
                        s.get("course",        ""),
                        photo_url,
                        total_present,
                        absent_days,
                        total_working_days,
                        pct,
                    ))

            conn.commit()
            log.info(f"attendance_report synced on startup — {len(students)} students, "
                     f"{total_working_days} working days ✔")
        finally:
            conn.close()
    except Exception as e:
        log.error(f"sync_attendance_report_on_startup error: {e}")
        traceback.print_exc()


# Run startup sync in background thread


# ══════════════════════════════════════════════════════════════════════
#  LBPH MODEL
# ══════════════════════════════════════════════════════════════════════
recognizer    = cv2.face.LBPHFaceRecognizer_create()
face_cascade  = cv2.CascadeClassifier(CASCADE_PATH)
_model_loaded = False
_train_lock   = threading.Lock()


def load_model():
    global _model_loaded
    if os.path.exists(CLASSIFIER_PATH):
        try:
            recognizer.read(CLASSIFIER_PATH)
            _model_loaded = True
            log.info(f"LBPH model loaded ✔  ({CLASSIFIER_PATH})")
        except Exception as e:
            log.warning(f"LBPH model load failed: {e}")
    else:
        log.warning("classifier.xml not found – will auto-train if samples exist")

    if face_cascade.empty():
        log.error(f"Haar cascade failed to load: {CASCADE_PATH}")
    else:
        log.info(f"Haar cascade loaded ✔  ({CASCADE_PATH})")




# ══════════════════════════════════════════════════════════════════════
#  TRAINING
# ══════════════════════════════════════════════════════════════════════
def train_model_async(callback=None):
    def _train():
        global _model_loaded
        with _train_lock:
            log.info("▶ Training LBPH model …")
            faces, labels = [], []

            try:
                conn = get_db()
                try:
                    with conn.cursor() as c:
                        c.execute(
                            "SELECT pin_number, label FROM students_details "
                            "WHERE label IS NOT NULL"
                        )
                        students = c.fetchall()
                finally:
                    conn.close()
            except Exception as e:
                log.error(f"Training: DB error fetching students: {e}")
                if callback: callback(False)
                return

            for s in students:
                pin   = s["pin_number"]
                label = s["label"]
                if label is None: continue
                folder = os.path.join(DATA_DIR, str(pin))
                if not os.path.isdir(folder): continue

                for fname in sorted(os.listdir(folder)):
                    if not fname.lower().endswith((".jpg", ".jpeg", ".png")): continue
                    img_path = os.path.join(folder, fname)
                    img = cv2.imread(img_path, cv2.IMREAD_GRAYSCALE)
                    if img is None: continue

                    detected = face_cascade.detectMultiScale(
                        img, scaleFactor=1.1, minNeighbors=5, minSize=(50, 50)
                    )
                    if len(detected):
                        x, y, w, h = detected[0]
                        roi = cv2.resize(img[y:y+h, x:x+w], (200, 200))
                    else:
                        roi = cv2.resize(img, (200, 200))

                    faces.append(roi)
                    labels.append(int(label))

            if len(faces) < 2:
                log.warning(f"Training aborted – only {len(faces)} sample(s).")
                if callback: callback(False)
                return

            try:
                recognizer.train(faces, np.array(labels))
                recognizer.save(CLASSIFIER_PATH)
                _model_loaded = True
            except Exception as e:
                log.error(f"Training: LBPH train/save error: {e}")
                if callback: callback(False)
                return

            try:
                conn = get_db()
                try:
                    with conn.cursor() as c:
                        c.execute("UPDATE students_details SET trained=1 WHERE samples >= 10")
                    conn.commit()
                finally:
                    conn.close()
            except Exception as e:
                log.warning(f"Training: could not update trained flag: {e}")

            log.info(
                f"✔ Training complete — {len(faces)} samples, "
                f"{len(set(labels))} students."
            )
            if callback: callback(True)

    threading.Thread(target=_train, daemon=True).start()


def _startup_train():
    if not os.path.isdir(DATA_DIR): return
    subdirs = [d for d in os.listdir(DATA_DIR)
               if os.path.isdir(os.path.join(DATA_DIR, d))]
    has_samples = any(os.listdir(os.path.join(DATA_DIR, d)) for d in subdirs)
    if has_samples and not os.path.exists(CLASSIFIER_PATH):
        log.info("Startup: samples found but no classifier.xml — training now…")
        train_model_async()
    elif has_samples:
        log.info("Startup: classifier.xml exists — loading model…")
        load_model()





# ══════════════════════════════════════════════════════════════════════
#  AVATAR GENERATOR
# ══════════════════════════════════════════════════════════════════════
def _generate_avatar_jpeg(pin: str) -> bytes:
    img = np.full((200, 200, 3), (31, 58, 95), dtype=np.uint8)
    cv2.circle(img, (100, 80), 45, (100, 181, 246), -1)
    cv2.ellipse(img, (100, 185), (65, 40), 0, 180, 360, (100, 181, 246), -1)
    label = str(pin)[:2].upper()
    font  = cv2.FONT_HERSHEY_SIMPLEX
    (tw, th), _ = cv2.getTextSize(label, font, 1.2, 2)
    cv2.putText(img, label, (100 - tw // 2, 88 + th // 2),
                font, 1.2, (255, 255, 255), 2, cv2.LINE_AA)
    _, buf = cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, 85])
    return buf.tobytes()


# ══════════════════════════════════════════════════════════════════════
#  GEOFENCE HELPERS
# ══════════════════════════════════════════════════════════════════════
def haversine_meters(lat1, lon1, lat2, lon2):
    R  = 6_371_000
    p1 = math.radians(lat1); p2 = math.radians(lat2)
    dp = math.radians(lat2 - lat1); dl = math.radians(lon2 - lon1)
    a  = (math.sin(dp / 2) ** 2
          + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2)
    return 2 * R * math.atan2(math.sqrt(a), math.sqrt(1 - a))


def check_location(lat, lon):
    if lat == 0 and lon == 0:
        return True, "GPS unavailable", 0.0
    try:
        conn = get_db()
        try:
            with conn.cursor() as c:
                c.execute("SELECT name, latitude, longitude, radius_m FROM locations")
                db_locations = c.fetchall()
        finally:
            conn.close()
    except Exception:
        db_locations = [{"name": l["name"], "latitude": l["lat"],
                         "longitude": l["lon"], "radius_m": MAX_DISTANCE_METERS}
                        for l in ALLOWED_LOCATIONS]

    nearest_name = ""; nearest_dist = float("inf")
    for loc in db_locations:
        dist = haversine_meters(lat, lon, loc["latitude"], loc["longitude"])
        if dist < nearest_dist:
            nearest_dist = dist; nearest_name = loc["name"]
        if dist <= loc.get("radius_m", MAX_DISTANCE_METERS):
            return True, loc["name"], dist
    return False, nearest_name, nearest_dist


# ══════════════════════════════════════════════════════════════════════
#  EMAIL HELPERS
# ══════════════════════════════════════════════════════════════════════
def send_email_async(to_email: str, subject: str, body_html: str):
    if not SENDER_EMAIL or not SENDER_PASSWORD:
        return
    def _send():
        try:
            msg            = MIMEMultipart("alternative")
            msg["Subject"] = subject
            msg["From"]    = SENDER_EMAIL
            msg["To"]      = to_email
            msg.attach(MIMEText(body_html, "html"))
            with smtplib.SMTP("smtp.gmail.com", 587, timeout=20) as srv:
                srv.ehlo(); srv.starttls()
                srv.login(SENDER_EMAIL, SENDER_PASSWORD)
                srv.sendmail(SENDER_EMAIL, to_email, msg.as_string())
            log.info(f"✉  Email sent → {to_email}")
        except Exception as e:
            log.warning(f"Email failed to {to_email}: {e}")
    threading.Thread(target=_send, daemon=True).start()


def _color_for_status(status: str) -> str:
    return {"Present In":  "#22c55e", "Present Out": "#3b82f6",
            "Half Day": "#f59e0b", "Full Day": "#22c55e",
            "Absent": "#ef4444"}.get(status, "#6b7280")


def build_attendance_email(name, pin, college, dept,
                           status, att_type, date_str, time_str):
    color = _color_for_status(status)
    rows  = ""
    for i, (k, v) in enumerate([
        ("PIN Number", pin), ("College", college), ("Department", dept),
        ("Date", date_str), ("Time", time_str), ("Mark Type", att_type),
        ("Status", f'<span style="color:{color};font-weight:bold">{status}</span>'),
    ]):
        bg = "#f9fafb" if i % 2 == 0 else "#ffffff"
        rows += (f"<tr style='background:{bg}'>"
                 f"<td style='padding:10px 14px;border:1px solid #e5e7eb;"
                 f"font-weight:bold;color:#374151;width:40%'>{k}</td>"
                 f"<td style='padding:10px 14px;border:1px solid #e5e7eb;"
                 f"color:#111'>{v}</td></tr>")
    return f"""
    <div style="font-family:Arial,sans-serif;max-width:620px;margin:auto;
                border:1px solid #e5e7eb;border-radius:14px;overflow:hidden">
      <div style="background:{color};padding:28px;text-align:center">
        <h1 style="color:#fff;margin:0;font-size:26px">✅ Attendance Recorded</h1>
      </div>
      <div style="padding:28px;background:#fff">
        <p style="font-size:16px;color:#111">Dear <strong>{name}</strong>,</p>
        <p style="color:#555">Your attendance has been successfully recorded:</p>
        <table style="width:100%;border-collapse:collapse;margin-top:16px;
                      font-size:14px">{rows}</table>
      </div>
      <div style="background:#f3f4f6;padding:14px;text-align:center;
                  font-size:12px;color:#6b7280">
        AI Face Attendance System — Automated Notification<br>
        <em>Do not reply to this email.</em>
      </div>
    </div>"""


def build_individual_report_email(student, records):
    rows = ""
    for i, r in enumerate(records):
        bg = "#f9fafb" if i % 2 == 0 else "#ffffff"
        rows += (f"<tr style='background:{bg}'>"
                 f"<td style='padding:8px;border:1px solid #e5e7eb'>{r.get('att_date', '')}</td>"
                 f"<td style='padding:8px;border:1px solid #e5e7eb'>{str(r.get('time_in', '')) or '—'}</td>"
                 f"<td style='padding:8px;border:1px solid #e5e7eb'>{str(r.get('time_out', '')) or '—'}</td>"
                 f"<td style='padding:8px;border:1px solid #e5e7eb'>{r.get('status', '')}</td>"
                 f"<td style='padding:8px;border:1px solid #e5e7eb;text-align:center'>"
                 f"{r.get('percentage_credit', 0)}</td></tr>")
    return f"""
    <div style="font-family:Arial,sans-serif;max-width:700px;margin:auto">
      <h2 style="color:#1e3a5f">Attendance Report</h2>
      <p><strong>Name:</strong> {student['student_name']} &nbsp;|&nbsp;
         <strong>PIN:</strong> {student['pin_number']}<br>
         <strong>College:</strong> {student['college_name']} &nbsp;|&nbsp;
         <strong>Dept:</strong> {student['department']}</p>
      <table style="width:100%;border-collapse:collapse;font-size:13px">
        <tr style="background:#1e3a5f;color:#fff">
          <th style="padding:10px;border:1px solid #e5e7eb">Date</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Time In</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Time Out</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Status</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Credit</th>
        </tr>{rows}
      </table>
    </div>"""


# ══════════════════════════════════════════════════════════════════════
#  MISC HELPERS
# ══════════════════════════════════════════════════════════════════════
def generate_pin():
    conn = get_db()
    try:
        for _ in range(100):
            pin = str(random.randint(100000, 999999))
            with conn.cursor() as c:
                c.execute("SELECT 1 FROM students_details WHERE pin_number=%s", (pin,))
                if not c.fetchone():
                    return pin
        raise RuntimeError("Could not generate unique PIN after 100 attempts")
    finally:
        conn.close()


def get_next_label():
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT MAX(label) AS ml FROM students_details")
            row = c.fetchone()
            return (row["ml"] or 0) + 1
    finally:
        conn.close()


def decode_image(raw_bytes):
    arr = np.frombuffer(raw_bytes, np.uint8)
    return cv2.imdecode(arr, cv2.IMREAD_COLOR)


def detect_faces(gray_img):
    return face_cascade.detectMultiScale(
        gray_img, scaleFactor=1.1, minNeighbors=5, minSize=(50, 50))


def get_student_photo_url(pin: str) -> str:
    return f"/student_photo/{pin}"


def get_capture_photo_url(pin: str, photo_path: str) -> str:
    if not photo_path:
        return ""
    try:
        fname = os.path.basename(photo_path)
        return f"/capture_photo/{pin}/{fname}"
    except Exception:
        return ""


def _safe_row(row: dict) -> dict:
    result = {}
    for k, v in row.items():
        if isinstance(v, datetime):
            result[k] = v.strftime("%Y-%m-%d %H:%M:%S")
        elif isinstance(v, date):
            result[k] = v.strftime("%Y-%m-%d")
        elif hasattr(v, "total_seconds"):
            total = int(v.total_seconds())
            h, rem = divmod(total, 3600); m, s = divmod(rem, 60)
            result[k] = f"{h:02d}:{m:02d}:{s:02d}"
        elif isinstance(v, (int, float, type(None), bool)):
            result[k] = v
        else:
            result[k] = str(v)
    return result


def _time_in_to_datetime(date_str: str, time_in_val) -> datetime:
    if isinstance(time_in_val, timedelta):
        base = datetime.strptime(date_str, "%Y-%m-%d")
        return base + time_in_val
    if isinstance(time_in_val, str):
        return datetime.strptime(f"{date_str} {time_in_val}", "%Y-%m-%d %H:%M:%S")
    return datetime.strptime(
        f"{date_str} {time_in_val.strftime('%H:%M:%S')}", "%Y-%m-%d %H:%M:%S")


def save_capture_photo(photo_b64: str, pin: str, date_str: str, time_str: str):
    """
    Saves base64-encoded photo to data/captures/<pin>/<date>_<time>.jpg
    Returns the full disk path, or None on failure.
    """
    if not photo_b64:
        return None
    try:
        folder    = os.path.join(CAPTURES_DIR, str(pin))
        os.makedirs(folder, exist_ok=True)
        safe_time = time_str.replace(":", "-")
        path      = os.path.join(folder, f"{date_str}_{safe_time}.jpg")
        raw = base64.b64decode(photo_b64)
        with open(path, "wb") as f:
            f.write(raw)
        log.info(f"Capture photo saved → {path}")
        return path
    except Exception as e:
        log.warning(f"Failed to save capture photo for PIN {pin}: {e}")
        return None


def _get_latest_capture_path(pin: str) -> str:
    folder = os.path.join(CAPTURES_DIR, str(pin))
    if not os.path.isdir(folder):
        return ""
    files = sorted(
        [f for f in os.listdir(folder)
         if f.lower().endswith((".jpg", ".jpeg", ".png"))],
        reverse=True
    )
    return os.path.join(folder, files[0]) if files else ""


# ══════════════════════════════════════════════════════════════════════
#  v5.0: TODAY ATTENDANCE UPSERT
#  Writes/updates today_attendance table on every mark.
#  Automatically handles Present In → Present Out flow.
# ══════════════════════════════════════════════════════════════════════
def upsert_today_attendance(pin: str, student: dict, status: str,
                             date_str: str, time_str: str, photo_path: str):
    """
    INSERT or UPDATE today_attendance for PIN + today's date.
    Present In  → INSERT new row
    Present Out → UPDATE existing row with time_out, updated status
    """
    try:
        conn = get_db()
        try:
            capture_url   = get_capture_photo_url(pin, photo_path) if photo_path else ""
            student_photo = get_student_photo_url(pin)

            with conn.cursor() as c:
                c.execute(
                    "SELECT id, time_in FROM today_attendance "
                    "WHERE pin_number=%s AND attendance_date=%s",
                    (pin, date_str)
                )
                existing = c.fetchone()

            if existing is None:
                # First scan — Present In
                with conn.cursor() as c:
                    c.execute("""
                        INSERT INTO today_attendance
                          (pin_number, student_name, college_name, college_short,
                           branch, department, course,
                           attendance_date, attendance_status,
                           time_in, marked_time,
                           captured_photo, captured_photo_url, student_photo_url)
                        VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                    """, (
                        pin,
                        student.get("student_name", ""),
                        student.get("college_name",  ""),
                        student.get("college_short", ""),
                        student.get("branch",        ""),
                        student.get("department",    ""),
                        student.get("course",        ""),
                        date_str,
                        status,
                        time_str,
                        time_str,
                        photo_path or "",
                        capture_url,
                        student_photo,
                    ))
            else:
                # Second scan — Present Out / Full Day / Half Day
                with conn.cursor() as c:
                    c.execute("""
                        UPDATE today_attendance
                        SET time_out           = %s,
                            marked_time        = %s,
                            attendance_status  = %s,
                            captured_photo     = %s,
                            captured_photo_url = %s,
                            updated_at         = NOW()
                        WHERE pin_number=%s AND attendance_date=%s
                    """, (
                        time_str,
                        time_str,
                        status,
                        photo_path or "",
                        capture_url,
                        pin,
                        date_str,
                    ))

            conn.commit()
            log.info(f"today_attendance upserted — PIN={pin} date={date_str} status={status}")
        finally:
            conn.close()
    except Exception as e:
        log.error(f"upsert_today_attendance failed for PIN {pin}: {e}")
        traceback.print_exc()


# ══════════════════════════════════════════════════════════════════════
#  v5.0: ATTENDANCE REPORT UPSERT (permanent summary per student)
# ══════════════════════════════════════════════════════════════════════
def upsert_attendance_report_summary(pin: str, student: dict,
                                      status: str, date_str: str):
    """
    Update the attendance_report table (one row per student).
    Recalculates present days, absent days, and attendance percentage.
    """
    try:
        conn = get_db()
        try:
            with conn.cursor() as c:
                # Total working days (distinct days with any attendance)
                c.execute("SELECT COUNT(DISTINCT att_date) AS wd FROM attendance")
                row = c.fetchone()
                total_working_days = int(row["wd"]) if row and row["wd"] else 1

                # Present days for this student
                c.execute(
                    "SELECT COUNT(*) AS pd FROM attendance "
                    "WHERE pin_number=%s "
                    "  AND status IN ('Full Day','Half Day','Present In','Present Out')",
                    (pin,)
                )
                row = c.fetchone()
                total_present = int(row["pd"]) if row else 0

            absent_days = max(0, total_working_days - total_present)
            pct = round((total_present / total_working_days) * 100, 1) \
                if total_working_days > 0 else 0.0

            photo_url = get_student_photo_url(pin)

            with conn.cursor() as c:
                c.execute("""
                    INSERT INTO attendance_report
                      (pin_number, student_name, college_name, college_short,
                       branch, department, course, photo_url,
                       total_days_present, absent_days, total_working_days,
                       attendance_percentage, last_attendance_date, last_status)
                    VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                    ON DUPLICATE KEY UPDATE
                      student_name          = VALUES(student_name),
                      college_name          = VALUES(college_name),
                      college_short         = VALUES(college_short),
                      branch                = VALUES(branch),
                      department            = VALUES(department),
                      course                = VALUES(course),
                      photo_url             = VALUES(photo_url),
                      total_days_present    = VALUES(total_days_present),
                      absent_days           = VALUES(absent_days),
                      total_working_days    = VALUES(total_working_days),
                      attendance_percentage = VALUES(attendance_percentage),
                      last_attendance_date  = VALUES(last_attendance_date),
                      last_status           = VALUES(last_status),
                      updated_at            = NOW()
                """, (
                    pin,
                    student.get("student_name", ""),
                    student.get("college_name",  ""),
                    student.get("college_short", ""),
                    student.get("branch",        ""),
                    student.get("department",    ""),
                    student.get("course",        ""),
                    photo_url,
                    total_present,
                    absent_days,
                    total_working_days,
                    pct,
                    date_str,
                    status,
                ))

            conn.commit()
            log.info(
                f"attendance_report updated — PIN={pin} "
                f"present={total_present} wd={total_working_days} pct={pct}%"
            )
        finally:
            conn.close()
    except Exception as e:
        log.error(f"upsert_attendance_report_summary failed for PIN {pin}: {e}")
        traceback.print_exc()


# ══════════════════════════════════════════════════════════════════════
#  v5.0: DAILY REPORT UPSERT (per-student per-day permanent detail)
# ══════════════════════════════════════════════════════════════════════
def upsert_attendance_daily_report(pin: str, student: dict, status: str, att_type: str,
                                    date_str: str, time_str: str, photo_path: str):
    """
    Upsert attendance_daily_report — one row per student per day with full details.
    """
    try:
        conn = get_db()
        try:
            with conn.cursor() as c:
                c.execute(
                    "SELECT COUNT(DISTINCT att_date) AS wd FROM attendance"
                )
                row = c.fetchone()
                total_working_days = int(row["wd"]) if row and row["wd"] else 1

                c.execute(
                    "SELECT COUNT(*) AS pd FROM attendance "
                    "WHERE pin_number=%s "
                    "  AND status IN ('Full Day','Half Day','Present In','Present Out')",
                    (pin,)
                )
                row = c.fetchone()
                total_present_days = int(row["pd"]) if row else 0

                c.execute(
                    "SELECT COALESCE(SUM(percentage_credit),0) AS sc "
                    "FROM attendance WHERE pin_number=%s",
                    (pin,)
                )
                row = c.fetchone()
                cumulative_credit = float(row["sc"]) if row else 0.0

                att_pct = round(
                    (cumulative_credit / total_working_days) * 100, 1
                ) if total_working_days > 0 else 0.0

                photo_url = get_capture_photo_url(pin, photo_path) if photo_path else ""

                c.execute(
                    "SELECT percentage_credit FROM attendance "
                    "WHERE pin_number=%s AND att_date=%s",
                    (pin, date_str)
                )
                att_row = c.fetchone()
                day_credit = float(att_row["percentage_credit"]) if att_row else PRESENT_ONLY_CREDIT

                c.execute(
                    "SELECT id, time_in, photo_in_url "
                    "FROM attendance_daily_report "
                    "WHERE pin_number=%s AND report_date=%s",
                    (pin, date_str)
                )
                existing = c.fetchone()

            if existing is None:
                with conn.cursor() as c:
                    c.execute("""
                        INSERT INTO attendance_daily_report
                          (pin_number, student_name, college_name, college_short,
                           branch, department,
                           report_date, time_in,
                           attendance_status, attendance_type,
                           photo_in_url,
                           percentage_credit,
                           total_working_days, total_present_days,
                           cumulative_credit, attendance_pct)
                        VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                    """, (
                        pin,
                        student.get("student_name", ""),
                        student.get("college_name",  ""),
                        student.get("college_short", ""),
                        student.get("branch",        ""),
                        student.get("department",    ""),
                        date_str, time_str,
                        status, att_type,
                        photo_url,
                        day_credit,
                        total_working_days, total_present_days,
                        cumulative_credit, att_pct,
                    ))
            else:
                working_hours = 0.0
                try:
                    time_in_dt  = _time_in_to_datetime(date_str, existing["time_in"])
                    time_out_dt = datetime.strptime(
                        f"{date_str} {time_str}", "%Y-%m-%d %H:%M:%S"
                    )
                    working_hours = round(
                        (time_out_dt - time_in_dt).total_seconds() / 3600, 2
                    )
                except Exception as e:
                    log.warning(f"working_hours calc error for {pin}: {e}")

                with conn.cursor() as c:
                    c.execute("""
                        UPDATE attendance_daily_report
                        SET time_out            = %s,
                            attendance_status   = %s,
                            attendance_type     = %s,
                            photo_out_url       = %s,
                            working_hours       = %s,
                            percentage_credit   = %s,
                            total_working_days  = %s,
                            total_present_days  = %s,
                            cumulative_credit   = %s,
                            attendance_pct      = %s,
                            updated_at          = NOW()
                        WHERE pin_number=%s AND report_date=%s
                    """, (
                        time_str,
                        status, att_type,
                        photo_url,
                        working_hours,
                        day_credit,
                        total_working_days, total_present_days,
                        cumulative_credit, att_pct,
                        pin, date_str,
                    ))

            conn.commit()
            log.info(f"attendance_daily_report upserted — PIN={pin} date={date_str}")
        finally:
            conn.close()
    except Exception as e:
        log.error(f"upsert_attendance_daily_report failed for PIN {pin}: {e}")
        traceback.print_exc()


# ══════════════════════════════════════════════════════════════════════
#  v5.0: AUTO RESET today_attendance EVERY 24 HOURS
# ══════════════════════════════════════════════════════════════════════
def _schedule_daily_reset():
    """Background thread that purges today_attendance rows older than today."""
    while True:
        try:
            now  = datetime.now()
            today_str = now.strftime("%Y-%m-%d")
            conn = get_db()
            try:
                with conn.cursor() as c:
                    c.execute(
                        "DELETE FROM today_attendance WHERE attendance_date < %s",
                        (today_str,)
                    )
                    deleted = c.rowcount
                conn.commit()
                if deleted:
                    log.info(f"Daily reset: removed {deleted} old today_attendance rows")
            finally:
                conn.close()
        except Exception as e:
            log.warning(f"Daily reset error: {e}")

        # Sleep until next midnight + 1 minute
        now = datetime.now()
        tomorrow = (now + timedelta(days=1)).replace(hour=0, minute=1, second=0, microsecond=0)
        sleep_secs = (tomorrow - now).total_seconds()
        time.sleep(max(sleep_secs, 60))




# ══════════════════════════════════════════════════════════════════════
#  ROUTES
# ══════════════════════════════════════════════════════════════════════

@app.route("/", methods=["GET"])
@app.route("/health", methods=["GET"])
def home():
    return jsonify({
        "app":          "AI Face Attendance System",
        "version":      "5.0",
        "status":       "running",
        "model_loaded": _model_loaded,
        "time":         datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
    })


@app.route("/ping", methods=["GET"])
def ping():
    return jsonify({"status": "success", "message": "pong",
                    "time": datetime.now().strftime("%Y-%m-%d %H:%M:%S")})


# ══════════════════════════════════════════════════════════════════════
#  PHOTO ENDPOINTS
# ══════════════════════════════════════════════════════════════════════

@app.route("/student_photo/<pin>", methods=["GET"])
def student_photo(pin):
    for ext in (".jpg", ".jpeg", ".png", ".JPG", ".JPEG", ".PNG"):
        path = os.path.join(PHOTOS_DIR, f"{pin}{ext}")
        if os.path.exists(path):
            return send_file(path, mimetype="image/jpeg",
                             headers={"Cache-Control": "no-cache, no-store"})
    try:
        avatar_bytes = _generate_avatar_jpeg(pin)
        return Response(avatar_bytes, mimetype="image/jpeg",
                        headers={"Cache-Control": "no-store"})
    except Exception as e:
        log.warning(f"Avatar generation failed for {pin}: {e}")
        return jsonify({"status": "error", "message": "No photo found"}), 404


@app.route("/capture_photo/<pin>/<filename>", methods=["GET"])
def capture_photo(pin, filename):
    safe_name = os.path.basename(filename)
    path      = os.path.join(CAPTURES_DIR, str(pin), safe_name)
    if os.path.exists(path):
        return send_file(path, mimetype="image/jpeg",
                         headers={"Cache-Control": "no-cache"})
    return student_photo(pin)


@app.route("/latest_capture/<pin>", methods=["GET"])
def latest_capture(pin):
    latest = _get_latest_capture_path(pin)
    if latest and os.path.exists(latest):
        return send_file(latest, mimetype="image/jpeg",
                         headers={"Cache-Control": "no-cache"})
    return student_photo(pin)


# ══════════════════════════════════════════════════════════════════════
#  AUTH
# ══════════════════════════════════════════════════════════════════════

@app.route("/login", methods=["POST"])
def login():
    data     = request.get_json(force=True) or {}
    login_id = data.get("login_id", "").strip()
    password = data.get("password", "").strip()

    if not login_id or not password:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "Login ID and password required"}), 400

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM admins WHERE login_id=%s", (login_id,))
            admin = c.fetchone()
    finally:
        conn.close()

    if admin and check_password_hash(admin["password"], password):
        return jsonify({"status": "success", "message": "Login successful",
                        "token": signer.dumps(login_id),
                        "name": admin["name"], "email": admin["email"]})
    return jsonify({"status": "error", "title": "Login Failed",
                    "message": "Invalid credentials"}), 401


@app.route("/create_account", methods=["POST"])
def create_account():
    if os.getenv("ALLOW_OPERATOR_SIGNUP", "0") != "1":
        return jsonify(status="error", message="Local operator signup is disabled."), 403
    data     = request.get_json(force=True) or {}
    login_id = data.get("login_id", "").strip()
    password = data.get("password", "").strip()
    name     = data.get("name",     "").strip()
    email    = data.get("email",    "").strip()

    if not login_id or not password:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "Login ID and password are required"}), 400

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("INSERT INTO admins (login_id, password, name, email) "
                      "VALUES (%s, %s, %s, %s)", (login_id, generate_password_hash(password), name, email))
        conn.commit()
        return jsonify({"status": "success", "message": "Account created successfully"})
    except pymysql.err.IntegrityError:
        return jsonify({"status": "error", "title": "Duplicate",
                        "message": "Login ID already exists"}), 409
    finally:
        conn.close()


# ══════════════════════════════════════════════════════════════════════
#  STUDENT MANAGEMENT
# ══════════════════════════════════════════════════════════════════════

@app.route("/register_student", methods=["POST"])
def register_student():
    data = request.get_json(force=True) or {}
    for field in ["name", "college", "department"]:
        if not data.get(field, "").strip():
            return jsonify({"status": "error", "title": "Validation Error",
                            "message": f"Field '{field}' is required"}), 400

    try:
        pin   = generate_pin()
        label = get_next_label()
    except Exception as e:
        return jsonify({"status": "error", "title": "Error", "message": str(e)}), 500

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("""
                INSERT INTO students_details
                  (pin_number, label, student_name, college_name,
                   college_short, branch, department, course,
                   semester, year, gender, phone, email, dob, address)
                VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
            """, (
                pin, label,
                data.get("name",          "").strip(),
                data.get("college",       "").strip(),
                data.get("college_short", data.get("college_name", "")).strip(),
                data.get("branch",        "").strip(),
                data.get("department",    "").strip(),
                data.get("course",        ""),
                data.get("semester",      ""),
                data.get("year",          ""),
                data.get("gender",        ""),
                data.get("phone",         ""),
                data.get("email",         ""),
                data.get("dob",           ""),
                data.get("address",       ""),
            ))
        conn.commit()
    except pymysql.err.IntegrityError as e:
        return jsonify({"status": "error", "title": "Duplicate",
                        "message": str(e)}), 409
    except Exception as e:
        return jsonify({"status": "error", "title": "Database Error",
                        "message": str(e)}), 500
    finally:
        conn.close()

    os.makedirs(os.path.join(DATA_DIR, str(pin)), exist_ok=True)
    log.info(f"New student registered — PIN={pin}, label={label}")
    train_model_async()

    return jsonify({"status": "success",
                    "message": "Student registered successfully!",
                    "pin": pin, "label": label})


@app.route("/update_student", methods=["PUT", "POST"])
def update_student():
    data = request.get_json(force=True) or {}
    pin  = data.get("pin", "").strip()
    if not pin:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "PIN is required"}), 400

    updatable = ["student_name", "college_name", "college_short", "branch",
                 "department", "course", "semester", "year",
                 "gender", "phone", "email", "dob", "address"]
    sets = []; values = []
    for field in updatable:
        if field in data:
            sets.append(f"{field}=%s"); values.append(data[field])

    if not sets:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "No updatable fields provided"}), 400

    values.append(pin)
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute(f"UPDATE students_details SET {', '.join(sets)} WHERE pin_number=%s",
                      values)
            if c.rowcount == 0:
                return jsonify({"status": "error", "title": "Not Found",
                                "message": "Student not found"}), 404
        conn.commit()
        return jsonify({"status": "success", "message": "Student updated successfully"})
    finally:
        conn.close()


@app.route("/delete_student/<pin>", methods=["DELETE"])
def delete_student(pin):
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT 1 FROM students_details WHERE pin_number=%s", (pin,))
            if not c.fetchone():
                return jsonify({"status": "error", "title": "Not Found",
                                "message": "Student not found"}), 404
            c.execute("DELETE FROM attendance              WHERE pin_number=%s", (pin,))
            c.execute("DELETE FROM today_attendance        WHERE pin_number=%s", (pin,))
            c.execute("DELETE FROM attendance_report       WHERE pin_number=%s", (pin,))
            c.execute("DELETE FROM attendance_daily_report WHERE pin_number=%s", (pin,))
            c.execute("DELETE FROM students_details        WHERE pin_number=%s", (pin,))
        conn.commit()
    finally:
        conn.close()

    import shutil
    for folder in [os.path.join(DATA_DIR, str(pin)),
                   os.path.join(CAPTURES_DIR, str(pin))]:
        if os.path.isdir(folder):
            try: shutil.rmtree(folder)
            except Exception as e: log.warning(f"Could not remove {folder}: {e}")

    for ext in (".jpg", ".jpeg", ".png"):
        photo = os.path.join(PHOTOS_DIR, f"{pin}{ext}")
        if os.path.exists(photo):
            try: os.remove(photo)
            except Exception: pass

    train_model_async()
    return jsonify({"status": "success",
                    "message": f"Student {pin} deleted and model re-trained"})


@app.route("/students", methods=["GET"])
def list_students():
    page     = max(1, int(request.args.get("page",     1)))
    per_page = min(200, max(1, int(request.args.get("per_page", 50))))
    dept     = request.args.get("department", "").strip()
    offset   = (page - 1) * per_page

    conn = get_db()
    try:
        with conn.cursor() as c:
            if dept:
                c.execute("SELECT * FROM students_details WHERE department=%s "
                          "ORDER BY student_name LIMIT %s OFFSET %s",
                          (dept, per_page, offset))
            else:
                c.execute("SELECT * FROM students_details "
                          "ORDER BY student_name LIMIT %s OFFSET %s",
                          (per_page, offset))
            students = c.fetchall()
            c.execute("SELECT COUNT(*) AS cnt FROM students_details"
                      + (" WHERE department=%s" if dept else ""),
                      (dept,) if dept else ())
            total = c.fetchone()["cnt"]
    finally:
        conn.close()

    rows = []
    for s in students:
        r = _safe_row(s); r["photo_url"] = get_student_photo_url(s["pin_number"])
        rows.append(r)

    return jsonify({"status": "success", "total": total,
                    "page": page, "per_page": per_page, "data": rows})


@app.route("/students/search", methods=["GET"])
def search_students():
    q = request.args.get("q", "").strip()
    if not q:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "Query parameter 'q' is required"}), 400

    like = f"%{q}%"
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM students_details "
                      "WHERE student_name LIKE %s OR pin_number LIKE %s "
                      "   OR department LIKE %s OR college_name LIKE %s "
                      "   OR branch LIKE %s "
                      "ORDER BY student_name LIMIT 100",
                      (like, like, like, like, like))
            results = c.fetchall()
    finally:
        conn.close()

    rows = []
    for s in results:
        r = _safe_row(s); r["photo_url"] = get_student_photo_url(s["pin_number"])
        rows.append(r)

    return jsonify({"status": "success", "count": len(rows), "data": rows})


@app.route("/student/<pin>", methods=["GET"])
def student_detail(pin):
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM students_details WHERE pin_number=%s", (pin,))
            student = c.fetchone()
        if not student:
            return jsonify({"status": "error", "title": "Not Found",
                            "message": "Student not found"}), 404

        with conn.cursor() as c:
            c.execute("SELECT * FROM attendance "
                      "WHERE pin_number=%s ORDER BY att_date DESC LIMIT 60", (pin,))
            records = c.fetchall()
            c.execute("SELECT COUNT(DISTINCT att_date) AS wd FROM attendance")
            row = c.fetchone()
            working_days = row["wd"] if row["wd"] else 0

        total_credit = sum(r["percentage_credit"] for r in records)
        pct = round((total_credit / working_days) * 100, 1) if working_days > 0 else 0.0
    finally:
        conn.close()

    s = _safe_row(student); s["photo_url"] = get_student_photo_url(pin)
    return jsonify({
        "status":       "success",
        "student":      s,
        "records":      [_safe_row(r) for r in records],
        "present_days": sum(1 for r in records
                            if r["status"] in ("Full Day", "Half Day", "Present In")),
        "working_days": working_days,
        "percentage":   pct,
    })


@app.route("/verify_pin", methods=["POST"])
def verify_pin():
    data = request.get_json(force=True) or {}
    pin  = data.get("pin", "").strip()
    if not pin:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "PIN is required"}), 400

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT pin_number, student_name, college_name, college_short, "
                      "       branch, department, gender, email, trained "
                      "FROM students_details WHERE pin_number=%s", (pin,))
            student = c.fetchone()
    finally:
        conn.close()

    if not student:
        return jsonify({"status": "error", "title": "Not Found",
                        "message": "PIN not found. Please register first."}), 404

    s = _safe_row(student); s["photo_url"] = get_student_photo_url(pin)
    if not student["trained"]:
        return jsonify({"status": "warning",
                        "message": "Face model not trained for this student yet.",
                        "data": s})
    return jsonify({"status": "success", "data": s})


# ══════════════════════════════════════════════════════════════════════
#  FACE SAMPLE UPLOAD & TRAINING
# ══════════════════════════════════════════════════════════════════════

@app.route("/upload_sample", methods=["POST"])
def upload_sample():
    pin   = request.form.get("pin", "").strip()
    image = request.files.get("image")

    if not pin or not image:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "PIN and image required"}), 400

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT label, samples FROM students_details WHERE pin_number=%s", (pin,))
            student = c.fetchone()
    finally:
        conn.close()

    if not student:
        return jsonify({"status": "error", "title": "Not Found",
                        "message": "Student not found"}), 404

    raw = image.read()
    img = decode_image(raw)
    if img is None:
        return jsonify({"status": "error", "title": "Bad Image",
                        "message": "Invalid or corrupt image data"}), 400

    gray  = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    faces = detect_faces(gray)

    folder = os.path.join(DATA_DIR, str(pin))
    os.makedirs(folder, exist_ok=True)

    existing = len([f for f in os.listdir(folder)
                    if f.lower().endswith((".jpg", ".jpeg", ".png"))])

    face_found = len(faces) > 0
    if face_found:
        x, y, w, h = faces[0]
        roi_gray   = cv2.resize(gray[y:y+h, x:x+w], (200, 200))
    else:
        roi_gray = cv2.resize(gray, (200, 200))

    sample_path = os.path.join(folder, f"sample_{existing:04d}.jpg")
    cv2.imwrite(sample_path, roi_gray)
    new_count = existing + 1

    display_photo_saved = False
    display_photo_path  = os.path.join(PHOTOS_DIR, f"{pin}.jpg")

    if existing == 0 or not os.path.exists(display_photo_path):
        os.makedirs(PHOTOS_DIR, exist_ok=True)
        if face_found:
            x, y, w, h = faces[0]
            pad = 30
            x1 = max(0, x-pad); y1 = max(0, y-pad)
            x2 = min(img.shape[1], x+w+pad); y2 = min(img.shape[0], y+h+pad)
            colour_crop = img[y1:y2, x1:x2]
        else:
            colour_crop = img

        success = cv2.imwrite(display_photo_path, colour_crop)
        if success:
            display_photo_saved = True
            log.info(f"Display photo saved → {display_photo_path}")
            try:
                conn = get_db()
                try:
                    with conn.cursor() as c:
                        c.execute("UPDATE students_details SET photo_path=%s WHERE pin_number=%s",
                                  (display_photo_path, pin))
                    conn.commit()
                finally:
                    conn.close()
            except Exception as e:
                log.warning(f"Could not update photo_path for {pin}: {e}")

    trained_flag = 1 if new_count >= 10 else 0
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("UPDATE students_details SET samples=%s, trained=%s WHERE pin_number=%s",
                      (new_count, trained_flag, pin))
        conn.commit()
    finally:
        conn.close()

    if new_count >= 300:
        def _delayed_full():
            time.sleep(3); train_model_async()
        threading.Thread(target=_delayed_full, daemon=True).start()
    elif new_count % 50 == 0:
        train_model_async()
    elif new_count == 10:
        train_model_async()

    return jsonify({
        "status":        "success",
        "samples":       new_count,
        "face_found":    face_found,
        "display_photo": display_photo_saved,
        "photo_url":     get_student_photo_url(pin),
    })


@app.route("/train", methods=["POST"])
def train():
    train_model_async()
    return jsonify({"status": "success", "message": "Training started in background."})


# ══════════════════════════════════════════════════════════════════════
#  FACE RECOGNITION
# ══════════════════════════════════════════════════════════════════════

@app.route("/recognize", methods=["POST"])
def recognize():
    if not _model_loaded:
        return jsonify({"status": "error", "title": "Model Not Ready",
                        "message": "Model not trained yet. POST /train first."}), 503

    image = request.files.get("image")
    if not image:
        return jsonify({"status": "error", "title": "No Image",
                        "message": "No image provided"}), 400

    img = decode_image(image.read())
    if img is None:
        return jsonify({"status": "error", "title": "Bad Image",
                        "message": "Invalid image"}), 400

    gray  = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    faces = detect_faces(gray)
    if len(faces) == 0:
        return jsonify({"status": "error", "title": "No Face Detected",
                        "message": "No face detected in the image"})

    x, y, w, h = faces[0]
    roi         = cv2.resize(gray[y:y+h, x:x+w], (200, 200))
    label, dist = recognizer.predict(roi)

    SCALE      = 200.0
    confidence = int(max(0, min(100, (SCALE - dist) * 100.0 / SCALE)))
    log.info(f"Predict → label={label}  dist={dist:.1f}  conf={confidence}%")

    if confidence < CONFIDENCE_THRESHOLD:
        return jsonify({"status": "error", "title": "Not Recognised",
                        "message": f"Face not recognised (confidence {confidence}% < {CONFIDENCE_THRESHOLD}%)",
                        "confidence": confidence})

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM students_details WHERE label=%s", (label,))
            student = c.fetchone()
    finally:
        conn.close()

    if not student:
        return jsonify({"status": "error", "title": "Not Found",
                        "message": "Recognised label has no student record"})

    return jsonify({
        "status": "success",
        "data": {
            "pin":           student["pin_number"],
            "name":          student["student_name"],
            "college":       student["college_name"],
            "college_short": student.get("college_short", ""),
            "branch":        student.get("branch", ""),
            "department":    student["department"],
            "confidence":    confidence,
            "photo_url":     get_student_photo_url(student["pin_number"]),
        },
    })


# ══════════════════════════════════════════════════════════════════════
#  ATTENDANCE MARKING  — v5.0
#  Writes to: attendance (history) + today_attendance + attendance_report
#             + attendance_daily_report — ALL SIMULTANEOUSLY
# ══════════════════════════════════════════════════════════════════════

@app.route("/mark_attendance", methods=["POST"])
def mark_attendance():
    pin       = request.form.get("pin",       "").strip()
    photo_b64 = request.form.get("photo",     "")
    lat       = float(request.form.get("latitude",  0) or 0)
    lon       = float(request.form.get("longitude", 0) or 0)

    if not pin:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "PIN is required"}), 400

    now      = datetime.now()
    hour     = now.hour
    date_str = now.strftime("%Y-%m-%d")
    time_str = now.strftime("%H:%M:%S")

    if hour < ATTENDANCE_START_HOUR or hour >= ATTENDANCE_END_HOUR:
        return jsonify({"status": "error", "title": "Outside Allowed Hours",
                        "message": f"Attendance only allowed between "
                                   f"{ATTENDANCE_START_HOUR}:00 and {ATTENDANCE_END_HOUR}:00"})

    allowed, nearest_name, nearest_dist = check_location(lat, lon)
    if not allowed:
        move = max(0, round(nearest_dist - MAX_DISTANCE_METERS, 0))
        return jsonify({"status": "error", "title": "Location Restricted",
                        "message": f"You are outside the allowed campus area. "
                                   f"Move {move:.0f} m towards {nearest_name}.",
                        "nearest_location": nearest_name,
                        "distance_m": round(nearest_dist, 1)})

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM students_details WHERE pin_number=%s", (pin,))
            student = c.fetchone()
    finally:
        conn.close()

    if not student:
        return jsonify({"status": "error", "title": "Not Found",
                        "message": "Student PIN not found"}), 404

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM attendance WHERE pin_number=%s AND att_date=%s",
                      (pin, date_str))
            record = c.fetchone()
    finally:
        conn.close()

    # Save capture photo → data/captures/<pin>/<date>_<time>.jpg
    photo_path    = save_capture_photo(photo_b64, pin, date_str, time_str)
    student_photo = get_student_photo_url(pin)
    att_type = None; status = None; perc = 0.0

    if record is None:
        # ── First scan: Present In ────────────────────────────────────
        att_type = "Present In"; status = "Present In"; perc = PRESENT_ONLY_CREDIT
        conn = get_db()
        try:
            with conn.cursor() as c:
                c.execute("""
                    INSERT INTO attendance
                      (pin_number, student_name, college_name, college_short,
                       branch, department,
                       att_date, time_in, status, attendance_type,
                       photo_in_path, student_photo_url, percentage_credit)
                    VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                """, (pin, student["student_name"], student["college_name"],
                      student.get("college_short", ""), student.get("branch", ""),
                      student["department"], date_str, time_str,
                      status, att_type, photo_path, student_photo, perc))
            conn.commit()
            log.info(f"Attendance IN  — PIN={pin}  date={date_str}  time={time_str}")
        except Exception as e:
            return jsonify({"status": "error", "title": "Database Error",
                            "message": str(e)}), 500
        finally:
            conn.close()
    else:
        if record["time_out"] is not None:
            return jsonify({"status": "error", "title": "Already Marked",
                            "message": "Attendance already fully marked for today."})

        time_in_dt = _time_in_to_datetime(date_str, record["time_in"])
        gap_hrs    = (now - time_in_dt).total_seconds() / 3600

        if gap_hrs < HALF_DAY_MIN_HOURS:
            return jsonify({"status": "error", "title": "Too Early for Check-Out",
                            "message": f"Minimum {HALF_DAY_MIN_HOURS} h required. "
                                       f"Current gap: {gap_hrs:.1f} h.",
                            "gap_hours": round(gap_hrs, 2)})
        elif gap_hrs < FULL_DAY_HOURS:
            att_type = "Present Out"; status = "Half Day"; perc = 0.5
        else:
            att_type = "Present Out"; status = "Full Day"; perc = 1.0

        conn = get_db()
        try:
            with conn.cursor() as c:
                c.execute("""
                    UPDATE attendance
                    SET time_out=%s, status=%s, attendance_type=%s,
                        photo_out_path=%s, percentage_credit=%s
                    WHERE pin_number=%s AND att_date=%s
                """, (time_str, status, att_type, photo_path, perc, pin, date_str))
            conn.commit()
        except Exception as e:
            return jsonify({"status": "error", "title": "Database Error",
                            "message": str(e)}), 500
        finally:
            conn.close()

    # ── v5.0: Write to ALL tables simultaneously ──────────────────────
    # 1. today_attendance (daily, auto-reset)
    upsert_today_attendance(pin, student, status, date_str, time_str, photo_path)

    # 2. attendance_report (permanent summary per student)
    upsert_attendance_report_summary(pin, student, status, date_str)

    # 3. attendance_daily_report (permanent per-day detail)
    upsert_attendance_daily_report(pin, student, status, att_type,
                                    date_str, time_str, photo_path)

    # ── Email notification ────────────────────────────────────────────
    student_email = student.get("email", "")
    if student_email:
        html = build_attendance_email(
            name=student["student_name"], pin=student["pin_number"],
            college=student["college_name"], dept=student["department"],
            status=status, att_type=att_type,
            date_str=date_str, time_str=time_str)
        send_email_async(student_email, f"Attendance Marked – {date_str}", html)

    capture_url = get_capture_photo_url(pin, photo_path) if photo_path else ""

    return jsonify({
        "status": "success", "title": "Attendance Marked ✅",
        "data": {
            "name":              student["student_name"],
            "pin":               student["pin_number"],
            "college":           student["college_name"],
            "college_short":     student.get("college_short", ""),
            "branch":            student.get("branch", ""),
            "department":        student["department"],
            "date":              date_str,
            "time":              time_str,
            "attendance_status": status,
            "attendance_type":   att_type,
            "credit":            perc,
            "photo_url":         student_photo,
            "capture_photo_url": capture_url,
        },
    })


# ══════════════════════════════════════════════════════════════════════
#  v5.0: TODAY ATTENDANCE ENDPOINT
#  Reads from today_attendance table (not attendance).
#  Returns all students: those marked today + those absent.
# ══════════════════════════════════════════════════════════════════════

@app.route("/today_attendance", methods=["GET"])
def today_attendance():
    date_str    = datetime.now().strftime("%Y-%m-%d")
    dept_filter = request.args.get("department", "").strip()

    conn = get_db()
    try:
        # All students
        with conn.cursor() as c:
            c.execute("SELECT pin_number, student_name, college_name, "
                      "       college_short, department, branch, course "
                      "FROM students_details ORDER BY student_name")
            all_students = c.fetchall()

        # Today's attendance from today_attendance table
        with conn.cursor() as c:
            if dept_filter:
                c.execute("SELECT * FROM today_attendance "
                          "WHERE attendance_date=%s AND department=%s",
                          (date_str, dept_filter))
            else:
                c.execute("SELECT * FROM today_attendance WHERE attendance_date=%s",
                          (date_str,))
            att_records = c.fetchall()

        with conn.cursor() as c:
            c.execute("SELECT department, COUNT(*) AS cnt "
                      "FROM students_details GROUP BY department")
            strength = {r["department"]: r["cnt"] for r in c.fetchall()}

    finally:
        conn.close()

    att_by_pin = {r["pin_number"]: r for r in att_records}

    college_name = ""
    for s in all_students:
        if s.get("college_name"):
            college_name = s["college_name"]
            break

    by_dept: dict = {}
    for s in all_students:
        if dept_filter and s["department"] != dept_filter:
            continue
        d = s["department"] or "Unknown"
        if d not in by_dept:
            by_dept[d] = {"present_in": 0, "present_out": 0, "half": 0, "records": []}

        att = att_by_pin.get(s["pin_number"])
        if att:
            rec    = _safe_row(att)
            status = att["attendance_status"] or "Present In"

            # Build capture photo URL
            capture_url = att.get("captured_photo_url", "")
            if not capture_url and att.get("captured_photo"):
                capture_url = get_capture_photo_url(
                    s["pin_number"], att["captured_photo"]
                )
            if not capture_url:
                latest = _get_latest_capture_path(s["pin_number"])
                if latest:
                    capture_url = get_capture_photo_url(s["pin_number"], latest)

            rec["capture_photo_url"] = capture_url
            rec["student_photo_url"] = get_student_photo_url(s["pin_number"])
            rec.setdefault("college_name",  s.get("college_name",  ""))
            rec.setdefault("college_short", s.get("college_short", ""))

            # Marked time — prefer time_out (Present Out), else time_in
            time_out = rec.get("time_out", "")
            time_in  = rec.get("time_in",  "")
            rec["marked_time"] = time_out if time_out and time_out != "null" else time_in

            st = status.lower()
            if "full" in st:
                by_dept[d]["present_out"] += 1
            elif "half" in st:
                by_dept[d]["half"] += 1
            elif "out" in st:
                by_dept[d]["present_out"] += 1
            else:
                by_dept[d]["present_in"] += 1

            by_dept[d]["records"].append(rec)
        else:
            absent_rec = {
                "pin_number":        s["pin_number"],
                "student_name":      s["student_name"],
                "college_name":      s.get("college_name", ""),
                "college_short":     s.get("college_short", ""),
                "department":        d,
                "branch":            s.get("branch", ""),
                "course":            s.get("course", ""),
                "attendance_status": "Absent",
                "time_in":           "—",
                "time_out":          "—",
                "marked_time":       "—",
                "capture_photo_url": "",
                "student_photo_url": get_student_photo_url(s["pin_number"]),
            }
            by_dept[d]["records"].append(absent_rec)

    summary = []
    total_all = total_pres_in = total_pres_out = total_half = total_absent = 0

    for d, info in by_dept.items():
        total    = strength.get(d, len(info["records"]))
        pres_in  = info["present_in"]
        pres_out = info["present_out"]
        half     = info["half"]
        absent   = max(0, total - pres_in - pres_out - half)
        pct      = round(((pres_in + pres_out + half * 0.5) / total) * 100, 1) if total else 0.0

        summary.append({
            "department": d,
            "total":      total,
            "present_in": pres_in,
            "present_out": pres_out,
            "half_day":   half,
            "absent":     absent,
            "percentage": pct,
            "records":    info["records"],
        })

        total_all      += total
        total_pres_in  += pres_in
        total_pres_out += pres_out
        total_half     += half
        total_absent   += absent

    overall_pct = round(
        ((total_pres_in + total_pres_out + total_half * 0.5) / total_all) * 100, 1
    ) if total_all > 0 else 0.0

    # Flat list for Android all_students reference
    all_students_flat = []
    for s in all_students:
        pin = s["pin_number"]
        att = att_by_pin.get(pin)
        all_students_flat.append({
            "pin_number":   pin,
            "student_name": s["student_name"],
            "college_name": s.get("college_name", ""),
            "department":   s["department"] or "Unknown",
            "status": att["attendance_status"] if att else "Absent",
        })

    return jsonify({
        "status":        "success",
        "date":          date_str,
        "college_name":  college_name,
        "total":         total_all,
        "present_in":    total_pres_in,
        "present_out":   total_pres_out,
        "half_day":      total_half,
        "absent":        total_absent,
        "percentage":    overall_pct,
        "data":          summary,
        "all_students":  all_students_flat,
    })


# ══════════════════════════════════════════════════════════════════════
#  v5.0: MANUAL TODAY RESET  (admin utility)
# ══════════════════════════════════════════════════════════════════════

@app.route("/reset_today", methods=["POST"])
def reset_today():
    """Manually clear today_attendance for today (admin use)."""
    date_str = datetime.now().strftime("%Y-%m-%d")
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("DELETE FROM today_attendance WHERE attendance_date=%s", (date_str,))
            deleted = c.rowcount
        conn.commit()
        return jsonify({"status": "success",
                        "message": f"Cleared {deleted} today_attendance records for {date_str}"})
    finally:
        conn.close()


# ══════════════════════════════════════════════════════════════════════
#  v5.0: ATTENDANCE REPORT TABLE ROUTES
#  Now reads from attendance_report (permanent summary per student)
# ══════════════════════════════════════════════════════════════════════

@app.route("/report_table", methods=["GET"])
def report_table():
    """
    GET /report_table?page=1&per_page=50&department=CSE
    Returns paginated rows from attendance_report with full details.
    Includes absent_days, total_working_days, attendance_percentage.
    """
    page       = max(1, int(request.args.get("page",     1)))
    per_page   = min(200, max(1, int(request.args.get("per_page", 50))))
    dept       = request.args.get("department", "").strip()
    offset     = (page - 1) * per_page

    conditions = []; params = []
    if dept:
        conditions.append("department=%s"); params.append(dept)

    where = ("WHERE " + " AND ".join(conditions)) if conditions else ""

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute(f"SELECT * FROM attendance_report {where} "
                      f"ORDER BY student_name "
                      f"LIMIT %s OFFSET %s",
                      params + [per_page, offset])
            records = c.fetchall()
            c.execute(f"SELECT COUNT(*) AS cnt FROM attendance_report {where}", params)
            total = c.fetchone()["cnt"]
    finally:
        conn.close()

    rows = []
    for r in records:
        row = _safe_row(r)
        row["profile_photo_url"] = get_student_photo_url(r["pin_number"])
        rows.append(row)

    return jsonify({
        "status":   "success",
        "total":    total,
        "page":     page,
        "per_page": per_page,
        "data":     rows,
    })


@app.route("/report_table/<pin>", methods=["GET"])
def report_table_student(pin):
    """
    GET /report_table/<pin>
    Returns attendance_report summary + full daily history for a student.
    """
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM students_details WHERE pin_number=%s", (pin,))
            student = c.fetchone()
        if not student:
            return jsonify({"status": "error", "title": "Not Found",
                            "message": "Student not found"}), 404

        with conn.cursor() as c:
            c.execute("SELECT * FROM attendance_report WHERE pin_number=%s", (pin,))
            summary = c.fetchone()

        with conn.cursor() as c:
            c.execute("SELECT * FROM attendance_daily_report "
                      "WHERE pin_number=%s ORDER BY report_date DESC", (pin,))
            daily_records = c.fetchall()

    finally:
        conn.close()

    s = _safe_row(student)
    s["photo_url"] = get_student_photo_url(pin)

    sum_data = _safe_row(summary) if summary else {
        "total_days_present": 0, "absent_days": 0,
        "total_working_days": 0, "attendance_percentage": 0.0
    }

    return jsonify({
        "status":            "success",
        "student":           s,
        "summary":           sum_data,
        "total_working_days": sum_data.get("total_working_days", 0),
        "total_present_days": sum_data.get("total_days_present", 0),
        "absent_days":        sum_data.get("absent_days", 0),
        "attendance_pct":     sum_data.get("attendance_percentage", 0.0),
        "records":            [_safe_row(r) for r in daily_records],
    })


@app.route("/report_summary", methods=["GET"])
def report_summary():
    """
    GET /report_summary
    Returns attendance_report for all students (one row per student).
    Used for dashboards showing each student's current attendance percentage.
    Includes students with zero attendance.
    """
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM attendance_report ORDER BY student_name")
            report_rows = c.fetchall()

            c.execute("""
                SELECT pin_number, student_name, college_name, college_short,
                       branch, department, course
                FROM students_details
                WHERE pin_number NOT IN (
                    SELECT DISTINCT pin_number FROM attendance_report
                )
                ORDER BY student_name
            """)
            no_records = c.fetchall()
    finally:
        conn.close()

    result = []
    for r in report_rows:
        row = _safe_row(r)
        row["profile_photo_url"] = get_student_photo_url(r["pin_number"])
        result.append(row)

    for s in no_records:
        result.append({
            "pin_number":          s["pin_number"],
            "student_name":        s["student_name"],
            "college_name":        s.get("college_name",  ""),
            "college_short":       s.get("college_short", ""),
            "branch":              s.get("branch",        ""),
            "department":          s.get("department",    ""),
            "course":              s.get("course",        ""),
            "total_days_present":  0,
            "absent_days":         0,
            "total_working_days":  0,
            "attendance_percentage": 0.0,
            "profile_photo_url":   get_student_photo_url(s["pin_number"]),
        })

    return jsonify({
        "status": "success",
        "count":  len(result),
        "data":   result,
    })


# ══════════════════════════════════════════════════════════════════════
#  ORIGINAL ATTENDANCE REPORT (legacy endpoint, kept for compatibility)
# ══════════════════════════════════════════════════════════════════════

@app.route("/attendance_report", methods=["GET"])
def attendance_report():
    """Legacy endpoint — reads from attendance_report table for speed."""
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM attendance_report ORDER BY student_name")
            report_rows = c.fetchall()

            # Students not yet in report
            c.execute("""
                SELECT * FROM students_details
                WHERE pin_number NOT IN (
                    SELECT pin_number FROM attendance_report
                )
                ORDER BY student_name
            """)
            missing_students = c.fetchall()

    finally:
        conn.close()

    result = []

    for r in report_rows:
        result.append({
            "pin":           r["pin_number"],
            "name":          r["student_name"]  or "",
            "college":       r["college_name"]  or "",
            "college_short": r.get("college_short", "") or "",
            "branch":        r.get("branch",     "") or "",
            "department":    r.get("department", "") or "",
            "course":        r.get("course",     "") or "",
            "present_days":  r["total_days_present"],
            "absent_days":   r["absent_days"],
            "total_days":    r["total_working_days"],
            "percentage":    r["attendance_percentage"],
            "recent_status": r.get("last_status", "Absent") or "Absent",
            "photo_url":     get_student_photo_url(r["pin_number"]),
            "records":       [],   # lightweight; use /report_table/<pin> for detail
        })

    for s in missing_students:
        result.append({
            "pin":           s["pin_number"],
            "name":          s["student_name"]  or "",
            "college":       s["college_name"]  or "",
            "college_short": s.get("college_short", "") or "",
            "branch":        s.get("branch",     "") or "",
            "department":    s.get("department", "") or "",
            "course":        s.get("course",     "") or "",
            "present_days":  0,
            "absent_days":   0,
            "total_days":    0,
            "percentage":    0.0,
            "recent_status": "Absent",
            "photo_url":     get_student_photo_url(s["pin_number"]),
            "records":       [],
        })

    return jsonify({"status": "success", "data": result})


@app.route("/attendance_history/<pin>", methods=["GET"])
def attendance_history(pin):
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT 1 FROM students_details WHERE pin_number=%s", (pin,))
            if not c.fetchone():
                return jsonify({"status": "error", "title": "Not Found",
                                "message": "Student not found"}), 404

            c.execute("SELECT * FROM attendance WHERE pin_number=%s ORDER BY att_date DESC",
                      (pin,))
            records = c.fetchall()
            c.execute("SELECT COUNT(DISTINCT att_date) AS wd FROM attendance")
            row = c.fetchone()
            working_days = row["wd"] if row["wd"] else 0
    finally:
        conn.close()

    total_credit = sum(r["percentage_credit"] for r in records)
    pct = round((total_credit / working_days) * 100, 1) if working_days > 0 else 0.0

    return jsonify({
        "status":       "success",
        "working_days": working_days,
        "percentage":   pct,
        "present_days": sum(1 for r in records
                            if r["status"] in ("Full Day", "Half Day", "Present In")),
        "photo_url":    get_student_photo_url(pin),
        "records":      [_safe_row(r) for r in records],
    })


@app.route("/working_days", methods=["GET"])
def working_days():
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT DISTINCT att_date FROM attendance ORDER BY att_date DESC")
            days = [str(r["att_date"]) for r in c.fetchall()]
    finally:
        conn.close()
    return jsonify({"status": "success", "working_days": days, "count": len(days)})


# ══════════════════════════════════════════════════════════════════════
#  DASHBOARD & ANALYTICS
# ══════════════════════════════════════════════════════════════════════

@app.route("/dashboard_stats", methods=["GET"])
def dashboard_stats():
    date_str = datetime.now().strftime("%Y-%m-%d")
    conn     = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT COUNT(*) AS n FROM students_details")
            total = c.fetchone()["n"]

            # Present today from today_attendance
            c.execute("SELECT COUNT(*) AS n FROM today_attendance "
                      "WHERE attendance_date=%s", (date_str,))
            present_today = c.fetchone()["n"]

            c.execute("SELECT COUNT(DISTINCT att_date) AS wd FROM attendance")
            row = c.fetchone(); working_days = row["wd"] if row["wd"] else 0

            # Average percentage from attendance_report
            c.execute("SELECT AVG(attendance_percentage) AS avg_pct FROM attendance_report")
            row = c.fetchone()
            avg_pct = round(float(row["avg_pct"]) if row and row["avg_pct"] else 0.0, 1)

            c.execute("SELECT COUNT(*) AS n FROM students_details WHERE trained=1")
            trained_count = c.fetchone()["n"]
    finally:
        conn.close()

    return jsonify({
        "status":           "success",
        "total_students":   total,
        "trained_students": trained_count,
        "present_today":    present_today,
        "absent_today":     max(0, total - present_today),
        "working_days":     working_days,
        "overall_pct":      avg_pct,
        "ai_accuracy":      90.0,
        "model_loaded":     _model_loaded,
        "date":             date_str,
        "time":             datetime.now().strftime("%H:%M:%S"),
    })


@app.route("/analytics", methods=["GET"])
def analytics():
    period = request.args.get("period", "all").lower()
    dept   = request.args.get("department", "").strip()
    now    = datetime.now()

    if   period == "daily":   since = now.strftime("%Y-%m-%d")
    elif period == "weekly":  since = (now - timedelta(days=7)).strftime("%Y-%m-%d")
    elif period == "monthly": since = (now - timedelta(days=30)).strftime("%Y-%m-%d")
    else:                     since = "2000-01-01"

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT COUNT(DISTINCT att_date) AS wd "
                      "FROM attendance WHERE att_date >= %s", (since,))
            row = c.fetchone(); working_days = row["wd"] if row["wd"] else 1

            c.execute("SELECT DISTINCT department FROM students_details "
                      "WHERE department != '' ORDER BY department")
            depts = [r["department"] for r in c.fetchall()]
            if dept: depts = [d for d in depts if d == dept]

        dept_stats = []
        for d in depts:
            with conn.cursor() as c:
                c.execute("SELECT COUNT(*) AS total FROM students_details WHERE department=%s", (d,))
                total = c.fetchone()["total"] or 0
                c.execute("SELECT SUM(percentage_credit) AS credit "
                          "FROM attendance WHERE department=%s AND att_date >= %s", (d, since))
                credit = c.fetchone()["credit"] or 0
                c.execute("SELECT COUNT(*) AS present FROM attendance "
                          "WHERE department=%s AND att_date >= %s "
                          "  AND status IN ('Full Day','Present In','Half Day')", (d, since))
                present_records = c.fetchone()["present"]

            pct = round((credit / (total * working_days)) * 100, 1) if total else 0.0
            dept_stats.append({
                "department":      d,
                "total_students":  total,
                "present_records": present_records,
                "working_days":    working_days,
                "attendance_pct":  pct,
                "absent_pct":      round(100 - pct, 1),
            })

        with conn.cursor() as c:
            c.execute("SELECT att_date, COUNT(DISTINCT pin_number) AS present_count "
                      "FROM attendance WHERE att_date >= %s "
                      "  AND status IN ('Full Day','Present In','Half Day') "
                      "GROUP BY att_date ORDER BY att_date DESC LIMIT 30", (since,))
            daily_trend = [{"date": str(r["att_date"]), "present": r["present_count"]}
                           for r in c.fetchall()]
    finally:
        conn.close()

    return jsonify({"status": "success", "period": period,
                    "departments": dept_stats, "daily_trend": daily_trend})


# ══════════════════════════════════════════════════════════════════════
#  DEPARTMENTS
# ══════════════════════════════════════════════════════════════════════

@app.route("/departments", methods=["GET"])
def departments():
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT DISTINCT department FROM students_details "
                      "WHERE department != '' ORDER BY department")
            depts = [r["department"] for r in c.fetchall()]
    finally:
        conn.close()
    return jsonify({"status": "success", "data": depts})


# ══════════════════════════════════════════════════════════════════════
#  EMAIL / REPORT SENDING
# ══════════════════════════════════════════════════════════════════════

@app.route("/send_individual_report", methods=["POST"])
def send_individual_report():
    pin = ((request.get_json(force=True) or {}).get("pin", "")
           or request.form.get("pin", "")).strip()

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM students_details WHERE pin_number=%s", (pin,))
            student = c.fetchone()
        if not student:
            return jsonify({"status": "error", "title": "Not Found",
                            "message": "Student not found"}), 404
        with conn.cursor() as c:
            c.execute("SELECT * FROM attendance WHERE pin_number=%s ORDER BY att_date DESC",
                      (pin,))
            records = c.fetchall()
    finally:
        conn.close()

    to_email = student.get("email", "")
    if not to_email:
        return jsonify({"status": "error", "title": "No Email",
                        "message": "No email registered for this student"}), 400

    html = build_individual_report_email(student, [_safe_row(r) for r in records])
    send_email_async(to_email, f"Attendance Report – {student['student_name']}", html)
    return jsonify({"status": "success", "message": f"Report sent to {to_email}"})


@app.route("/send_full_report", methods=["POST"])
def send_full_report():
    data     = request.get_json(force=True) or {}
    to_email = (data.get("email") or request.form.get("email") or SENDER_EMAIL).strip()

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM attendance_report ORDER BY student_name")
            report_rows = c.fetchall()

        rows = ""
        for i, r in enumerate(report_rows):
            bg  = "#f9fafb" if i % 2 == 0 else "#ffffff"
            rows += (f"<tr style='background:{bg}'>"
                     f"<td style='padding:8px;border:1px solid #e5e7eb'>{r['pin_number']}</td>"
                     f"<td style='padding:8px;border:1px solid #e5e7eb'>{r['student_name']}</td>"
                     f"<td style='padding:8px;border:1px solid #e5e7eb'>{r.get('branch','')}</td>"
                     f"<td style='padding:8px;border:1px solid #e5e7eb'>{r.get('course','')}</td>"
                     f"<td style='padding:8px;border:1px solid #e5e7eb'>{r.get('department','')}</td>"
                     f"<td style='padding:8px;border:1px solid #e5e7eb'>{r.get('college_name','')}</td>"
                     f"<td style='padding:8px;border:1px solid #e5e7eb;text-align:center'>"
                     f"{r['attendance_percentage']}%</td></tr>")
    finally:
        conn.close()

    html = f"""
    <div style="font-family:Arial,sans-serif;max-width:900px;margin:auto">
      <h2 style="color:#1e3a5f">Full Attendance Report – {datetime.now().strftime('%d %b %Y')}</h2>
      <table style="width:100%;border-collapse:collapse;font-size:13px">
        <tr style="background:#1e3a5f;color:#fff">
          <th style="padding:10px;border:1px solid #e5e7eb">PIN</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Name</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Branch</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Course</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Department</th>
          <th style="padding:10px;border:1px solid #e5e7eb">College</th>
          <th style="padding:10px;border:1px solid #e5e7eb">Attendance %</th>
        </tr>{rows}
      </table>
    </div>"""

    send_email_async(to_email, "Full Attendance Report", html)
    return jsonify({"status": "success", "message": f"Full report sent to {to_email}"})


@app.route("/send_all_reports", methods=["POST"])
def send_all_reports():
    admin_email = ((request.get_json(force=True) or {}).get("admin_email")
                   or request.form.get("admin_email") or SENDER_EMAIL)

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT pin_number FROM students_details WHERE email != ''")
            pins = [r["pin_number"] for r in c.fetchall()]
    finally:
        conn.close()

    sent_count = 0
    for pin in pins:
        conn = get_db()
        try:
            with conn.cursor() as c:
                c.execute("SELECT * FROM students_details WHERE pin_number=%s", (pin,))
                student = c.fetchone()
                c.execute("SELECT * FROM attendance WHERE pin_number=%s ORDER BY att_date DESC",
                          (pin,))
                records = c.fetchall()
        finally:
            conn.close()

        if student and student.get("email"):
            html = build_individual_report_email(student, [_safe_row(r) for r in records])
            send_email_async(student["email"],
                             f"Attendance Report – {student['student_name']}", html)
            sent_count += 1

    return jsonify({"status": "success", "message": "Reports dispatched",
                    "individual_emails": sent_count, "admin_email": admin_email})


# ══════════════════════════════════════════════════════════════════════
#  GEOFENCE / LOCATION MANAGEMENT
# ══════════════════════════════════════════════════════════════════════

@app.route("/locations", methods=["GET"])
def get_locations():
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("SELECT * FROM locations ORDER BY name")
            locs = c.fetchall()
    finally:
        conn.close()
    return jsonify({"status": "success", "data": locs})


@app.route("/locations", methods=["POST"])
def add_location():
    data = request.get_json(force=True) or {}
    name = data.get("name", "").strip()
    lat  = data.get("latitude"); lon = data.get("longitude")
    rad  = int(data.get("radius_m", 300))

    if not name or lat is None or lon is None:
        return jsonify({"status": "error", "title": "Validation Error",
                        "message": "name, latitude and longitude are required"}), 400

    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("INSERT INTO locations (name, latitude, longitude, radius_m) "
                      "VALUES (%s, %s, %s, %s)", (name, float(lat), float(lon), rad))
            new_id = c.lastrowid
        conn.commit()
        return jsonify({"status": "success", "message": "Location added", "id": new_id})
    finally:
        conn.close()


@app.route("/locations/<int:loc_id>", methods=["DELETE"])
def delete_location(loc_id):
    conn = get_db()
    try:
        with conn.cursor() as c:
            c.execute("DELETE FROM locations WHERE id=%s", (loc_id,))
            if c.rowcount == 0:
                return jsonify({"status": "error", "title": "Not Found",
                                "message": "Location not found"}), 404
        conn.commit()
    finally:
        conn.close()
    return jsonify({"status": "success", "message": "Location deleted"})


# ══════════════════════════════════════════════════════════════════════
#  ENTRY POINT
# ══════════════════════════════════════════════════════════════════════
if __name__ == "__main__":
    if not DB_PASSWORD:
        raise SystemExit("Configure DB_PASSWORD in backend/.env before starting the local server.")
    init_db()
    load_model()
    _startup_train()
    threading.Thread(target=sync_attendance_report_on_startup, daemon=True).start()
    threading.Thread(target=_schedule_daily_reset, daemon=True).start()
    app.run(host="127.0.0.1", port=5000, debug=False, threaded=True)
