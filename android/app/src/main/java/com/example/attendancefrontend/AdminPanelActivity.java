package com.example.attendancefrontend;


import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

public class AdminPanelActivity extends AppCompatActivity {

    // ── Stats labels ──────────────────────────────────────────────────────────
    private TextView tvTotalStudents;
    private TextView tvTrainedStudents;
    private TextView tvTodayPresent;
    private TextView tvTodayAbsent;
    private TextView tvAvgAttendance;
    private TextView tvTotalDays;
    private TextView tvModelStatus;
    private TextView tvAiAccuracy;

    // ── Action buttons ────────────────────────────────────────────────────────
    private Button   btnSendAllReports;
    private Button   btnSendFullReport;
    private Button   btnRetrainModel;
    private Button   btnClearData;
    private EditText etReportEmail;
    private ProgressBar progressBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin_panel);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Admin Panel");
        }

        bindViews();
        setListeners();
        loadStats();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadStats();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    // ── Bind views ────────────────────────────────────────────────────────────
    private void bindViews() {
        tvTotalStudents   = findViewById(R.id.tvTotalStudents);
        tvTrainedStudents = findViewById(R.id.tvTrainedStudents);
        tvTodayPresent    = findViewById(R.id.tvTodayPresent);
        tvTodayAbsent     = findViewById(R.id.tvTodayAbsent);
        tvAvgAttendance   = findViewById(R.id.tvAvgAttendance);
        tvTotalDays       = findViewById(R.id.tvTotalDays);
        tvModelStatus     = findViewById(R.id.tvModelStatus);
        tvAiAccuracy      = findViewById(R.id.tvAiAccuracy);

        btnSendAllReports = findViewById(R.id.btnSendAllReports);
        btnSendFullReport = findViewById(R.id.btnSendFullReport);
        btnRetrainModel   = findViewById(R.id.btnRetrainModel);
        btnClearData      = findViewById(R.id.btnClearData);
        etReportEmail     = findViewById(R.id.etReportEmail);
        progressBar       = findViewById(R.id.progressBar);
    }

    // ── Listeners ─────────────────────────────────────────────────────────────
    private void setListeners() {
        if (btnSendAllReports != null)
            btnSendAllReports.setOnClickListener(v -> sendAllReports());
        if (btnSendFullReport != null)
            btnSendFullReport.setOnClickListener(v -> sendFullReport());
        if (btnRetrainModel   != null)
            btnRetrainModel.setOnClickListener(v   -> retrainModel());
        if (btnClearData      != null)
            btnClearData.setOnClickListener(v      -> confirmClearData());
    }

    // ── Load stats  GET /dashboard_stats ─────────────────────────────────────
    private void loadStats() {
        showProgress(true);

        ApiClient.getAdminStats(this, json -> {
            showProgress(false);
            if (json == null) {
                toast("Could not connect to server");
                return;
            }
            if (!"success".equalsIgnoreCase(json.optString("status"))) {
                toast("Error: " + json.optString("message", "Unknown error"));
                return;
            }

            // Backend field names from /dashboard_stats (app.py v2.0)
            safe(tvTotalStudents,   String.valueOf(json.optInt("total_students",   0)));
            safe(tvTrainedStudents, String.valueOf(json.optInt("trained_students", 0)));
            safe(tvTodayPresent,    String.valueOf(json.optInt("present_today",    0)));
            safe(tvTodayAbsent,     String.valueOf(json.optInt("absent_today",     0)));
            safe(tvAvgAttendance,   String.format("%.1f%%", json.optDouble("overall_pct", 0.0)));
            safe(tvTotalDays,       String.valueOf(json.optInt("working_days", 0)));
            safe(tvAiAccuracy,      String.format("%.1f%%", json.optDouble("ai_accuracy", 90.0)));

            boolean loaded = json.optBoolean("model_loaded", false);
            if (tvModelStatus != null) {
                tvModelStatus.setText(loaded ? "✅ LBPH Model: Loaded" : "⚠ Model Not Loaded");
                tvModelStatus.setTextColor(loaded
                        ? 0xFF2E7D32   // green
                        : 0xFFF57F17); // amber
            }
        });
    }

    // ── Send all reports  POST /send_all_reports ──────────────────────────────
    private void sendAllReports() {
        String email = emailFromField();
        if (email == null) return;

        showProgress(true);
        setButtons(false);

        ApiClient.sendAllReports(this, email, json -> {
            showProgress(false);
            setButtons(true);
            if (json == null) { toast("Server error"); return; }

            boolean ok = "success".equalsIgnoreCase(json.optString("status"));
            if (ok) {
                toast("✅ Sent " + json.optInt("individual_emails", 0)
                        + " individual reports + full report to " + email);
            } else {
                toast("❌ " + json.optString("message", "Unknown error"));
            }
        });
    }

    // ── Send full report  POST /send_full_report ──────────────────────────────
    private void sendFullReport() {
        String email = emailFromField();
        if (email == null) return;

        showProgress(true);
        setButtons(false);

        ApiClient.sendFullReport(this, email, json -> {
            showProgress(false);
            setButtons(true);
            if (json == null) { toast("Server error"); return; }
            boolean ok = "success".equalsIgnoreCase(json.optString("status"));
            toast(ok ? "✅ Full report sent to " + email
                    : "❌ " + json.optString("message", "Unknown error"));
        });
    }

    // ── Retrain LBPH model  POST /train ──────────────────────────────────────
    private void retrainModel() {
        showProgress(true);
        if (btnRetrainModel != null) btnRetrainModel.setEnabled(false);

        ApiClient.trainModel(this, json -> {
            showProgress(false);
            if (btnRetrainModel != null) btnRetrainModel.setEnabled(true);

            if (json == null) { toast("Server error"); return; }
            boolean ok = "success".equalsIgnoreCase(json.optString("status"));
            if (ok) {
                toast("✅ Training started on server. Model will reload shortly.");
                // Refresh stats after 4 s to pick up model_loaded = true
                new Handler(Looper.getMainLooper())
                        .postDelayed(this::loadStats, 4_000);
            } else {
                toast("❌ " + json.optString("message", "Retrain failed"));
            }
        });
    }

    // ── Confirm clear data ────────────────────────────────────────────────────
    private void confirmClearData() {
        new AlertDialog.Builder(this)
                .setTitle("⚠ Clear Attendance Data")
                .setMessage("This action is managed server-side.\n\n"
                        + "To clear today's records, use your Flask admin console "
                        + "or implement the DELETE endpoint.\n\n"
                        + "Would you like to retrain the model instead?")
                .setPositiveButton("Retrain Model", (d, w) -> retrainModel())
                .setNegativeButton("Cancel", null)
                .setIcon(android.R.drawable.ic_dialog_alert)
                .show();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────
    private String emailFromField() {
        if (etReportEmail == null) return "";
        String email = etReportEmail.getText().toString().trim();
        if (email.isEmpty()) {
            etReportEmail.setError("Enter email address");
            etReportEmail.requestFocus();
            return null;
        }
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            etReportEmail.setError("Invalid email");
            etReportEmail.requestFocus();
            return null;
        }
        return email;
    }

    private void showProgress(boolean show) {
        if (progressBar != null)
            progressBar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void setButtons(boolean enabled) {
        if (btnSendAllReports != null) btnSendAllReports.setEnabled(enabled);
        if (btnSendFullReport != null) btnSendFullReport.setEnabled(enabled);
        if (btnRetrainModel   != null) btnRetrainModel.setEnabled(enabled);
    }

    private void safe(TextView tv, String text) {
        if (tv != null) tv.setText(text);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}