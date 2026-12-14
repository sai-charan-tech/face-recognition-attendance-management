package com.example.attendancefrontend;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * DashboardActivity v4.0
 *
 * Layout changes (activity_dashboard.xml v4):
 *  • HEADER  : College name + "● ACTIVE" badge + live date-time
 *  • STATS   : 2×2 GridLayout  →  Total | Present / Absent | Overall%
 *  • MENU    : 2×3 GridLayout  →  Register | Mark /
 *                                  Report   | Today /
 *                                  Analytics| Admin
 *
 * All view IDs are unchanged from v3 so this file only needs:
 *  1. SwipeRefreshLayout colour tweak (dark theme cyan)
 *  2. No structural changes — bindViews / setupCardClicks / loadStats
 *     all remain identical.
 */
public class DashboardActivity extends AppCompatActivity {

    // ── Views ──────────────────────────────────────────────────────────────
    private TextView tvAdminName;
    private TextView tvDateTime;
    private TextView tvTotalStudents;
    private TextView tvPresentToday;
    private TextView tvAbsentToday;
    private TextView tvOverallPct;

    private View cardRegisterStudent;
    private View cardAttendanceMark;
    private View cardAttendanceReport;
    private View cardTodayAttendance;
    private View cardAnalytics;
    private View cardAdminPanel;

    private SwipeRefreshLayout swipeRefresh;

    // ── Clock ──────────────────────────────────────────────────────────────
    private final Handler  clockHandler  = new Handler(Looper.getMainLooper());
    private final Runnable clockRunnable = new Runnable() {
        @Override public void run() {
            updateDateTime();
            clockHandler.postDelayed(this, 1_000);
        }
    };
    private final SimpleDateFormat dtFmt =
            new SimpleDateFormat("EEE, dd MMM yyyy  HH:mm:ss", Locale.getDefault());

    // ── Retry ──────────────────────────────────────────────────────────────
    private static final int  MAX_RETRIES    = 3;
    private static final long RETRY_DELAY_MS = 2_000L;
    private int retryCount = 0;

    // ══════════════════════════════════════════════════════════════════════
    //  LIFECYCLE
    // ══════════════════════════════════════════════════════════════════════
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);
        bindViews();
        setupCardClicks();
        loadAdminName();
        setupSwipeRefresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        clockHandler.post(clockRunnable);
        retryCount = 0;
        loadStats();
    }

    @Override
    protected void onPause() {
        super.onPause();
        clockHandler.removeCallbacksAndMessages(null);
    }

    // ── Bind views ─────────────────────────────────────────────────────────
    private void bindViews() {
        tvAdminName          = findViewById(R.id.tvAdminName);
        tvDateTime           = findViewById(R.id.tvDateTime);
        tvTotalStudents      = findViewById(R.id.tvTotalStudents);
        tvPresentToday       = findViewById(R.id.tvPresentToday);
        tvAbsentToday        = findViewById(R.id.tvAbsentToday);
        tvOverallPct         = findViewById(R.id.tvOverallPct);

        cardRegisterStudent  = findViewById(R.id.cardRegisterStudent);
        cardAttendanceMark   = findViewById(R.id.cardAttendanceMark);
        cardAttendanceReport = findViewById(R.id.cardAttendanceReport);
        cardTodayAttendance  = findViewById(R.id.cardTodayAttendance);
        cardAnalytics        = findViewById(R.id.cardAnalytics);
        cardAdminPanel       = findViewById(R.id.cardAdminPanel);

        swipeRefresh         = findViewById(R.id.swipeRefresh);
    }

    // ── Navigation cards ───────────────────────────────────────────────────
    private void setupCardClicks() {
        nav(cardRegisterStudent,  RegisterStudentActivity.class);
        nav(cardAttendanceMark,   AttendanceMarkActivity.class);
        nav(cardAttendanceReport, AttendanceDetailsActivity.class);
        nav(cardTodayAttendance,  TodayAttendanceActivity.class);
        nav(cardAnalytics,        AttendanceAnalyticsActivity.class);
        nav(cardAdminPanel,       AdminPanelActivity.class);
    }

    private void nav(View card, Class<?> target) {
        if (card != null)
            card.setOnClickListener(v -> startActivity(new Intent(this, target)));
    }

    // ── SwipeRefresh ───────────────────────────────────────────────────────
    private void setupSwipeRefresh() {
        if (swipeRefresh != null) {
            // Cyan spinner to match the dark neon theme
            swipeRefresh.setColorSchemeColors(0xFF00C8FF, 0xFF00FF64);
            swipeRefresh.setProgressBackgroundColorSchemeColor(0xFF0A1628);
            swipeRefresh.setOnRefreshListener(() -> {
                retryCount = 0;
                loadStats();
            });
        }
    }

    // ── Admin name ─────────────────────────────────────────────────────────
    private void loadAdminName() {
        SharedPreferences prefs =
                getSharedPreferences("AttendanceApp", MODE_PRIVATE);
        safe(tvAdminName, "Welcome, " + prefs.getString("admin_name", "Admin"));
    }

    // ── Load stats  GET /dashboard_stats  (silent retry) ──────────────────
    private void loadStats() {
        ApiClient.getDashboardStats(this, json -> {
            if (swipeRefresh != null) swipeRefresh.setRefreshing(false);

            if (json == null || !"success".equalsIgnoreCase(json.optString("status"))) {

                String msg = json != null ? json.optString("message", "") : "";
                boolean isConnectError =
                        msg.toLowerCase().contains("connect")
                                || msg.toLowerCase().contains("failed")
                                || msg.toLowerCase().contains("timeout")
                                || msg.toLowerCase().contains("econnrefused")
                                || msg.isEmpty();

                if (isConnectError && retryCount < MAX_RETRIES) {
                    retryCount++;
                    clockHandler.postDelayed(() -> {
                        if (!isFinishing()) loadStats();
                    }, RETRY_DELAY_MS);
                } else if (!isConnectError) {
                    Toast.makeText(this,
                            "Stats error: " + msg, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this,
                            "⚠ Server unreachable. Start Flask and swipe to refresh.",
                            Toast.LENGTH_LONG).show();
                    retryCount = 0;
                }
                return;
            }

            // ── Success ────────────────────────────────────────────────────
            retryCount = 0;
            safe(tvTotalStudents, String.valueOf(json.optInt("total_students", 0)));
            safe(tvPresentToday,  String.valueOf(json.optInt("present_today",  0)));
            safe(tvAbsentToday,   String.valueOf(json.optInt("absent_today",   0)));
            double pct = json.optDouble("overall_pct", 0.0);
            safe(tvOverallPct, String.format(Locale.getDefault(), "%.1f%%", pct));
        });
    }

    // ── Clock ──────────────────────────────────────────────────────────────
    private void updateDateTime() {
        safe(tvDateTime, dtFmt.format(new Date()));
    }

    private void safe(TextView tv, String text) {
        if (tv != null) tv.setText(text);
    }
}