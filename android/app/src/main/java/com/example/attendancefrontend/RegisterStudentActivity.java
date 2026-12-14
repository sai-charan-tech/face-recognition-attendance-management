package com.example.attendancefrontend;

import android.Manifest;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.*;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.concurrent.atomic.AtomicInteger;

public class RegisterStudentActivity extends AppCompatActivity {

    // =========================
    // Views
    // =========================

    private EditText etName, etCollege, etDepartment, etCourse,
            etSemester, etYear, etPhone, etEmail, etDob, etAddress;

    private RadioGroup rgGender;
    private RadioButton rbMale, rbFemale, rbOther;

    private Button btnCaptureFace, btnRegister, btnReset;

    private TextView tvSampleCount, tvPinDisplay;

    private LinearLayout layoutPinResult;

    // =========================
    // State
    // =========================

    private String serverPin = "";

    private final AtomicInteger sampleCount = new AtomicInteger(0);

    // =========================
    // Launchers
    // =========================

    private ActivityResultLauncher<String> permissionLauncher;

    private ActivityResultLauncher<Intent> faceCaptureResultLauncher;

    // =========================================================
    // ACTIVITY
    // =========================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_register_student);

        bindViews();

        setupPermissionLauncher();

        setupFaceCaptureLauncher();

        setupListeners();

