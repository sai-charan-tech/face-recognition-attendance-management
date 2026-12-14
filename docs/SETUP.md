# Face Recognition Attendance Management setup

## Flask and OpenCV

1. Use a disposable MySQL database named `attendance_management` and a dedicated `attendance` user. The server creates and updates tables on startup.
2. In `backend`, use a Python 3.11 virtual environment, install with `python -m pip install -r requirements.txt` and copy `.env.example` to `.env`. Set a private database password. Generate an independent session secret with `python -c "import secrets; print(secrets.token_urlsafe(48))"`.
3. For local setup only, set `ALLOW_OPERATOR_SIGNUP=1`, run `python app.py`, and create the first test operator. Turn signup off again and restart. Sign in again after a restart if the key changed. Old plaintext accounts require a reset in a disposable environment.
4. The default synthetic location is (0, 0). A new database is seeded with the example radius of 1,200 m. The stored location rows govern subsequent visits. Supply your own test location privately before first setup if needed.
5. The [local server](http://127.0.0.1:5000/) uses the cascade included with OpenCV. Train a fresh LBPH model from consented samples only. Reports, samples and trained classifiers stay out of version control. Leave email fields blank for local work.

The public demo uses simulated matches. The prototype requires separate validation for concurrency, authenticated photo display, identity errors and data deletion before any real attendance use.

## Android client

Open the [android](../android) directory in Android Studio. Use JDK 17 and install the compile SDK requested in the app module. Sync Gradle. From that directory run `./gradlew assembleDebug` on macOS or Linux, or `gradlew.bat assembleDebug` on Windows. The debug emulator uses `10.0.2.2:5000` for its host. Do not put a private network address, signing key or password in source control.

## Verification scope

The browser scenario and [standalone tests](../test_example.py) are the reproducible examples. A complete Android build, physical-device session and live data integration require a separate development environment.
