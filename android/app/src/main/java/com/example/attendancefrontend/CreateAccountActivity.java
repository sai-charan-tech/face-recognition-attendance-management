package com.example.attendancefrontend;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import org.json.JSONObject;

public class CreateAccountActivity extends AppCompatActivity {

    private EditText etName, etEmail, etLoginId, etPassword, etConfirmPassword;
    private Button btnCreate;
    private ProgressBar progressBar;
    private TextView tvLoginLink;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_create_account);

        etName            = findViewById(R.id.etName);
        etEmail           = findViewById(R.id.etEmail);
        etLoginId         = findViewById(R.id.etLoginId);
        etPassword        = findViewById(R.id.etPassword);
        etConfirmPassword = findViewById(R.id.etConfirmPassword);
        btnCreate         = findViewById(R.id.btnCreate);
        progressBar       = findViewById(R.id.progressBar);
        tvLoginLink       = findViewById(R.id.tvLoginLink);

        btnCreate.setOnClickListener(v -> createAccount());
        tvLoginLink.setOnClickListener(v -> finish());
    }

    private void createAccount() {
        String name    = etName.getText().toString().trim();
        String email   = etEmail.getText().toString().trim();
        String loginId = etLoginId.getText().toString().trim();
        String pwd     = etPassword.getText().toString().trim();
        String confirm = etConfirmPassword.getText().toString().trim();

        if (name.isEmpty())    { etName.setError("Name required"); return; }
        if (email.isEmpty())   { etEmail.setError("Email required"); return; }
        if (loginId.isEmpty()) { etLoginId.setError("Login ID required"); return; }
        if (pwd.length() < 6) {
            etPassword.setError("Min 6 characters"); return;
        }
        if (!pwd.equals(confirm)) {
            etConfirmPassword.setError("Passwords do not match"); return;
        }

        setLoading(true);

        try {
            JSONObject data = new JSONObject();
            data.put("name", name);
            data.put("email", email);
            data.put("login_id", loginId);
            data.put("password", pwd);

            ApiClient.createAccount(this, data, json -> {
                setLoading(false);
                String status = json.optString("status", "error");
                if ("success".equals(status)) {
                    Toast.makeText(this,
                            "✅ Account created! Please login.",
                            Toast.LENGTH_LONG).show();
                    finish();
                } else {
                    Toast.makeText(this,
                            "❌ " + json.optString("message", "Failed"),
                            Toast.LENGTH_LONG).show();
                }
            });
        } catch (Exception e) {
            setLoading(false);
            Toast.makeText(this, "Error: " + e.getMessage(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void setLoading(boolean loading) {
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        btnCreate.setEnabled(!loading);
    }
}