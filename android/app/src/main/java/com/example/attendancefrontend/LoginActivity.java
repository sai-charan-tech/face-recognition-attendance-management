package com.example.attendancefrontend;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

/**
 * LoginActivity  v2.0  – FIXED
 * ──────────────────────────────
 * ERROR FIXED:
 *   LoginCallback signature was: (boolean success, String name, String email)
 *   ApiClient.LoginCallback is:  (boolean success, JSONObject json)
 *
 *   FIXED: now uses the correct (success, json) callback and extracts
 *   "name" and "email" from the JSONObject response.
 *
 * Layout: activity_login.xml
 * IDs used: etLoginId, etPassword, btnLogin, tvCreateAccount,
 *           tvForgotPassword, ivTogglePassword, progressBar
 */
public class LoginActivity extends AppCompatActivity {

    private EditText    etLoginId;
    private EditText    etPassword;
    private Button      btnLogin;
    private TextView    tvCreateAccount;
    private TextView    tvForgotPassword;
    private ImageView   ivTogglePassword;
    private ProgressBar progressBar;

    private boolean passwordVisible = false;

    // =========================================================================
    //  LIFECYCLE
    // =========================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        etLoginId        = findViewById(R.id.etLoginId);
        etPassword       = findViewById(R.id.etPassword);
        btnLogin         = findViewById(R.id.btnLogin);
        tvCreateAccount  = findViewById(R.id.tvCreateAccount);
        tvForgotPassword = findViewById(R.id.tvForgotPassword);
        ivTogglePassword = findViewById(R.id.ivTogglePassword);
        progressBar      = findViewById(R.id.progressBar);

        // ── Toggle password visibility ──────────────────────────────────────
        if (ivTogglePassword != null) {
            ivTogglePassword.setOnClickListener(v -> {
                passwordVisible = !passwordVisible;
                if (passwordVisible) {
                    etPassword.setTransformationMethod(
                            HideReturnsTransformationMethod.getInstance());
                    ivTogglePassword.setImageResource(android.R.drawable.ic_menu_view);
                } else {
                    etPassword.setTransformationMethod(
                            PasswordTransformationMethod.getInstance());
                    ivTogglePassword.setImageResource(android.R.drawable.ic_secure);
                }
                // Keep cursor at end
                if (etPassword.getText() != null)
                    etPassword.setSelection(etPassword.getText().length());
            });
        }

        // ── Login ───────────────────────────────────────────────────────────
        if (btnLogin != null)
            btnLogin.setOnClickListener(v -> attemptLogin());

        // ── Create account ──────────────────────────────────────────────────
        if (tvCreateAccount != null)
            tvCreateAccount.setOnClickListener(v ->
                    startActivity(new Intent(this, CreateAccountActivity.class)));

        // ── Forgot password ─────────────────────────────────────────────────
        if (tvForgotPassword != null)
            tvForgotPassword.setOnClickListener(v ->
                    Toast.makeText(this,
                            "Please contact admin to reset password.",
                            Toast.LENGTH_LONG).show());
    }

    // =========================================================================
    //  LOGIN
    // =========================================================================
    private void attemptLogin() {
        String loginId  = etLoginId  != null ? etLoginId.getText().toString().trim()  : "";
        String password = etPassword != null ? etPassword.getText().toString().trim() : "";

        if (loginId.isEmpty()) {
            if (etLoginId != null) {
                etLoginId.setError("Login ID required");
                etLoginId.requestFocus();
            }
            return;
        }
        if (password.isEmpty()) {
            if (etPassword != null) {
                etPassword.setError("Password required");
                etPassword.requestFocus();
            }
            return;
        }

        setLoading(true);

        // ✅ FIX: ApiClient.LoginCallback is (boolean success, JSONObject json)
        //         NOT  (boolean success, String name, String email)
        ApiClient.login(this, loginId, password, (success, json) -> {
            setLoading(false);

            if (success) {
                // Extract name and email from the response JSON
                String name  = json != null ? json.optString("name",  "Admin") : "Admin";
                String email = json != null ? json.optString("email", "")      : "";

                // Persist session
                SharedPreferences prefs =
                        getSharedPreferences("AttendanceApp", MODE_PRIVATE);
                prefs.edit()
                        .putString("admin_name",  name)
                        .putString("admin_email", email)
                        .putBoolean("logged_in",  true)
                        .apply();

                // Navigate to DashboardActivity (main entry point after login)
                startActivity(new Intent(this, DashboardActivity.class));
                finish();

            } else {
                // Show error from server or fallback message
                String msg = json != null
                        ? json.optString("message", "Invalid credentials.")
                        : "Could not connect to server.";
                showErrorDialog("Login Failed", msg);
            }
        });
    }

    // =========================================================================
    //  HELPERS
    // =========================================================================
    private void setLoading(boolean loading) {
        if (progressBar != null)
            progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (btnLogin != null) {
            btnLogin.setEnabled(!loading);
            btnLogin.setText(loading ? "Verifying…" : "LOGIN");
        }
    }

    private void showErrorDialog(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show();
    }
}