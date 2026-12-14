package com.example.attendancefrontend;



import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class ApiClient {

    // =========================================================================
    //  CONFIGURATION
    // =========================================================================

    /**
     * Base URL of the Flask backend.
     * Change this to your server IP / domain before building.
     * Example LAN:   "http://10.0.2.2:5000"
     * Example ngrok: "https://example.invalid"
     */
    private static volatile String sessionToken = "";
    public static boolean hasSession() { return !sessionToken.isEmpty(); }
    public static void endSession() { sessionToken = ""; }
    public static final String BASE_URL = "http://10.0.2.2:5000";

    private static final String TAG              = "ApiClient";
    private static final int    CONNECT_TIMEOUT  = 10_000;   // 10 s
    private static final int    READ_TIMEOUT     = 20_000;   // 20 s  (longer for face ops)



    /**
     * POST /login
     * Validates admin credentials.
     *
     * @param loginId  admin login ID
     * @param password admin password
     * @param cb       LoginCallback – called on main thread
     */
    public static void login(Context ctx,
                             String loginId,
                             String password,
                             LoginCallback cb) {
        runAsync("login", () -> {
            try {
                JSONObject body = new JSONObject();
                body.put("login_id", loginId.trim());
                body.put("password", password.trim());

                JSONObject res = postJson("/login", body);
                sessionToken = res.optString("token", "");
                boolean ok = "success".equalsIgnoreCase(res.optString("status"));
                post(() -> cb.onResult(ok, res));
            } catch (Exception e) {
                Log.e(TAG, "login error", e);
                post(() -> cb.onResult(false, errorJson(e.getMessage())));
            }
        });
    }

    /**
     * POST /create_account
     * Registers a new admin account.
     *
     * Required JSON fields: login_id, password, name, email
     */
    public static void createAccount(Context ctx,
                                     JSONObject data,
                                     SimpleCallback cb) {
        runAsync("createAccount", () -> {
            JSONObject res = safePostJson("/create_account", data);
            post(() -> cb.onResult(res));
        });
    }

    // =========================================================================
    //  ──────────────────────  STUDENT MANAGEMENT  ─────────────────────────────
    // =========================================================================

    /**
     * POST /register_student
     * Registers a new student; server auto-generates PIN and label.
     *
     * Required JSON fields: name, college, department
     * Optional: course, semester, year, gender, phone, email, dob, address
     *
     * Response contains: pin, label
     */
    public static void registerStudent(Context ctx,
                                       JSONObject data,
                                       SimpleCallback cb) {
        runAsync("registerStudent", () -> {
            JSONObject res = safePostJson("/register_student", data);
            post(() -> cb.onResult(res));
        });
    }

    /**
     * PUT /update_student
     * Edits an existing student's profile (not PIN or label).
     *
     * Required JSON field: pin
     * Optional updatable fields:
     *   student_name, college_name, department, course, semester,
     *   year, gender, phone, email, dob, address
     */
    public static void updateStudent(Context ctx,
                                     JSONObject data,
                                     SimpleCallback cb) {
        runAsync("updateStudent", () -> {
            JSONObject res = safePutJson("/update_student", data);
            post(() -> cb.onResult(res));
        });
    }

    /**
     * DELETE /delete_student/<pin>
     * Removes a student, their attendance records, and face sample folder.
     */
    public static void deleteStudent(Context ctx,
                                     String pin,
                                     SimpleCallback cb) {
        runAsync("deleteStudent", () -> {
            try {
                URL url = buildUrl("/delete_student/" + URLEncoder.encode(pin, "UTF-8"));
                HttpURLConnection conn = openConnection(url);
                conn.setRequestMethod("DELETE");
                String resp = readStream(conn);
                conn.disconnect();
                post(() -> cb.onResult(parseJson(resp)));
            } catch (Exception e) {
                Log.e(TAG, "deleteStudent error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * GET /students
     * Lists all students with optional pagination and department filter.
     *
     * @param page     page number (1-based)
     * @param perPage  records per page (max 200)
     * @param dept     department filter (empty string = all)
     */
    public static void listStudents(Context ctx,
                                    int page,
                                    int perPage,
                                    String dept,
                                    SimpleCallback cb) {
        runAsync("listStudents", () -> {
            try {
                StringBuilder path = new StringBuilder("/students")
                        .append("?page=").append(page)
                        .append("&per_page=").append(perPage);
                if (dept != null && !dept.trim().isEmpty()) {
                    path.append("&department=")
                            .append(URLEncoder.encode(dept.trim(), "UTF-8"));
                }
                JSONObject res = safeGet(path.toString());
                post(() -> cb.onResult(res));
            } catch (Exception e) {
                Log.e(TAG, "listStudents error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * GET /students/search?q=<query>
     * Searches students by name, PIN, department, or college.
     */
    public static void searchStudents(Context ctx,
                                      String query,
                                      SimpleCallback cb) {
        runAsync("searchStudents", () -> {
            try {
                String path = "/students/search?q="
                        + URLEncoder.encode(query.trim(), "UTF-8");
                JSONObject res = safeGet(path);
                post(() -> cb.onResult(res));
            } catch (Exception e) {
                Log.e(TAG, "searchStudents error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * GET /student/<pin>
     * Returns full student profile with last 60 attendance records,
     * working days count, and attendance percentage.
     */
    public static void getStudentDetail(Context ctx,
                                        String pin,
                                        SimpleCallback cb) {
        runAsync("getStudentDetail", () -> {
            JSONObject res = safeGet("/student/" + pin.trim());
            post(() -> cb.onResult(res));
        });
    }

    /**
     * POST /verify_pin
     * Called BEFORE opening camera to confirm PIN exists and student is trained.
     * Returns basic student info for the UI to display (name, college, dept).
     *
     * Possible status values: "success", "warning" (not trained), "error"
     */
    public static void verifyPin(Context ctx,
                                 String pin,
                                 SimpleCallback cb) {
        runAsync("verifyPin", () -> {
            try {
                JSONObject body = new JSONObject();
                body.put("pin", pin.trim());
                JSONObject res = postJson("/verify_pin", body);
                post(() -> cb.onResult(res));
            } catch (Exception e) {
                Log.e(TAG, "verifyPin error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    // =========================================================================
    //  ─────────────────────  FACE SAMPLES & TRAINING  ─────────────────────────
    // =========================================================================

    /**
     * POST /upload_sample  (multipart/form-data)
     * Uploads one face sample JPEG for a student.
     *
     * Fields sent: pin (String), image (JPEG bytes)
     *
     * The backend automatically triggers model re-training after 300 samples.
     * Response contains: samples (count), face_found (bool)
     */
    public static void uploadSample(Context ctx,
                                    String pin,
                                    byte[] imageBytes,
                                    SimpleCallback cb) {
        runAsync("uploadSample", () -> {
            try {
                String boundary = "Boundary-" + System.currentTimeMillis();
                URL url = buildUrl("/upload_sample");
                HttpURLConnection conn = openConnection(url);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",
                        "multipart/form-data; boundary=" + boundary);

                DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
                writeTextField(dos, boundary, "pin", pin.trim());
                writeFileField(dos, boundary, "image", "sample.jpg",
                        "image/jpeg", imageBytes);
                dos.writeBytes("--" + boundary + "--\r\n");
                dos.flush();
                dos.close();

                String resp = readStream(conn);
                conn.disconnect();
                post(() -> cb.onResult(parseJson(resp)));
            } catch (Exception e) {
                Log.e(TAG, "uploadSample error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * POST /train
     * Triggers LBPH model re-training in background on the server.
     * Training is asynchronous; poll /health or /dashboard_stats for
     * model_loaded status.
     */
    public static void trainModel(Context ctx, SimpleCallback cb) {
        runAsync("trainModel", () -> {
            try {
                URL url = buildUrl("/train");
                HttpURLConnection conn = openConnection(url);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.getOutputStream().close();     // empty body
                String resp = readStream(conn);
                conn.disconnect();
                post(() -> cb.onResult(parseJson(resp)));
            } catch (Exception e) {
                Log.e(TAG, "trainModel error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    // =========================================================================
    //  ────────────────────────  FACE RECOGNITION  ─────────────────────────────
    // =========================================================================


    public static void recognizeFace(Context ctx,
                                     byte[] imageBytes,
                                     double lat,
                                     double lon,
                                     SimpleCallback cb) {
        runAsync("recognizeFace", () -> {
            try {
                String boundary = "Boundary-" + System.currentTimeMillis();
                URL url = buildUrl("/recognize");
                HttpURLConnection conn = openConnection(url);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",
                        "multipart/form-data; boundary=" + boundary);

                DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
                writeTextField(dos, boundary, "latitude",  String.valueOf(lat));
                writeTextField(dos, boundary, "longitude", String.valueOf(lon));
                writeFileField(dos, boundary, "image", "capture.jpg",
                        "image/jpeg", imageBytes);
                dos.writeBytes("--" + boundary + "--\r\n");
                dos.flush();
                dos.close();

                String resp = readStream(conn);
                conn.disconnect();
                post(() -> cb.onResult(parseJson(resp)));
            } catch (Exception e) {
                Log.e(TAG, "recognizeFace error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * Alias for {@link #recognizeFace} used in standalone scan mode
     * (no location context required – pass 0,0 for lat/lon).
     *
     * BUG FIX: was missing entirely in original, causing a compile error
     * in MainActivity.
     */
    public static void recognizeOnly(Context ctx,
                                     byte[] imageBytes,
                                     double lat,
                                     double lon,
                                     SimpleCallback cb) {
        recognizeFace(ctx, imageBytes, lat, lon, cb);
    }

    // =========================================================================
    //  ──────────────────────  ATTENDANCE MARKING  ─────────────────────────────
    // =========================================================================

    /**
     * POST /mark_attendance  (multipart/form-data)
     *
     * Core attendance endpoint.  The server applies all business rules:
     *   • Time window  (07:00 – 18:00)
     *   • Geo-fence    (within 300 m of a registered campus location)
     *   • First mark   → Present In   (credit 0.25)
     *   • Second mark  ≥ 6 h gap → Full Day (credit 1.0)
     *   • Second mark  3–6 h gap → Half Day (credit 0.5)
     *   • Second mark  < 3 h     → Rejected (too early)
     *
     * The server also sends a notification email to the student automatically.
     *
     * BUG FIX: original only sent pin+lat+lon; photo field was missing.
     *
     * @param pin         student 6-digit PIN
     * @param lat         GPS latitude  (0.0 if unavailable)
     * @param lon         GPS longitude (0.0 if unavailable)
     * @param photoBase64 base-64 encoded JPEG of the captured face
     *                    (pass null or empty string if not available)
     */
    public static void markAttendance(Context ctx,
                                      String pin,
                                      double lat,
                                      double lon,
                                      String photoBase64,
                                      SimpleCallback cb) {
        runAsync("markAttendance", () -> {
            try {
                String boundary = "Boundary-" + System.currentTimeMillis();
                URL url = buildUrl("/mark_attendance");
                HttpURLConnection conn = openConnection(url);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",
                        "multipart/form-data; boundary=" + boundary);

                DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
                writeTextField(dos, boundary, "pin",       pin.trim());
                writeTextField(dos, boundary, "latitude",  String.valueOf(lat));
                writeTextField(dos, boundary, "longitude", String.valueOf(lon));
                if (photoBase64 != null && !photoBase64.trim().isEmpty()) {
                    writeTextField(dos, boundary, "photo", photoBase64.trim());
                }
                dos.writeBytes("--" + boundary + "--\r\n");
                dos.flush();
                dos.close();

                String resp = readStream(conn);
                conn.disconnect();
                post(() -> cb.onResult(parseJson(resp)));
            } catch (Exception e) {
                Log.e(TAG, "markAttendance error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * Convenience overload – marks attendance without a captured photo.
     */
    public static void markAttendance(Context ctx,
                                      String pin,
                                      double lat,
                                      double lon,
                                      SimpleCallback cb) {
        markAttendance(ctx, pin, lat, lon, null, cb);
    }

    /**
     * Fire-and-forget attendance mark (no result handling by caller).
     *
     * BUG FIX: was missing entirely in original, causing a compile error
     * in MainActivity.
     */
    public static void sendAttendance(Context ctx,
                                      String pin,
                                      double lat,
                                      double lon) {
        markAttendance(ctx, pin, lat, lon, null, json ->
                Log.d(TAG, "sendAttendance result: " + json.optString("status")));
    }

    // =========================================================================
    //  ───────────────────────  ATTENDANCE REPORTS  ────────────────────────────
    // =========================================================================

    /**
     * GET /today_attendance[?department=<dept>]
     * Returns today's attendance grouped by department.
     *
     * @param dept optional department filter (pass null or empty to get all)
     */
    public static void getTodayAttendance(Context ctx,
                                          String dept,
                                          SimpleCallback cb) {
        runAsync("getTodayAttendance", () -> {
            try {
                StringBuilder path = new StringBuilder("/today_attendance");
                if (dept != null && !dept.trim().isEmpty()) {
                    path.append("?department=")
                            .append(URLEncoder.encode(dept.trim(), "UTF-8"));
                }
                JSONObject res = safeGet(path.toString());
                post(() -> cb.onResult(res));
            } catch (Exception e) {
                Log.e(TAG, "getTodayAttendance error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * Overload without department filter – returns all departments.
     */
    public static void getTodayAttendance(Context ctx, SimpleCallback cb) {
        getTodayAttendance(ctx, null, cb);
    }

    /**
     * GET /attendance_report
     * Full attendance report for ALL students, branch-wise.
     * Returns present_days, absent_days, percentage for each student.
     */
    public static void getAttendanceReport(Context ctx, SimpleCallback cb) {
        runAsync("getAttendanceReport", () -> {
            JSONObject res = safeGet("/attendance_report");
            post(() -> cb.onResult(res));
        });
    }

    /**
     * GET /attendance_history/<pin>
     * Complete attendance history for a single student (no record limit).
     * Returns: working_days, percentage, present_days, records[]
     */
    public static void getAttendanceHistory(Context ctx,
                                            String pin,
                                            SimpleCallback cb) {
        runAsync("getAttendanceHistory", () -> {
            JSONObject res = safeGet("/attendance_history/" + pin.trim());
            post(() -> cb.onResult(res));
        });
    }

    /**
     * GET /working_days
     * Returns all distinct dates on which attendance was recorded.
     */
    public static void getWorkingDays(Context ctx, SimpleCallback cb) {
        runAsync("getWorkingDays", () -> {
            JSONObject res = safeGet("/working_days");
            post(() -> cb.onResult(res));
        });
    }

    // =========================================================================
    //  ─────────────────────────  DASHBOARD & STATS  ───────────────────────────
    // =========================================================================

    /**
     * GET /dashboard_stats
     * Returns: total_students, trained_students, present_today, absent_today,
     *          working_days, overall_pct, ai_accuracy, model_loaded, date, time
     *
     * BUG FIX (original): was calling /admin/stats which returned 404.
     */
    public static void getDashboardStats(Context ctx, SimpleCallback cb) {
        runAsync("getDashboardStats", () -> {
            JSONObject res = safeGet("/dashboard_stats");
            post(() -> cb.onResult(res));
        });
    }

    /**
     * Alias kept for backward-compatibility with AdminPanelActivity.
     * BUG FIX: was calling /admin/stats (404).
     */
    public static void getAdminStats(Context ctx, SimpleCallback cb) {
        getDashboardStats(ctx, cb);
    }

    /**
     * GET /analytics?period=<period>[&department=<dept>]
     * Branch-wise and overall attendance analytics.
     *
     * @param period  "daily" | "weekly" | "monthly" | "all"
     * @param dept    optional department filter (null = all)
     */
    public static void getAnalytics(Context ctx,
                                    String period,
                                    String dept,
                                    SimpleCallback cb) {
        runAsync("getAnalytics", () -> {
            try {
                StringBuilder path = new StringBuilder("/analytics")
                        .append("?period=")
                        .append(URLEncoder.encode(
                                period != null ? period : "all", "UTF-8"));
                if (dept != null && !dept.trim().isEmpty()) {
                    path.append("&department=")
                            .append(URLEncoder.encode(dept.trim(), "UTF-8"));
                }
                JSONObject res = safeGet(path.toString());
                post(() -> cb.onResult(res));
            } catch (Exception e) {
                Log.e(TAG, "getAnalytics error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * Overload without department filter.
     */
    public static void getAnalytics(Context ctx,
                                    String period,
                                    SimpleCallback cb) {
        getAnalytics(ctx, period, null, cb);
    }

    // =========================================================================
    //  ─────────────────────────  DEPARTMENTS  ─────────────────────────────────
    // =========================================================================

    /**
     * GET /departments
     * Returns the sorted list of distinct department names.
     */
    public static void getDepartments(Context ctx, SimpleCallback cb) {
        runAsync("getDepartments", () -> {
            JSONObject res = safeGet("/departments");
            post(() -> cb.onResult(res));
        });
    }

    // =========================================================================
    //  ─────────────────────────  EMAIL / REPORTS  ─────────────────────────────
    // =========================================================================

    /**
     * POST /send_individual_report
     * Sends the student's full attendance report to their registered email.
     *
     * @param pin student PIN
     */
    public static void sendIndividualReport(Context ctx,
                                            String pin,
                                            SimpleCallback cb) {
        runAsync("sendIndividualReport", () -> {
            try {
                JSONObject body = new JSONObject();
                body.put("pin", pin.trim());
                JSONObject res = postJson("/send_individual_report", body);
                post(() -> cb.onResult(res));
            } catch (Exception e) {
                Log.e(TAG, "sendIndividualReport error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * POST /send_full_report
     * Sends the full attendance summary of all students to the given email.
     *
     * @param toEmail recipient email address
     */
    public static void sendFullReport(Context ctx,
                                      String toEmail,
                                      SimpleCallback cb) {
        runAsync("sendFullReport", () -> {
            try {
                JSONObject body = new JSONObject();
                body.put("email", toEmail.trim());
                JSONObject res = postJson("/send_full_report", body);
                post(() -> cb.onResult(res));
            } catch (Exception e) {
                Log.e(TAG, "sendFullReport error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    /**
     * POST /send_all_reports
     * Sends individual reports to every student with an email AND
     * sends the full summary to the admin/principal email.
     *
     * @param adminEmail email of the admin / principal
     */
    public static void sendAllReports(Context ctx,
                                      String adminEmail,
                                      SimpleCallback cb) {
        runAsync("sendAllReports", () -> {
            try {
                JSONObject body = new JSONObject();
                body.put("admin_email", adminEmail.trim());
                JSONObject res = postJson("/send_all_reports", body);
                post(() -> cb.onResult(res));
            } catch (Exception e) {
                Log.e(TAG, "sendAllReports error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    // =========================================================================
    //  ─────────────────  GEOFENCE / LOCATION MANAGEMENT  ──────────────────────
    // =========================================================================

    /**
     * GET /locations
     * Returns all saved campus locations (id, name, latitude, longitude, radius_m).
     */
    public static void getLocations(Context ctx, SimpleCallback cb) {
        runAsync("getLocations", () -> {
            JSONObject res = safeGet("/locations");
            post(() -> cb.onResult(res));
        });
    }

    /**
     * POST /locations
     * Adds a new allowed campus location.
     *
     * Required JSON fields: name, latitude, longitude
     * Optional:            radius_m (default 300)
     */
    public static void addLocation(Context ctx,
                                   JSONObject data,
                                   SimpleCallback cb) {
        runAsync("addLocation", () -> {
            JSONObject res = safePostJson("/locations", data);
            post(() -> cb.onResult(res));
        });
    }

    /**
     * DELETE /locations/<id>
     * Removes a campus location by its database ID.
     */
    public static void deleteLocation(Context ctx,
                                      int locationId,
                                      SimpleCallback cb) {
        runAsync("deleteLocation", () -> {
            try {
                URL url = buildUrl("/locations/" + locationId);
                HttpURLConnection conn = openConnection(url);
                conn.setRequestMethod("DELETE");
                String resp = readStream(conn);
                conn.disconnect();
                post(() -> cb.onResult(parseJson(resp)));
            } catch (Exception e) {
                Log.e(TAG, "deleteLocation error", e);
                post(() -> cb.onResult(errorJson(e.getMessage())));
            }
        });
    }

    // =========================================================================
    //  ────────────────────────  HEALTH CHECK  ─────────────────────────────────
    // =========================================================================

    /**
     * GET /health  (same as GET /)
     * Returns: app name, status, model_loaded, classifier_path,
     *          cascade_path, server time.
     * Useful to verify connectivity and whether the LBPH model is ready.
     */
    public static void healthCheck(Context ctx, SimpleCallback cb) {
        runAsync("healthCheck", () -> {
            JSONObject res = safeGet("/health");
            post(() -> cb.onResult(res));
        });
    }

    // =========================================================================
    //  ────────────────────────  UI HELPERS  ───────────────────────────────────
    // =========================================================================

    /**
     * Shows a simple AlertDialog on the calling Activity's thread.
     * Always safe to call from any thread.
     */
    public static void showDialog(Context ctx, String title, String message) {
        post(() -> new AlertDialog.Builder(ctx)
                .setTitle(title != null ? title : "Notice")
                .setMessage(message != null ? message : "An error occurred.")
                .setPositiveButton("OK", null)
                .show());
    }

    /**
     * Convenience: parse the "message" field from a server JSON response
     * and show it as a dialog.  Falls back to a generic message.
     */
    public static void showResponseDialog(Context ctx,
                                          String title,
                                          JSONObject json) {
        String msg = json.optString("message",
                json.optString("title", "Unknown error"));
        showDialog(ctx, title, msg);
    }

    // =========================================================================
    //  ───────────────────────  PRIVATE HELPERS  ───────────────────────────────
    // =========================================================================

    // ── Thread runner ──────────────────────────────────────────────────────────
    private static void runAsync(String name, Runnable task) {
        Thread t = new Thread(task, "ApiClient-" + name);
        t.setDaemon(true);
        t.start();
    }

    // ── URL builder ────────────────────────────────────────────────────────────
    private static URL buildUrl(String path) throws Exception {
        return new URL(BASE_URL + path);
    }

    // ── Connection factory ─────────────────────────────────────────────────────
    private static HttpURLConnection openConnection(URL url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT);
        conn.setReadTimeout(READ_TIMEOUT);
        conn.setUseCaches(false);
        conn.setInstanceFollowRedirects(false);
        if (!sessionToken.isEmpty() && url.toString().startsWith(BASE_URL + "/")) {
            conn.setRequestProperty("Authorization", "Bearer " + sessionToken);
        }
        return conn;
    }

    // ── POST JSON body ─────────────────────────────────────────────────────────
    /**
     * Sends a JSON POST request and returns parsed JSONObject.
     * Throws on network or HTTP error.
     */
    private static JSONObject postJson(String path, JSONObject body) throws Exception {
        URL url = buildUrl(path);
        HttpURLConnection conn = openConnection(url);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Accept", "application/json");

        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        conn.setRequestProperty("Content-Length", String.valueOf(bytes.length));

        DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
        dos.write(bytes);
        dos.flush();
        dos.close();

        String resp = readStream(conn);
        conn.disconnect();
        return parseJson(resp);
    }

    /**
     * Safe wrapper – never throws; returns error JSON instead.
     */
    private static JSONObject safePostJson(String path, JSONObject body) {
        try {
            return postJson(path, body);
        } catch (Exception e) {
            Log.e(TAG, "safePostJson [" + path + "] error", e);
            return errorJson(e.getMessage());
        }
    }

    // ── PUT JSON body ──────────────────────────────────────────────────────────
    private static JSONObject putJson(String path, JSONObject body) throws Exception {
        URL url = buildUrl(path);
        HttpURLConnection conn = openConnection(url);
        conn.setRequestMethod("PUT");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Accept", "application/json");

        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        conn.setRequestProperty("Content-Length", String.valueOf(bytes.length));

        DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
        dos.write(bytes);
        dos.flush();
        dos.close();

        String resp = readStream(conn);
        conn.disconnect();
        return parseJson(resp);
    }

    private static JSONObject safePutJson(String path, JSONObject body) {
        try {
            return putJson(path, body);
        } catch (Exception e) {
            Log.e(TAG, "safePutJson [" + path + "] error", e);
            return errorJson(e.getMessage());
        }
    }

    // ── GET ────────────────────────────────────────────────────────────────────
    private static JSONObject safeGet(String path) {
        try {
            URL url = buildUrl(path);
            HttpURLConnection conn = openConnection(url);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            String resp = readStream(conn);
            conn.disconnect();
            return parseJson(resp);
        } catch (Exception e) {
            Log.e(TAG, "safeGet [" + path + "] error", e);
            return errorJson(e.getMessage());
        }
    }

    // ── Response reader ────────────────────────────────────────────────────────
    /**
     * Reads input stream (or error stream on failure) from an HttpURLConnection.
     * BUG FIX: original didn't null-check getErrorStream(), causing NPE on
     * some Android versions when the error stream was unavailable.
     */
    private static String readStream(HttpURLConnection conn) throws Exception {
        InputStream is;
        try {
            is = conn.getInputStream();
        } catch (IOException ignored) {
            is = conn.getErrorStream();   // may be null on some devices
        }

        if (is == null) {
            // No body at all – return a synthetic error JSON
            int code = conn.getResponseCode();
            return "{\"status\":\"error\",\"message\":\"HTTP " + code
                    + " with no response body\"}";
        }

        BufferedReader br = new BufferedReader(
                new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) {
            sb.append(line);
        }
        br.close();
        return sb.toString();
    }

    // ── JSON parser ────────────────────────────────────────────────────────────
    private static JSONObject parseJson(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return errorJson("Empty response from server");
        }
        try {
            raw = raw.trim();
            if (raw.startsWith("{")) {
                return new JSONObject(raw);
            }
            if (raw.startsWith("[")) {
                // Wrap array in an object so callers always get JSONObject
                JSONObject wrapper = new JSONObject();
                wrapper.put("status", "success");
                wrapper.put("data", new JSONArray(raw));
                return wrapper;
            }
            return errorJson("Unexpected response: " + raw.substring(0, Math.min(80, raw.length())));
        } catch (Exception e) {
            return errorJson("JSON parse error: " + e.getMessage());
        }
    }

    // ── Error JSON factory ─────────────────────────────────────────────────────
    private static JSONObject errorJson(String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("status",  "error");
            o.put("message", msg != null ? msg : "Unknown error");
            return o;
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    // ── Main-thread dispatcher ─────────────────────────────────────────────────
    private static void post(Runnable r) {
        new Handler(Looper.getMainLooper()).post(r);
    }

    // ── Multipart helpers ──────────────────────────────────────────────────────

    /**
     * Writes a plain text field into a multipart body.
     */
    private static void writeTextField(DataOutputStream dos,
                                       String boundary,
                                       String fieldName,
                                       String value) throws IOException {
        dos.writeBytes("--" + boundary + "\r\n");
        dos.writeBytes("Content-Disposition: form-data; name=\""
                + fieldName + "\"\r\n\r\n");
        dos.write(value.getBytes(StandardCharsets.UTF_8));
        dos.writeBytes("\r\n");
    }

    /**
     * Writes a binary file field into a multipart body.
     *
     * @param fieldName  form field name (e.g. "image")
     * @param fileName   file name hint  (e.g. "capture.jpg")
     * @param mimeType   MIME type       (e.g. "image/jpeg")
     * @param data       raw bytes to upload
     */
    private static void writeFileField(DataOutputStream dos,
                                       String boundary,
                                       String fieldName,
                                       String fileName,
                                       String mimeType,
                                       byte[] data) throws IOException {
        dos.writeBytes("--" + boundary + "\r\n");
        dos.writeBytes("Content-Disposition: form-data; name=\""
                + fieldName + "\"; filename=\"" + fileName + "\"\r\n");
        dos.writeBytes("Content-Type: " + mimeType + "\r\n\r\n");
        dos.write(data);
        dos.writeBytes("\r\n");
    }



    public interface LoginCallback {
        void onResult(boolean success, JSONObject json);
    }


    public interface SimpleCallback {
        void onResult(JSONObject json);
    }
}