        btnRegister.setEnabled(false);
    }

    // =========================================================
    // Bind Views
    // =========================================================

    private void bindViews() {

        etName = findViewById(R.id.etName);
        etCollege = findViewById(R.id.etCollege);
        etDepartment = findViewById(R.id.etDepartment);
        etCourse = findViewById(R.id.etCourse);
        etSemester = findViewById(R.id.etSemester);
        etYear = findViewById(R.id.etYear);
        etPhone = findViewById(R.id.etPhone);
        etEmail = findViewById(R.id.etEmail);
        etDob = findViewById(R.id.etDob);
        etAddress = findViewById(R.id.etAddress);

        rgGender = findViewById(R.id.rgGender);

        rbMale = findViewById(R.id.rbMale);
        rbFemale = findViewById(R.id.rbFemale);
        rbOther = findViewById(R.id.rbOther);

        btnCaptureFace = findViewById(R.id.btnCaptureFace);
        btnRegister = findViewById(R.id.btnRegister);
        btnReset = findViewById(R.id.btnReset);

        tvSampleCount = findViewById(R.id.tvSampleCount);
        tvPinDisplay = findViewById(R.id.tvPinDisplay);

        layoutPinResult = findViewById(R.id.layoutPinResult);
    }

    // =========================================================
    // Permission Launcher
    // =========================================================

    private void setupPermissionLauncher() {

        permissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {

                    if (granted) {

                        checkDuplicateThenRegister();

                    } else {

                        Toast.makeText(
                                this,
                                "Camera permission denied",
                                Toast.LENGTH_SHORT
                        ).show();
                    }
                }
        );
    }

    // =========================================================
    // Face Capture Result
    // =========================================================

    private void setupFaceCaptureLauncher() {

        faceCaptureResultLauncher =
                registerForActivityResult(
                        new ActivityResultContracts.StartActivityForResult(),
                        result -> {

                            if (result.getResultCode() == RESULT_OK
                                    && result.getData() != null) {

                                int captured =
                                        result.getData().getIntExtra(
                                                FaceCaptureActivity.RESULT_SAMPLES,
                                                0
                                        );

                                sampleCount.set(captured);

                                tvSampleCount.setText(
                                        "✅ " + captured + " samples captured"
                                );

                                btnCaptureFace.setEnabled(false);

                                btnRegister.setEnabled(true);

                                Toast.makeText(
                                        this,
                                        "Face Capture Completed",
                                        Toast.LENGTH_LONG
                                ).show();

                                // AUTO COMPLETE
                                finaliseRegistration();

                            } else {

                                btnCaptureFace.setEnabled(true);

                                btnRegister.setEnabled(false);

                                tvSampleCount.setText(
                                        "Capture cancelled"
                                );

                                Toast.makeText(
                                        this,
                                        "Capture failed or cancelled",
                                        Toast.LENGTH_SHORT
                                ).show();
                            }
                        }
                );
    }

    // =========================================================
    // Listeners
    // =========================================================

    private void setupListeners() {

        etDob.setOnClickListener(v -> showDatePicker());

        btnCaptureFace.setOnClickListener(v -> {

            if (!validateForm()) {
                return;
            }

            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED) {

                checkDuplicateThenRegister();

            } else {

                permissionLauncher.launch(Manifest.permission.CAMERA);
            }
        });

        btnRegister.setOnClickListener(v -> finaliseRegistration());

        btnReset.setOnClickListener(v -> resetForm());
    }

    // =========================================================
    // Duplicate Check
    // =========================================================

    private void checkDuplicateThenRegister() {

        String phone = etPhone.getText().toString().trim();

        ApiClient.searchStudents(
                this,
                phone,
                json -> {

                    try {

                        if ("success".equals(json.optString("status"))
                                && json.has("students")
                                && json.getJSONArray("students").length() > 0) {

                            new AlertDialog.Builder(this)
                                    .setTitle("Duplicate Student")
                                    .setMessage(
                                            "This phone number is already registered."
                                    )
                                    .setPositiveButton("OK", null)
                                    .show();

                            btnCaptureFace.setEnabled(true);

                        } else {

                            registerThenCapture();
                        }

                    } catch (Exception e) {

                        registerThenCapture();
                    }
                }
        );
    }

    // =========================================================
    // Register Student
    // =========================================================

    private void registerThenCapture() {

        btnCaptureFace.setEnabled(false);

        tvSampleCount.setText("Registering student...");

        try {

            JSONObject data = new JSONObject();

            data.put("name", etName.getText().toString().trim());
            data.put("college", etCollege.getText().toString().trim());
            data.put("department", etDepartment.getText().toString().trim());
            data.put("course", etCourse.getText().toString().trim());
            data.put("semester", etSemester.getText().toString().trim());
            data.put("year", etYear.getText().toString().trim());
            data.put("phone", etPhone.getText().toString().trim());
            data.put("email", etEmail.getText().toString().trim());
            data.put("dob", etDob.getText().toString().trim());
            data.put("address", etAddress.getText().toString().trim());

            String gender = "Male";

            if (rbFemale.isChecked()) {
                gender = "Female";
            } else if (rbOther.isChecked()) {
                gender = "Other";
            }

            data.put("gender", gender);

            ApiClient.registerStudent(
                    this,
                    data,
                    json -> {

                        if ("success".equals(json.optString("status"))) {

                            serverPin = json.optString("pin");

                            tvPinDisplay.setText(serverPin);

                            layoutPinResult.setVisibility(View.VISIBLE);

                            tvSampleCount.setText(
                                    "Opening camera..."
                            );

                            Toast.makeText(
                                    this,
                                    "Registered Successfully",
                                    Toast.LENGTH_LONG
                            ).show();

                            openFaceCapture();

                        } else {

                            btnCaptureFace.setEnabled(true);

                            tvSampleCount.setText(
                                    "Registration failed"
                            );

                            Toast.makeText(
                                    this,
                                    json.optString("message"),
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
            );

        } catch (Exception e) {

            btnCaptureFace.setEnabled(true);

            Toast.makeText(
                    this,
                    e.getMessage(),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    // =========================================================
    // Open Camera Activity
    // =========================================================

    private void openFaceCapture() {

        Intent intent =
                new Intent(
                        RegisterStudentActivity.this,
                        FaceCaptureActivity.class
                );

        intent.putExtra(
                FaceCaptureActivity.EXTRA_PIN,
                serverPin
        );

        intent.putExtra(
                FaceCaptureActivity.EXTRA_NAME,
                etName.getText().toString().trim()
        );

        // IMPORTANT FIX
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);

        faceCaptureResultLauncher.launch(intent);
    }

    // =========================================================
    // Final Registration
    // =========================================================

    private void finaliseRegistration() {

        if (serverPin.isEmpty()) {

            Toast.makeText(
                    this,
                    "Capture face first",
                    Toast.LENGTH_SHORT
            ).show();

            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Registration Complete")
                .setMessage(
                        "Student Registered Successfully\n\n"
                                + "PIN : " + serverPin
                                + "\n\nSamples : "
                                + sampleCount.get()
                                + " / 300"
                )
                .setCancelable(false)
                .setPositiveButton(
                        "Done",
                        (dialog, which) -> finish()
                )
                .show();
    }

    // =========================================================
    // Validation
    // =========================================================

    private boolean validateForm() {

        if (etName.getText().toString().trim().isEmpty()) {
            etName.setError("Enter name");
            return false;
        }

        if (etCollege.getText().toString().trim().isEmpty()) {
            etCollege.setError("Enter college");
            return false;
        }

        if (etDepartment.getText().toString().trim().isEmpty()) {
            etDepartment.setError("Enter department");
            return false;
        }

        if (etPhone.getText().toString().trim().isEmpty()) {
            etPhone.setError("Enter phone");
            return false;
        }

        return true;
    }

    // =========================================================
    // Date Picker
    // =========================================================

    private void showDatePicker() {

        Calendar calendar = Calendar.getInstance();

        new DatePickerDialog(
                this,
                (view, year, month, dayOfMonth) -> {

                    String date =
                            dayOfMonth + "/"
                                    + (month + 1)
                                    + "/"
                                    + year;

                    etDob.setText(date);

                },
                calendar.get(Calendar.YEAR) - 20,
                calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH)
        ).show();
    }

    // =========================================================
    // Reset
    // =========================================================

    private void resetForm() {

        etName.setText("");
        etCollege.setText("");
        etDepartment.setText("");
        etCourse.setText("");
        etSemester.setText("");
        etYear.setText("");
        etPhone.setText("");
        etEmail.setText("");
        etDob.setText("");
        etAddress.setText("");

        rbMale.setChecked(true);

        sampleCount.set(0);

        serverPin = "";

        tvSampleCount.setText("Samples: 0 / 300");

        layoutPinResult.setVisibility(View.GONE);

        btnCaptureFace.setEnabled(true);

        btnRegister.setEnabled(false);
    }
}




