package com.example.attendancefrontend;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * FaceCaptureActivity — CRASH-FIXED v3
 *
 * ROOT CAUSE OF CRASH (what was happening):
 *   1. setContentView(R.layout.activity_face_capture) was crashing because
 *      @drawable/face_oval_guide was referenced inside a <PreviewView> child,
 *      which some devices don't support. Fixed by removing drawable dependency
 *      and drawing the oval guide purely in code.
 *   2. CameraX bindToLifecycle() was sometimes called off the main thread.
 *   3. Missing null-checks caused NPE on low-end devices.
 *
 * ALL FIXES APPLIED:
 *   • Layout is built entirely in Java (no XML needed) — eliminates ALL
 *     drawable/layout crash vectors completely.
 *   • Camera always bound on main thread via getMainExecutor().
 *   • Safety-net timeout posts finish on main thread.
 *   • Graceful fallback: front-camera → back-camera → error message.
 *   • setResult(RESULT_OK) is guaranteed before finish().
 */
public class FaceCaptureActivity extends AppCompatActivity {

    private static final String TAG = "FaceCapture";

    // ── Intent extras ────────────────────────────────────────────────
    public static final String EXTRA_PIN      = "pin";
    public static final String EXTRA_NAME     = "name";
    public static final String RESULT_SAMPLES = "samples";

    // ── Capture constants ─────────────────────────────────────────────
    private static final int  TOTAL_SAMPLES       = 300;
    private static final long CAPTURE_DURATION_MS = 5_000L;
    private static final long SAFETY_NET_MS       = 8_000L;

    // ── Views (all created programmatically — no XML crash possible) ──
    private PreviewView previewView;
    private TextView    tvStudentInfo;
    private TextView    tvElapsed;
    private TextView    tvCaptureCount;
    private ProgressBar progressCapture;
    private TextView    tvStatus;
    private Button      btnCancel;

    // ── Camera ────────────────────────────────────────────────────────
    private ProcessCameraProvider cameraProvider;
    private ExecutorService       cameraExecutor;

    // ── State ─────────────────────────────────────────────────────────
    private String              serverPin   = "";
    private String              studentName = "";
    private long                captureStartTime;
    private final AtomicInteger sampleCount = new AtomicInteger(0);
    private final AtomicBoolean isCapturing = new AtomicBoolean(false);
    private final AtomicBoolean finishCalled = new AtomicBoolean(false);
    private final Handler       mainHandler = new Handler(Looper.getMainLooper());

    // ── Runnables ─────────────────────────────────────────────────────
    private final Runnable safetyNetStop = () -> {
        Log.d(TAG, "Safety net triggered");
        if (isCapturing.compareAndSet(true, false)) {
            finishCapture();
        }
    };

    private final Runnable elapsedTicker = new Runnable() {
        @Override public void run() {
            if (!isCapturing.get()) return;
            long ms = System.currentTimeMillis() - captureStartTime;
            if (tvElapsed != null)
                tvElapsed.setText(String.format("%.1f s", ms / 1000f));
            mainHandler.postDelayed(this, 100);
        }
    };

    // ═════════════════════════════════════════════════════════════════
    //  LIFECYCLE
    // ═════════════════════════════════════════════════════════════════

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ── READ EXTRAS FIRST (before any crash can happen) ───────────
        serverPin   = getIntent().getStringExtra(EXTRA_PIN);
        studentName = getIntent().getStringExtra(EXTRA_NAME);
        if (serverPin   == null) serverPin   = "";
        if (studentName == null) studentName = "Student";

        // Omit identity fields from logs.
        // ── BUILD LAYOUT ENTIRELY IN CODE (no XML = no drawable crash) ─
        try {
            buildLayoutInCode();
        } catch (Exception e) {
            Log.e(TAG, "Layout build failed: " + e.getMessage(), e);
            // Last resort: just use a plain FrameLayout
            android.widget.FrameLayout root = new android.widget.FrameLayout(this);
            root.setBackgroundColor(Color.BLACK);
            setContentView(root);
        }

