package com.example.attendancefrontend;

import android.os.Bundle;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * StudentDetailsActivity  v2.0  – FIXED
 * ────────────────────────────────────────
 * ERROR FIXED:
 *   AttendanceModel was being called with 9 params (separate timeIn + timeOut).
 *   The canonical AttendanceModel has a 10-param constructor:
 *   (pin, name, department, college, time, date, status, totalDays, presentDays, percentage)
 *
 *   FIX: combine timeIn + timeOut into "time" field as "IN: xx  OUT: xx"
 *   and pass all 10 params correctly.
 *
 * Also note: class is named StudentDetailsActivity (with 's') to match
 * the file the project already has. AttendanceDetailsActivity references
 * StudentDetailActivity (no 's') — both exist; this is the one that
 * loads history for a single student.
 *
 * Layout: activity_attendance_details.xml (reused)
 */
public class StudentDetailsActivity extends AppCompatActivity {

    // ── Views ──────────────────────────────────────────────────────────────────
    private TextView     tvStudentName;
    private TextView     tvPin;
    private TextView     tvPercentage;
    private TextView     tvPresentDays;
    private TextView     tvAbsentDays;
    private TextView     tvWorkingDays;
    private TextView     tvDateTime;
    private TextView     tvEmpty;
    private RecyclerView recyclerView;
    private ProgressBar  progressBar;

    // ── Data ───────────────────────────────────────────────────────────────────
    private String studentPin  = "";
    private String studentName = "";

    private AttendanceAdapter           adapter;
    private final List<AttendanceModel> records = new ArrayList<>();

    // =========================================================================
    //  LIFECYCLE
    // =========================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_attendance_details);

        studentPin  = getIntent().getStringExtra("pin");
        studentName = getIntent().getStringExtra("name");
        if (studentPin  == null) studentPin  = "";
        if (studentName == null) studentName = "Student";

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(studentName);
        }

        bindViews();
        setupRecyclerView();
        loadHistory();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    // ── Bind views ─────────────────────────────────────────────────────────────
    private void bindViews() {
        // Reusing activity_attendance_details.xml IDs
        tvStudentName = findViewById(R.id.tvTitle);
        tvPin         = findViewById(R.id.tvPin);
        tvPercentage  = findViewById(R.id.tvPercentage);
        tvPresentDays = findViewById(R.id.tvPresentDays);
        tvAbsentDays  = findViewById(R.id.tvAbsentDays);
        tvWorkingDays = findViewById(R.id.tvTotalStudents);
        tvDateTime    = findViewById(R.id.tvDateTime);
        tvEmpty       = findViewById(R.id.tvEmpty);
        recyclerView  = findViewById(R.id.recyclerView);
        progressBar   = findViewById(R.id.progressBar);

        safe(tvStudentName, studentName);
        safe(tvPin, "PIN: " + studentPin);
        safe(tvDateTime, new SimpleDateFormat(
                "EEE, dd MMM yyyy  HH:mm", Locale.getDefault()).format(new Date()));
    }

    // ── RecyclerView ───────────────────────────────────────────────────────────
    private void setupRecyclerView() {
        adapter = new AttendanceAdapter(records);
        if (recyclerView != null) {
            recyclerView.setLayoutManager(new LinearLayoutManager(this));
            recyclerView.setAdapter(adapter);
        }
    }

    // =========================================================================
    //  LOAD HISTORY   GET /attendance_history/<pin>
    // =========================================================================
    private void loadHistory() {
        if (studentPin.isEmpty()) {
            Toast.makeText(this, "No PIN provided", Toast.LENGTH_SHORT).show();
            return;
        }
        showProgress(true);

        ApiClient.getAttendanceHistory(this, studentPin, json -> {
            showProgress(false);

            if (json == null || !"success".equalsIgnoreCase(json.optString("status"))) {
                Toast.makeText(this,
                        json != null
                                ? json.optString("message", "Failed to load history")
                                : "Server not responding",
                        Toast.LENGTH_SHORT).show();
                showEmpty(true);
                return;
            }

            // Summary
            int    workingDays = json.optInt   ("working_days", 0);
            int    presentDays = json.optInt   ("present_days", 0);
            double pct         = json.optDouble("percentage",   0.0);
            int    absentDays  = Math.max(0, workingDays - presentDays);

            safe(tvWorkingDays, String.valueOf(workingDays));
            safe(tvPresentDays, String.valueOf(presentDays));
            safe(tvAbsentDays,  String.valueOf(absentDays));
            safe(tvPercentage,
                    String.format(Locale.getDefault(), "%.1f%%", pct));

            // Records — map to 10-param AttendanceModel
            JSONArray arr = json.optJSONArray("records");
            records.clear();

            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;

                    String timeIn  = o.optString("time_in",  "—");
                    String timeOut = o.optString("time_out", "—");

                    // Combine into single "time" string for display
                    // ✅ FIX: AttendanceModel has 10 params, no separate timeIn/timeOut
                    String combinedTime = "IN: " + timeIn + "  OUT: " + timeOut;

                    // ✅ FIX: percentage_credit is a double → convert to String
                    double credit = o.optDouble("percentage_credit", 0.0);
                    String creditStr = String.format(Locale.getDefault(), "%.2f", credit);

                    records.add(new AttendanceModel(
                            o.optString("pin_number",   studentPin),   // pin
                            o.optString("student_name", studentName),  // name
                            o.optString("department",   ""),           // department
                            o.optString("college_name", ""),           // college
                            combinedTime,                               // time (IN+OUT)
                            o.optString("att_date",     "—"),          // date
                            o.optString("status",       "Absent"),     // status
                            String.valueOf(workingDays),               // totalDays
                            String.valueOf(presentDays),               // presentDays
                            creditStr                                   // percentage
                    ));
                }
            }

            if (adapter != null) adapter.notifyDataSetChanged();
            showEmpty(records.isEmpty());
        });
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private void showProgress(boolean show) {
        if (progressBar != null)
            progressBar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void showEmpty(boolean empty) {
        if (tvEmpty      != null) tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (recyclerView != null) recyclerView.setVisibility(empty ? View.GONE  : View.VISIBLE);
    }

    private void safe(TextView tv, String text) {
        if (tv != null) tv.setText(text);
    }
}