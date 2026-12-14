package com.example.attendancefrontend;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.*;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * AttendanceMarkActivity  v2.0  – FIXED
 * ───────────────────────────────────────
 * ERRORS FIXED:
 *   1. btnBack ID removed — no such ID in activity_attendance_mark.xml
 *      (layout has btnClear, btnBackspace, btnFaceScan, btn0–btn9 only)
 *   2. tvDate / tvTime IDs matched to XML (tvDate, tvTime)
 *   3. tvStudentPreview null-safe (optional view in layout)
 *   4. locationClient initialized in onCreate before permission check
 */
public class AttendanceMarkActivity extends AppCompatActivity {

    private static final int LOC_REQUEST = 1001;

    // ── Views ──────────────────────────────────────────────────────────────────
    private TextView    tvDate;            // R.id.tvDate   (from XML)
    private TextView    tvTime;            // R.id.tvTime
    private TextView    tvPinDisplay;      // R.id.tvPinDisplay
    private TextView    tvStudentPreview;  // R.id.tvStudentPreview  (optional)
    private ProgressBar progressBar;       // R.id.progressBar
    private Button      btnFaceScan;       // R.id.btnFaceScan
    private Button      btnClear;          // R.id.btnClear
    private Button      btnBackspace;      // R.id.btnBackspace

    // ── GPS ────────────────────────────────────────────────────────────────────
    private FusedLocationProviderClient locationClient;
    private double currentLat = 0.0;
    private double currentLon = 0.0;

    // ── PIN state ──────────────────────────────────────────────────────────────
    private final StringBuilder pinBuilder = new StringBuilder();

    // ── Clock ──────────────────────────────────────────────────────────────────
    private final Handler  clockHandler  = new Handler(Looper.getMainLooper());
    private final Runnable clockRunnable = new Runnable() {
        @Override public void run() {
            updateClock();
            clockHandler.postDelayed(this, 1_000);
        }
    };

    // =========================================================================
    //  LIFECYCLE
    // =========================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_attendance_mark);

        // Initialize GPS client BEFORE any permission check
        locationClient = LocationServices.getFusedLocationProviderClient(this);

        bindViews();
        setupNumericKeypad();
        setupButtons();
        requestLocationPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        clockHandler.post(clockRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        clockHandler.removeCallbacks(clockRunnable);
    }

    // ── View binding ───────────────────────────────────────────────────────────
    private void bindViews() {
        tvDate           = findViewById(R.id.tvDate);
        tvTime           = findViewById(R.id.tvTime);
        tvPinDisplay     = findViewById(R.id.tvPinDisplay);
        tvStudentPreview = findViewById(R.id.tvStudentPreview);  // optional
        progressBar      = findViewById(R.id.progressBar);
        btnFaceScan      = findViewById(R.id.btnFaceScan);
        btnClear         = findViewById(R.id.btnClear);
        btnBackspace     = findViewById(R.id.btnBackspace);

        // ✅ FIX: btnBack does NOT exist in activity_attendance_mark.xml
        // The XML layout (RelativeLayout) has no back button.
        // Use the system back button (onBackPressed) instead — no code needed.

        updatePinDisplay();
    }

    // ── Numeric keypad ─────────────────────────────────────────────────────────
    private void setupNumericKeypad() {
        int[] ids = {
                R.id.btn0, R.id.btn1, R.id.btn2, R.id.btn3, R.id.btn4,
                R.id.btn5, R.id.btn6, R.id.btn7, R.id.btn8, R.id.btn9
        };
        for (int i = 0; i < ids.length; i++) {
            final String digit = String.valueOf(i);
            View btn = findViewById(ids[i]);
            if (btn != null) btn.setOnClickListener(v -> appendPin(digit));
        }
    }

    // ── Action buttons ─────────────────────────────────────────────────────────
    private void setupButtons() {
        if (btnClear     != null) btnClear.setOnClickListener(v     -> clearPin());
        if (btnBackspace != null) btnBackspace.setOnClickListener(v -> backspacePin());
        if (btnFaceScan  != null) {
            btnFaceScan.setEnabled(false);
            btnFaceScan.setOnClickListener(v -> onFaceScanClicked());
        }
    }

    // ── PIN logic ──────────────────────────────────────────────────────────────
    private void appendPin(String digit) {
        if (pinBuilder.length() >= 6) return;
        pinBuilder.append(digit);
        updatePinDisplay();
        updateFaceScanButton();
        if (pinBuilder.length() == 6) previewStudent();
    }

    private void backspacePin() {
        if (pinBuilder.length() > 0) {
            pinBuilder.deleteCharAt(pinBuilder.length() - 1);
            updatePinDisplay();
            updateFaceScanButton();
            clearPreview();
        }
    }

