package com.example.attendancefrontend;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * FaceScanActivity  v2.0  – FIXED
 * ─────────────────────────────────
 * ERRORS FIXED:
 *   1. markAttendance() parameter order was WRONG:
 *      Original:  markAttendance(ctx, pin, capturedPhotoBase64, lat, lon, cb)
 *      ApiClient: markAttendance(ctx, pin, lat, lon, photoBase64, cb)
 *      FIXED:     now passes (this, pin, latitude, longitude, capturedPhotoBase64, json -> …)
 *
 *   2. longitude variable shadowing — captured latitude/longitude from Intent
 *      are now used correctly (no local variable clash)
 *
 * Layout IDs used (activity_face_scan.xml):
 *   previewView, tvScanStatus, tvMatchName, tvMatchDept, tvConfidence,
 *   btnMarkAttendance, btnRetry, progressBar, layoutMatchResult, btnClose
 */
public class FaceScanActivity extends AppCompatActivity {

    private static final String TAG            = "FaceScanActivity";
    private static final int    CAMERA_REQUEST = 2001;
    private static final long   SCAN_INTERVAL  = 2_000L; // ms between recognition calls

    // ── Extras from Intent ────────────────────────────────────────────────────
    private String enteredPin   = "";   // PIN the user typed in AttendanceMarkActivity
    private double gpsLatitude  = 0.0; // FIXED: renamed from "latitude"  to avoid shadowing
    private double gpsLongitude = 0.0; // FIXED: renamed from "longitude" to avoid shadowing

    // ── Views (IDs match activity_face_scan.xml) ──────────────────────────────
    private PreviewView previewView;
    private TextView    tvScanStatus;
    private TextView    tvMatchName;
    private TextView    tvMatchDept;
    private TextView    tvConfidence;
    private Button      btnMarkAttendance;
    private Button      btnRetry;
    private ProgressBar progressBar;
    private View        layoutMatchResult;

    // ── Camera / State ────────────────────────────────────────────────────────
    private ExecutorService cameraExecutor;
    private long    lastScanTime        = 0;
    private boolean scanning            = true;
    private boolean matched             = false;
    private String  capturedPhotoBase64 = "";
    private Bitmap  lastMatchedBitmap   = null; // kept for photo encoding

    // =========================================================================
    //  LIFECYCLE
    // =========================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_face_scan);

        // Read Intent extras
        enteredPin   = getIntent().getStringExtra("pin");
        gpsLatitude  = getIntent().getDoubleExtra("latitude",  0.0);
        gpsLongitude = getIntent().getDoubleExtra("longitude", 0.0);