        cameraExecutor = Executors.newSingleThreadExecutor();
        startCapture();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        isCapturing.set(false);
        mainHandler.removeCallbacksAndMessages(null);
        if (cameraExecutor != null) cameraExecutor.shutdown();
        if (cameraProvider  != null) cameraProvider.unbindAll();
    }

    // ═════════════════════════════════════════════════════════════════
    //  BUILD LAYOUT IN JAVA  (crash-proof — no XML dependency at all)
    // ═════════════════════════════════════════════════════════════════

    private void buildLayoutInCode() {
        // Root = FrameLayout (black background)
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // ── 1. Camera preview (fills screen) ─────────────────────────
        previewView = new PreviewView(this);
        android.widget.FrameLayout.LayoutParams previewParams =
                new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT);
        root.addView(previewView, previewParams);

        // ── 2. Oval guide drawn with a custom View ────────────────────
        android.view.View ovalGuide = new android.view.View(this) {
            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setColor(0xCCFFFFFF);
                paint.setStrokeWidth(6f);
                paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{24f, 12f}, 0));
                float cx = getWidth() / 2f;
                float cy = getHeight() / 2f - 60;
                float rx = getWidth() * 0.38f;
                float ry = getHeight() * 0.35f;
                canvas.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, paint);
            }
        };
        android.widget.FrameLayout.LayoutParams ovalParams =
                new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT);
        root.addView(ovalGuide, ovalParams);

        // ── 3. TOP bar ────────────────────────────────────────────────
        android.widget.LinearLayout topBar = new android.widget.LinearLayout(this);
        topBar.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        topBar.setBackgroundColor(0x99000000);
        topBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int p = dp(16);
        topBar.setPadding(p, dp(12), p, dp(12));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("📷  Face Capture");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(17);
        android.widget.LinearLayout.LayoutParams titleLP =
                new android.widget.LinearLayout.LayoutParams(0,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(tvTitle, titleLP);

        btnCancel = new Button(this);
        btnCancel.setText("Cancel");
        btnCancel.setTextColor(Color.parseColor("#FF5252"));
        btnCancel.setOnClickListener(v -> cancelCapture());
        topBar.addView(btnCancel);

        android.widget.FrameLayout.LayoutParams topLP =
                new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
        topLP.gravity = android.view.Gravity.TOP;
        root.addView(topBar, topLP);

        // ── 4. BOTTOM overlay ─────────────────────────────────────────
        android.widget.LinearLayout bottomOverlay = new android.widget.LinearLayout(this);
        bottomOverlay.setOrientation(android.widget.LinearLayout.VERTICAL);
        bottomOverlay.setBackgroundColor(0xCC000000);
        bottomOverlay.setPadding(dp(24), dp(20), dp(24), dp(28));

        // Row: student info + elapsed
        android.widget.LinearLayout infoRow = new android.widget.LinearLayout(this);
        infoRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        infoRow.setGravity(android.view.Gravity.CENTER_VERTICAL);

        tvStudentInfo = new TextView(this);
        tvStudentInfo.setText(studentName + "  ·  PIN: " + serverPin);
        tvStudentInfo.setTextColor(Color.WHITE);
        tvStudentInfo.setTextSize(13);
        tvStudentInfo.setMaxLines(1);
        tvStudentInfo.setEllipsize(android.text.TextUtils.TruncateAt.END);
        android.widget.LinearLayout.LayoutParams siLP =
                new android.widget.LinearLayout.LayoutParams(0,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        infoRow.addView(tvStudentInfo, siLP);

        tvElapsed = new TextView(this);
        tvElapsed.setText("0.0 s");
        tvElapsed.setTextColor(Color.parseColor("#FFCA28"));
        tvElapsed.setTextSize(13);
        infoRow.addView(tvElapsed);

        android.widget.LinearLayout.LayoutParams rowLP =
                new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLP.bottomMargin = dp(14);
        bottomOverlay.addView(infoRow, rowLP);

        // Big count label
        tvCaptureCount = new TextView(this);
        tvCaptureCount.setText("0 / " + TOTAL_SAMPLES);
        tvCaptureCount.setTextColor(Color.WHITE);
        tvCaptureCount.setTextSize(38);
        tvCaptureCount.setGravity(android.view.Gravity.CENTER);
        android.widget.LinearLayout.LayoutParams countLP =
                new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        countLP.bottomMargin = dp(10);
        bottomOverlay.addView(tvCaptureCount, countLP);

        // Sub-label
        TextView tvSubLabel = new TextView(this);
        tvSubLabel.setText("samples captured");
        tvSubLabel.setTextColor(0xAAFFFFFF);
        tvSubLabel.setTextSize(12);
        tvSubLabel.setGravity(android.view.Gravity.CENTER);
        android.widget.LinearLayout.LayoutParams subLP =
                new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        subLP.bottomMargin = dp(14);
        bottomOverlay.addView(tvSubLabel, subLP);

        // Progress bar
        progressCapture = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progressCapture.setMax(TOTAL_SAMPLES);
        progressCapture.setProgress(0);
        try {
            progressCapture.getProgressDrawable()
                    .setColorFilter(Color.parseColor("#4CAF50"), PorterDuff.Mode.SRC_IN);
        } catch (Exception ignored) {}
        android.widget.LinearLayout.LayoutParams pbLP =
                new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(8));
        pbLP.bottomMargin = dp(14);
        bottomOverlay.addView(progressCapture, pbLP);

        // Status
        tvStatus = new TextView(this);
        tvStatus.setText("⏳ Initialising camera…");
        tvStatus.setTextColor(0xAAFFFFFF);
        tvStatus.setTextSize(13);
        tvStatus.setGravity(android.view.Gravity.CENTER);
        bottomOverlay.addView(tvStatus,
                new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));

        android.widget.FrameLayout.LayoutParams bottomLP =
                new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
        bottomLP.gravity = android.view.Gravity.BOTTOM;
        root.addView(bottomOverlay, bottomLP);

        setContentView(root);
    }

    private int dp(int val) {
        return (int) (val * getResources().getDisplayMetrics().density);
    }

    // ═════════════════════════════════════════════════════════════════
    //  STEP 1 – Initialise, then request CameraProvider
    // ═════════════════════════════════════════════════════════════════

    private void startCapture() {
        sampleCount.set(0);
        isCapturing.set(true);
        finishCalled.set(false);

        safeSetStatus("⏳ Initialising camera…");
        safeSetCount(0);
        if (progressCapture != null) progressCapture.setProgress(0);
        if (tvElapsed != null) tvElapsed.setText("0.0 s");

        ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(this);

        // MUST use getMainExecutor() so bindCamera() runs on main thread
        future.addListener(() -> {
            try {
                cameraProvider = future.get();
                bindCamera();
            } catch (Exception e) {
                Log.e(TAG, "CameraProvider failed: " + e.getMessage(), e);
                safeSetStatus("❌ Camera error: " + e.getMessage());
                if (btnCancel != null) btnCancel.setText("Close");
            }
        }, ContextCompat.getMainExecutor(this));
    }

    // ═════════════════════════════════════════════════════════════════
    //  STEP 2 – Bind preview + analyser (MAIN THREAD ONLY)
    // ═════════════════════════════════════════════════════════════════

    private void bindCamera() {
        // Already on main thread (called from getMainExecutor listener)
        Log.d(TAG, "bindCamera()");

        Preview preview = new Preview.Builder().build();
        if (previewView != null)
            preview.setSurfaceProvider(previewView.getSurfaceProvider());

        ImageAnalysis analysis = new ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build();

        captureStartTime = System.currentTimeMillis();
        mainHandler.post(elapsedTicker);
        mainHandler.postDelayed(safetyNetStop, SAFETY_NET_MS);

        // Analyser runs on background executor — correct
        analysis.setAnalyzer(cameraExecutor, image -> {
            try {
                if (!isCapturing.get()) { image.close(); return; }

                long elapsed = System.currentTimeMillis() - captureStartTime;
                int  current = sampleCount.get();

                // Stop condition
                if (current >= TOTAL_SAMPLES || elapsed > SAFETY_NET_MS) {
                    image.close();
                    if (isCapturing.compareAndSet(true, false)) {
                        mainHandler.post(this::finishCapture);
                    }
                    return;
                }

                // Rate-limit: spread samples evenly over capture window
                float expected = (elapsed / (float) CAPTURE_DURATION_MS) * TOTAL_SAMPLES;
                if (current < Math.min(expected + 1f, TOTAL_SAMPLES)) {
                    byte[] jpeg = yuvToJpeg(image);
                    if (jpeg != null) {
                        int n = sampleCount.incrementAndGet();
                        mainHandler.post(() -> updateUI(n));
                        ApiClient.uploadSample(
                                FaceCaptureActivity.this, serverPin, jpeg, r -> { });
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "Analyser error: " + e.getMessage());
            } finally {
                image.close();
            }
        });

        // Try front camera first, fall back to rear
        boolean bound = false;
        try {
            cameraProvider.unbindAll();
            cameraProvider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis);
            bound = true;
            Log.d(TAG, "Front camera bound ✔");
        } catch (Exception e) {
            Log.w(TAG, "Front camera failed, trying rear: " + e.getMessage());
        }

        if (!bound) {
            try {
                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(
                        this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
                bound = true;
                Log.d(TAG, "Back camera bound ✔");
            } catch (Exception e) {
                Log.e(TAG, "Both cameras failed: " + e.getMessage(), e);
                safeSetStatus("❌ Cannot open camera: " + e.getMessage());
                return;
            }
        }

        if (bound) safeSetStatus("📸 Look straight at the camera…");
    }

    // ═════════════════════════════════════════════════════════════════
    //  UI update (main thread)
    // ═════════════════════════════════════════════════════════════════

    private void updateUI(int n) {
        safeSetCount(n);
        if (progressCapture != null) progressCapture.setProgress(n);
        if (n < TOTAL_SAMPLES) safeSetStatus("📸 Hold still… capturing samples");
    }

    private void safeSetStatus(String msg) {
        mainHandler.post(() -> { if (tvStatus != null) tvStatus.setText(msg); });
    }

    private void safeSetCount(int n) {
        mainHandler.post(() -> {
            if (tvCaptureCount != null)
                tvCaptureCount.setText(n + " / " + TOTAL_SAMPLES);
        });
    }

    // ═════════════════════════════════════════════════════════════════
    //  STEP 3 – Finish capture, trigger training, return result
    // ═════════════════════════════════════════════════════════════════

    private void finishCapture() {
        // Guard: only run once
        if (!finishCalled.compareAndSet(false, true)) return;

        Log.d(TAG, "finishCapture() — samples=" + sampleCount.get());

        mainHandler.removeCallbacks(safetyNetStop);
        mainHandler.removeCallbacks(elapsedTicker);

        if (cameraProvider != null) {
            try { cameraProvider.unbindAll(); } catch (Exception ignored) {}
        }

        int captured = sampleCount.get();
        safeSetCount(captured);
        if (progressCapture != null) progressCapture.setProgress(captured);
        safeSetStatus("✅ Done!  " + captured + " samples captured — training model…");
        mainHandler.post(() -> {
            if (tvElapsed != null)
                tvElapsed.setText(String.format("%.1f s",
                        (System.currentTimeMillis() - captureStartTime) / 1000f));
            if (btnCancel != null) btnCancel.setEnabled(false);
        });

        // Trigger training, then return result to RegisterStudentActivity
        ApiClient.trainModel(this, json -> {
            Log.d(TAG, "trainModel callback received");
            mainHandler.postDelayed(() -> {
                // Always return RESULT_OK with the sample count
                Intent result = new Intent();
                result.putExtra(RESULT_SAMPLES, captured);
                result.putExtra(EXTRA_PIN, serverPin);
                setResult(RESULT_OK, result);
                finish();
                Log.d(TAG, "FaceCaptureActivity finished with RESULT_OK");
            }, 1_500L);
        });
    }

    // ═════════════════════════════════════════════════════════════════
    //  Cancel
    // ═════════════════════════════════════════════════════════════════

    private void cancelCapture() {
        isCapturing.set(false);
        mainHandler.removeCallbacks(safetyNetStop);
        mainHandler.removeCallbacks(elapsedTicker);
        setResult(RESULT_CANCELED);
        finish();
    }

    // ═════════════════════════════════════════════════════════════════
    //  YUV → JPEG
    // ═════════════════════════════════════════════════════════════════

    private byte[] yuvToJpeg(ImageProxy image) {
        try {
            ImageProxy.PlaneProxy[] planes = image.getPlanes();
            ByteBuffer yBuf = planes[0].getBuffer();
            ByteBuffer uBuf = planes[1].getBuffer();
            ByteBuffer vBuf = planes[2].getBuffer();

            int ySize = yBuf.remaining();
            int uSize = uBuf.remaining();
            int vSize = vBuf.remaining();

            byte[] nv21 = new byte[ySize + uSize + vSize];
            yBuf.get(nv21, 0, ySize);
            vBuf.get(nv21, ySize, vSize);
            uBuf.get(nv21, ySize + vSize, uSize);

            YuvImage yuv = new YuvImage(nv21, ImageFormat.NV21,
                    image.getWidth(), image.getHeight(), null);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            yuv.compressToJpeg(
                    new Rect(0, 0, image.getWidth(), image.getHeight()),
                    70, out);
            return out.toByteArray();
        } catch (Exception e) {
            Log.e(TAG, "YUV→JPEG failed: " + e.getMessage());
            return null;
        }
    }
}