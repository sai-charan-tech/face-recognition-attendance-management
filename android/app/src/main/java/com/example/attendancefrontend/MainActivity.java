package com.example.attendancefrontend;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;

/**
 * MainActivity v3.0 – Pure router (no layout)
 * Routes to LoginActivity or DashboardActivity based on session.
 */
public class MainActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences prefs =
                getSharedPreferences("AttendanceApp", MODE_PRIVATE);
        boolean loggedIn = ApiClient.hasSession() && prefs.getBoolean("logged_in", false);

        startActivity(new Intent(this,
                loggedIn ? DashboardActivity.class : LoginActivity.class));
        finish();
    }
}