        if (enteredPin == null || enteredPin.trim().isEmpty()) {
            Toast.makeText(this, "No PIN provided", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        bindViews();
        cameraExecutor = Executors.newSingleThreadExecutor();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA}, CAMERA_REQUEST);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (cameraExecutor != null) cameraExecutor.shutdown();
    }

    // ── Bind views ────────────────────────────────────────────────────────────
    private void bindViews() {
        previewView       = findViewById(R.id.previewView);
        tvScanStatus      = findViewById(R.id.tvScanStatus);
        tvMatchName       = findViewById(R.id.tvMatchName);
        tvMatchDept       = findViewById(R.id.tvMatchDept);
        tvConfidence      = findViewById(R.id.tvConfidence);
        btnMarkAttendance = findViewById(R.id.btnMarkAttendance);
        btnRetry          = findViewById(R.id.btnRetry);
        progressBar       = findViewById(R.id.progressBar);
        layoutMatchResult = findViewById(R.id.layoutMatchResult);

        // Initial state
        if (layoutMatchResult != null) layoutMatchResult.setVisibility(View.GONE);
        if (btnMarkAttendance != null) btnMarkAttendance.setEnabled(false);

        safe(tvScanStatus, "📷 Scanning face… look at camera");

        // Buttons
        if (btnMarkAttendance != null)
            btnMarkAttendance.setOnClickListener(v -> markAttendance());

        if (btnRetry != null) {
            btnRetry.setOnClickListener(v -> resetScan());
        }

        View btnClose = findViewById(R.id.btnClose);
        if (btnClose != null) btnClose.setOnClickListener(v -> finish());
    }

    // =========================================================================
    //  CAMERA
    // =========================================================================
    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(this);

        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();

                Preview preview = new Preview.Builder().build();
                if (previewView != null)
                    preview.setSurfaceProvider(previewView.getSurfaceProvider());

                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                analysis.setAnalyzer(cameraExecutor, this::analyzeFrame);

                provider.unbindAll();
                provider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                        preview,
                        analysis);

            } catch (Exception e) {
                Log.e(TAG, "startCamera failed", e);
                safe(tvScanStatus, "❌ Camera error: " + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    // =========================================================================
    //  FRAME ANALYSIS  →  POST /recognize
    // =========================================================================
    @SuppressLint("UnsafeOptInUsageError")
    private void analyzeFrame(ImageProxy imageProxy) {
        long now = System.currentTimeMillis();
        if (!scanning || matched || (now - lastScanTime) < SCAN_INTERVAL) {
            imageProxy.close();
            return;
        }
        lastScanTime = now;

        Bitmap bmp = imageProxyToBitmap(imageProxy);
        imageProxy.close();
        if (bmp == null) return;

        byte[] jpeg = bitmapToJpeg(bmp, 75);
        safe(tvScanStatus, "🔍 Analysing face…");

        ApiClient.recognizeOnly(this, jpeg, gpsLatitude, gpsLongitude, json -> {
            if (json == null) {
                safe(tvScanStatus, "⚠ Server error – retrying…");
                return;
            }

            String status = json.optString("status", "error");

            if ("success".equalsIgnoreCase(status)) {
                JSONObject data = json.optJSONObject("data");
                if (data == null) return;

                String recognizedPin = data.optString("pin", "");

                // Verify matched PIN == entered PIN
                if (!recognizedPin.equals(enteredPin)) {
                    safe(tvScanStatus,
                            "❌ Face does not match PIN " + enteredPin
                                    + "\n(Recognised: " + data.optString("name") + ")");
                    return;
                }

                // ✅ Match confirmed
                matched             = true;
                scanning            = false;
                lastMatchedBitmap   = bmp;

                // Encode photo for backend
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 80, bos);
                capturedPhotoBase64 = Base64.encodeToString(
                        bos.toByteArray(), Base64.NO_WRAP);

                // Update UI
                String name       = data.optString("name",       "—");
                String dept       = data.optString("department", "—");
                int    confidence = data.optInt   ("confidence",  0);

                safe(tvScanStatus,  "✅ Face Matched!");
                safe(tvMatchName,   name);
                safe(tvMatchDept,   dept);
                safe(tvConfidence,  "AI Confidence: " + confidence + "%");

                if (layoutMatchResult != null)
                    runOnUiThread(() -> layoutMatchResult.setVisibility(View.VISIBLE));
                if (btnMarkAttendance != null)
                    runOnUiThread(() -> btnMarkAttendance.setEnabled(true));

            } else {
                safe(tvScanStatus,
                        "🔍 " + json.optString("message", "Scanning…"));
            }
        });
    }

    // =========================================================================
    //  MARK ATTENDANCE  →  POST /mark_attendance
    //
    //  ✅ FIX: correct ApiClient.markAttendance() signature:
    //     markAttendance(Context, String pin, double lat, double lon,
    //                    String photoBase64, SimpleCallback)
    // =========================================================================
    private void markAttendance() {
        if (btnMarkAttendance != null) btnMarkAttendance.setEnabled(false);
        if (progressBar       != null) progressBar.setVisibility(View.VISIBLE);
        safe(tvScanStatus, "⏳ Marking attendance…");

        // ✅ FIXED parameter order:  pin, lat, lon, photo, callback
        ApiClient.markAttendance(
                this,
                enteredPin,
                gpsLatitude,        // ✅ FIXED: was longitude before latitude
                gpsLongitude,       // ✅ FIXED: was photo before longitude
                capturedPhotoBase64,
                json -> {
                    if (progressBar != null) progressBar.setVisibility(View.GONE);

                    if (json == null) {
                        showResultDialog(false, "Server Error",
                                "Could not connect to server. Try again.");
                        return;
                    }

                    String resStatus = json.optString("status",  "error");
                    String title     = json.optString("title",   "Result");
                    String message   = json.optString("message", "");

                    if ("success".equalsIgnoreCase(resStatus)) {
                        JSONObject data = json.optJSONObject("data");
                        String details;
                        if (data != null) {
                            details =
                                    "Name:   " + data.optString("name")              + "\n" +
                                            "PIN:    " + data.optString("pin")               + "\n" +
                                            "Dept:   " + data.optString("department")        + "\n" +
                                            "Date:   " + data.optString("date")              + "\n" +
                                            "Time:   " + data.optString("time")              + "\n" +
                                            "Status: " + data.optString("attendance_status") + "\n" +
                                            "Credit: " + data.optDouble("credit", 0.0);
                        } else {
                            details = "Attendance recorded successfully.";
                        }
                        showResultDialog(true, title, details);
                    } else {
                        showResultDialog(false, title,
                                message.isEmpty() ? "Attendance marking failed." : message);
                        // Re-enable so user can retry
                        if (btnMarkAttendance != null)
                            btnMarkAttendance.setEnabled(true);
                    }
                });
    }

    // ── Reset scan state ───────────────────────────────────────────────────────
    private void resetScan() {
        matched             = false;
        scanning            = true;
        capturedPhotoBase64 = "";
        lastMatchedBitmap   = null;

        if (layoutMatchResult != null) layoutMatchResult.setVisibility(View.GONE);
        if (btnMarkAttendance != null) btnMarkAttendance.setEnabled(false);
        safe(tvScanStatus, "📷 Scanning face… look at camera");
    }

    // ── Result dialog ─────────────────────────────────────────────────────────
    private void showResultDialog(boolean success, String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle((success ? "✅ " : "❌ ") + title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton(success ? "Done" : "OK", (d, w) -> {
                    if (success) finish();
                })
                .show();
    }

    // ── Camera permission result ───────────────────────────────────────────────
    @Override
    public void onRequestPermissionsResult(int code,
                                           @NonNull String[] perms,
                                           @NonNull int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == CAMERA_REQUEST
                && results.length > 0
                && results[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            Toast.makeText(this, "Camera permission required",
                    Toast.LENGTH_LONG).show();
            finish();
        }
    }

    // =========================================================================
    //  IMAGE HELPERS
    // =========================================================================
    private Bitmap imageProxyToBitmap(ImageProxy proxy) {
        try {
            ImageProxy.PlaneProxy[] planes = proxy.getPlanes();
            ByteBuffer yBuf = planes[0].getBuffer();
            ByteBuffer uBuf = planes[1].getBuffer();
            ByteBuffer vBuf = planes[2].getBuffer();

            int ySize = yBuf.remaining();
            int vSize = vBuf.remaining();
            int uSize = uBuf.remaining();

            byte[] nv21 = new byte[ySize + vSize + uSize];
            yBuf.get(nv21, 0, ySize);
            vBuf.get(nv21, ySize, vSize);
            uBuf.get(nv21, ySize + vSize, uSize);

            YuvImage yuv = new YuvImage(nv21, ImageFormat.NV21,
                    proxy.getWidth(), proxy.getHeight(), null);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            yuv.compressToJpeg(
                    new Rect(0, 0, proxy.getWidth(), proxy.getHeight()),
                    85, out);
            byte[] bytes = out.toByteArray();
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);

        } catch (Exception e) {
            Log.e(TAG, "imageProxyToBitmap error", e);
            return null;
        }
    }

    private byte[] bitmapToJpeg(Bitmap bmp, int quality) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos);
        return bos.toByteArray();
    }

    private void safe(TextView tv, String text) {
        if (tv != null) runOnUiThread(() -> tv.setText(text));
    }
}