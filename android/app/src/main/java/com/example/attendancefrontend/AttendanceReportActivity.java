package com.example.attendancefrontend;

import android.os.Bundle;
import android.view.View;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * AttendanceReportActivity  v2.2  – FIXED
 * ─────────────────────────────────────────
 * ERROR FIXED:
 *   AttendanceModel was called with wrong param order + wrong count.
 *   Constructor is: (pin, name, department, college, time, date,
 *                    status, totalDays, presentDays, percentage)
 *
 *   Previous code passed college before department (swapped).
 *   Also attempted to pass "recent_status" as "time" — now fixed.
 *
 * Layout: activity_attendance_report.xml
 * IDs: recyclerView, progressBar, btnShare, btnSendAll, swipeRefresh
 */
public class AttendanceReportActivity extends AppCompatActivity {

    // ── Views ──────────────────────────────────────────────────────────────────
    private RecyclerView       recyclerView;
    private ProgressBar        progressBar;
    private Button             btnShare;
    private Button             btnSendAll;
    private SwipeRefreshLayout swipeRefresh;

    // ── Data ───────────────────────────────────────────────────────────────────
    private AttendanceAdapter           adapter;
    private final List<AttendanceModel> list = new ArrayList<>();

    // =========================================================================
    //  LIFECYCLE
    // =========================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_attendance_report);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Attendance Report");
        }

        bindViews();
        setupRecyclerView();
        setupListeners();
        loadReport();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    // ── Bind views ─────────────────────────────────────────────────────────────
    private void bindViews() {
        recyclerView = findViewById(R.id.recyclerView);
        progressBar  = findViewById(R.id.progressBar);
        btnShare     = findViewById(R.id.btnShare);
        btnSendAll   = findViewById(R.id.btnSendAll);
        swipeRefresh = findViewById(R.id.swipeRefresh);
    }

    // ── RecyclerView ───────────────────────────────────────────────────────────
    private void setupRecyclerView() {
        if (recyclerView == null) return;
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new AttendanceAdapter(list);
        recyclerView.setAdapter(adapter);
    }

    // ── Listeners ──────────────────────────────────────────────────────────────
    private void setupListeners() {
        if (btnShare   != null) btnShare.setOnClickListener(v   -> shareStudentReport());
        if (btnSendAll != null) btnSendAll.setOnClickListener(v -> sendAllReports());
        if (swipeRefresh != null)
            swipeRefresh.setOnRefreshListener(this::loadReport);
    }

    // =========================================================================
    //  LOAD   GET /attendance_report
    // =========================================================================
    private void loadReport() {
        setLoading(true);

        ApiClient.getAttendanceReport(this, json -> {
            // ✅ setRefreshing inside callback
            if (swipeRefresh != null) swipeRefresh.setRefreshing(false);
            setLoading(false);

            if (json == null) { toast("Server not responding"); return; }
            if (!"success".equalsIgnoreCase(json.optString("status"))) {
                toast(json.optString("message", "Failed to load report"));
                return;
            }

            JSONArray arr = json.optJSONArray("data");
            list.clear();

            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;

                    // Backend response fields from /attendance_report:
                    //  pin, name, college, department, gender,
                    //  present_days, absent_days, total_days,
                    //  percentage, recent_status, records[]

                    // ✅ FIX: correct 10-param order:
                    //   (pin, name, department, college, time, date,
                    //    status, totalDays, presentDays, percentage)
                    list.add(new AttendanceModel(
                            o.optString("pin",        ""),           // pin
                            o.optString("name",       ""),           // name
                            o.optString("department", ""),           // department ← correct position
                            o.optString("college",    ""),           // college    ← correct position
                            "",                                       // time  (not available at report level)
                            "",                                       // date  (not available at report level)
                            o.optString("recent_status", "—"),       // status
                            String.valueOf(o.optInt("total_days",    0)),   // totalDays
                            String.valueOf(o.optInt("present_days",  0)),   // presentDays
                            String.format(Locale.getDefault(), "%.1f%%",
                                    o.optDouble("percentage", 0.0))         // percentage
                    ));
                }
            }

            if (adapter != null) adapter.notifyDataSetChanged();
            if (list.isEmpty()) toast("No attendance records found");
        });
    }

    // =========================================================================
    //  SHARE  →  POST /send_individual_report
    // =========================================================================
    private void shareStudentReport() {
        if (list.isEmpty()) { toast("No data available"); return; }

        EditText etPin = new EditText(this);
        etPin.setHint("Enter student PIN");
        etPin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);

        new AlertDialog.Builder(this)
                .setTitle("Share Student Report")
                .setMessage("Enter student PIN to email their report:")
                .setView(etPin)
                .setPositiveButton("Send", (d, w) -> {
                    String pin = etPin.getText().toString().trim();
                    if (pin.isEmpty()) { toast("PIN required"); return; }
                    setLoading(true);
                    ApiClient.sendIndividualReport(this, pin, j -> {
                        setLoading(false);
                        toast(j != null
                                ? j.optString("message", "Report sent")
                                : "Server error");
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // =========================================================================
    //  SEND ALL  →  POST /send_all_reports
    // =========================================================================
    private void sendAllReports() {
        if (list.isEmpty()) { toast("No data to send"); return; }

        EditText etAdmin = new EditText(this);
        etAdmin.setHint("Admin / Principal email");
        etAdmin.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);

        new AlertDialog.Builder(this)
                .setTitle("Send All Reports")
                .setMessage("Individual reports → each student email.\nFull summary → admin email:")
                .setView(etAdmin)
                .setPositiveButton("Send All", (d, w) -> {
                    String adminEmail = etAdmin.getText().toString().trim();
                    if (adminEmail.isEmpty()) adminEmail = "";
                    setLoading(true);
                    final String finalEmail = adminEmail;
                    ApiClient.sendAllReports(this, finalEmail, j -> {
                        setLoading(false);
                        if (j == null) { toast("Server error"); return; }
                        toast(j.optString("message", "Reports dispatched")
                                + "\nEmails sent: " + j.optInt("individual_emails", 0));
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private void setLoading(boolean on) {
        if (progressBar != null) progressBar.setVisibility(on ? View.VISIBLE : View.GONE);
        if (btnShare    != null) btnShare.setEnabled(!on);
        if (btnSendAll  != null) btnSendAll.setEnabled(!on);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }
}