    private void clearPin() {
        pinBuilder.setLength(0);
        updatePinDisplay();
        updateFaceScanButton();
        clearPreview();
    }

    private void updatePinDisplay() {
        if (tvPinDisplay == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            sb.append(i < pinBuilder.length() ? "●" : "○");
            if (i < 5) sb.append("  ");
        }
        tvPinDisplay.setText(sb.toString());
    }

    private void updateFaceScanButton() {
        if (btnFaceScan != null)
            btnFaceScan.setEnabled(pinBuilder.length() == 6);
    }

    private void clearPreview() {
        if (tvStudentPreview != null) {
            tvStudentPreview.setText("");
            tvStudentPreview.setVisibility(View.GONE);
        }
    }

    // ── Preview student when 6 digits entered ──────────────────────────────────
    private void previewStudent() {
        String pin = pinBuilder.toString();
        ApiClient.verifyPin(this, pin, json -> {
            if (json == null) return;
            String status = json.optString("status", "");
            if ("success".equals(status) || "warning".equals(status)) {
                JSONObject data = json.optJSONObject("data");
                if (data != null && tvStudentPreview != null) {
                    String name = data.optString("student_name", "");
                    String dept = data.optString("department",   "");
                    if (!name.isEmpty()) {
                        tvStudentPreview.setText("👤 " + name + "  ·  " + dept);
                        tvStudentPreview.setVisibility(View.VISIBLE);
                    }
                }
            }
        });
    }

    // ── Face Scan clicked ──────────────────────────────────────────────────────
    private void onFaceScanClicked() {
        String pin = pinBuilder.toString().trim();
        if (pin.length() < 6) {
            showError("Invalid PIN", "Please enter a complete 6-digit PIN.");
            return;
        }

        setLoading(true);

        ApiClient.verifyPin(this, pin, json -> {
            setLoading(false);
            if (json == null) {
                showError("Server Error", "Could not connect to server.");
                return;
            }
            switch (json.optString("status", "error")) {
                case "error":
                    showError("PIN Not Found",
                            json.optString("message", "PIN is not registered."));
                    break;
                case "warning":
                    new AlertDialog.Builder(this)
                            .setTitle("⚠ Model Not Trained")
                            .setMessage(json.optString("message",
                                    "Face model not trained yet.")
                                    + "\n\nProceed anyway?")
                            .setPositiveButton("Proceed",
                                    (d, w) -> fetchLocationAndOpen(pin))
                            .setNegativeButton("Cancel", null)
                            .show();
                    break;
                default:
                    fetchLocationAndOpen(pin);
            }
        });
    }

    // ── Fetch GPS then launch FaceScanActivity ─────────────────────────────────
    private void fetchLocationAndOpen(String pin) {
        if (ActivityCompat.checkSelfPermission(this,
                Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            launchFaceScan(pin, 0.0, 0.0);
            return;
        }
        locationClient.getLastLocation()
                .addOnSuccessListener(loc -> {
                    if (loc != null) {
                        currentLat = loc.getLatitude();
                        currentLon = loc.getLongitude();
                    }
                    launchFaceScan(pin, currentLat, currentLon);
                })
                .addOnFailureListener(e -> launchFaceScan(pin, 0.0, 0.0));
    }

    private void launchFaceScan(String pin, double lat, double lon) {
        Intent intent = new Intent(this, FaceScanActivity.class);
        intent.putExtra("pin",       pin);
        intent.putExtra("latitude",  lat);
        intent.putExtra("longitude", lon);
        startActivity(intent);
    }

    // ── Location permission ────────────────────────────────────────────────────
    private void requestLocationPermission() {
        if (ActivityCompat.checkSelfPermission(this,
                Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION},
                    LOC_REQUEST);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code,
                                           @NonNull String[] perms,
                                           @NonNull int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        // GPS is optional — attendance still works with lat=0, lon=0
    }

    // ── Clock ──────────────────────────────────────────────────────────────────
    private void updateClock() {
        Date now = new Date();
        if (tvTime != null)
            tvTime.setText(new SimpleDateFormat("HH:mm:ss",
                    Locale.getDefault()).format(now));
        if (tvDate != null)
            tvDate.setText(new SimpleDateFormat("EEE, dd MMM yyyy",
                    Locale.getDefault()).format(now));
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private void setLoading(boolean on) {
        if (progressBar != null)
            progressBar.setVisibility(on ? View.VISIBLE : View.GONE);
        if (btnFaceScan != null)
            btnFaceScan.setEnabled(!on);
    }

    private void showError(String title, String msg) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("OK", null)
                .show();
    }
}