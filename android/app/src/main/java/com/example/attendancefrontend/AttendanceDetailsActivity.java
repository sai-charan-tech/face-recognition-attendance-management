package com.example.attendancefrontend;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.*;

/**
 * AttendanceDetailsActivity — Branch-wise attendance table with
 * search, pagination, summary cards, and email export.
 *
 * FIX LIST (v4.2):
 *  1. Glide now uses the full BASE_URL + relative photo_url so images load.
 *  2. ic_person_placeholder is a vector drawable in res/drawable/ — no more crash.
 *  3. Photo URL built from ApiClient.BASE_URL + record.photoUrl (relative path).
 *  4. DiskCacheStrategy.NONE added so fresh photos always show after upload.
 *  5. Null-safe department/course/college display.
 *  6. Adapter's updateList is always called on the UI thread.
 */
public class AttendanceDetailsActivity extends AppCompatActivity {

    // ── Views ──────────────────────────────────────────────────────────────────
    private TextView         tvDateTime;
    private TextView         tvTotalStudents, tvPresentCount, tvPresentPct;
    private TextView         tvAbsentCount,  tvAbsentPct,   tvWorkingDays;
    private TextView         tvEmpty;
    private EditText         etSearch;

    // Spinners kept for XML backward-compat but not driven by data
    private Spinner          spinnerBranch, spinnerCourse, spinnerYear, spinnerSemester;

    private RecyclerView              recyclerView;
    private SwipeRefreshLayout        swipeRefresh;
    private ProgressBar               progressBar;
    private Button                    btnSendReport;
    private LinearLayout              layoutBranchChips, layoutPagination;

    // ── Data ───────────────────────────────────────────────────────────────────
    private NewAttendanceAdapter             adapter;
    private final List<AttendanceRecord>     masterList   = new ArrayList<>();
    private final List<AttendanceRecord>     filteredList = new ArrayList<>();
    private String currentBranch = "ALL";
    private String searchQuery   = "";

    // ── Pagination ─────────────────────────────────────────────────────────────
    private static final int PAGE_SIZE = 15;
    private int currentPage = 1;

    // =========================================================================
    //  LIFECYCLE
    // =========================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_attendance_details);

        if (getSupportActionBar() != null)
            getSupportActionBar().hide();

        bindViews();
        setupRecyclerView();
        setupSwipeRefresh();
        setupSearch();

        String now = new SimpleDateFormat("EEE, dd MMM yyyy  HH:mm",
                Locale.getDefault()).format(new Date());
        if (tvDateTime != null) tvDateTime.setText(now);

        ImageButton btnBack = findViewById(R.id.btnBack);
        if (btnBack != null)
            btnBack.setOnClickListener(v -> finish());

        if (btnSendReport != null)
            btnSendReport.setOnClickListener(v -> promptAndSendReport());

        loadReport();
    }

    // ── Bind views ─────────────────────────────────────────────────────────────
    private void bindViews() {
        tvDateTime      = findViewById(R.id.tvDateTime);
        tvTotalStudents = findViewById(R.id.tvTotalStudents);
        tvPresentCount  = findViewById(R.id.tvPresentCount);
        tvPresentPct    = findViewById(R.id.tvPresentPct);
        tvAbsentCount   = findViewById(R.id.tvAbsentCount);
        tvAbsentPct     = findViewById(R.id.tvAbsentPct);
        tvWorkingDays   = findViewById(R.id.tvWorkingDays);
        tvEmpty         = findViewById(R.id.tvEmpty);
        etSearch        = findViewById(R.id.etSearch);
        recyclerView    = findViewById(R.id.recyclerView);
        swipeRefresh    = findViewById(R.id.swipeRefresh);
        progressBar     = findViewById(R.id.progressBar);
        btnSendReport   = findViewById(R.id.btnSendReport);
        layoutBranchChips = findViewById(R.id.layoutBranchChips);
        layoutPagination  = findViewById(R.id.layoutPagination);

        spinnerBranch   = findViewById(R.id.spinnerBranch);
        spinnerCourse   = findViewById(R.id.spinnerCourse);
        spinnerYear     = findViewById(R.id.spinnerYear);
        spinnerSemester = findViewById(R.id.spinnerSemester);
    }

    // ── RecyclerView ───────────────────────────────────────────────────────────
    private void setupRecyclerView() {
        adapter = new NewAttendanceAdapter(new ArrayList<>(), record -> {
            Intent intent = new Intent(this, StudentDetailsActivity.class);
            intent.putExtra("pin",  record.pin);
            intent.putExtra("name", record.name);
            startActivity(intent);
        });
        if (recyclerView != null) {
            recyclerView.setLayoutManager(new LinearLayoutManager(this));
            recyclerView.setAdapter(adapter);
        }
    }

    // ── Search ─────────────────────────────────────────────────────────────────
    private void setupSearch() {
        if (etSearch == null) return;
        etSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                searchQuery = s.toString().trim().toLowerCase(Locale.ROOT);
                currentPage = 1;
                applyFiltersAndDisplay();
            }
            public void afterTextChanged(Editable s) {}
        });
    }

    // ── SwipeRefresh ───────────────────────────────────────────────────────────
    private void setupSwipeRefresh() {
        if (swipeRefresh != null)
            swipeRefresh.setOnRefreshListener(this::loadReport);
    }

    // =========================================================================
    //  LOAD REPORT  (calls GET /attendance_report)
    // =========================================================================
    private void loadReport() {
        showProgress(true);
        showEmpty(false);

        ApiClient.getAttendanceReport(this, json -> {
            if (swipeRefresh != null) swipeRefresh.setRefreshing(false);
            showProgress(false);

            if (json == null || !"success".equalsIgnoreCase(json.optString("status"))) {
                Toast.makeText(this,
                        json != null
                                ? json.optString("message", "Failed to load")
                                : "Server not responding",
                        Toast.LENGTH_SHORT).show();
                showEmpty(true);
                return;
            }

            JSONArray arr = json.optJSONArray("data");
            masterList.clear();

            // Branch set: preserve insertion order; ALL always first
            Set<String> branchSet = new LinkedHashSet<>();
            branchSet.add("ALL");

            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;

                    String pin      = o.optString("pin",           "—");
                    String name     = o.optString("name",          "—");
                    String college  = o.optString("college",       "—");
                    String dept     = o.optString("department",    "—");
                    String course   = o.optString("course",        "—");
                    int    present  = o.optInt   ("present_days",   0);
                    int    absent   = o.optInt   ("absent_days",    0);
                    int    total    = o.optInt   ("total_days",     0);
                    double pct      = o.optDouble("percentage",     0.0);
                    String status   = o.optString("recent_status", "Absent");

                    // ── Build full photo URL ──────────────────────────────────
                    // Backend returns relative path e.g. "/student_photo/123456"
                    // We prepend BASE_URL so Glide can fetch it over HTTP.
                    String relativePhotoUrl = o.optString("photo_url", "");
                    String photoUrl = ApiClient.BASE_URL + relativePhotoUrl;

                    masterList.add(new AttendanceRecord(
                            pin, name, college, dept, course,
                            present, absent, total, pct, status, photoUrl
                    ));

                    if (!dept.isEmpty() && !dept.equals("—")) branchSet.add(dept);
                }
            }

            List<String> branches = new ArrayList<>(branchSet);
            buildBranchChips(branches);
            currentPage = 1;
            applyFiltersAndDisplay();
            showEmpty(masterList.isEmpty());
        });
    }

    // =========================================================================
    //  BRANCH CHIPS  (dynamically built from actual departments in data)
    // =========================================================================
    private void buildBranchChips(List<String> branches) {
        if (layoutBranchChips == null) return;
        layoutBranchChips.removeAllViews();

        for (String b : branches) {
            Button chip = new Button(this);
            chip.setText(b);
            chip.setTextSize(11f);
            chip.setPadding(28, 8, 28, 8);
            chip.setAllCaps(false);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(8);
            chip.setLayoutParams(lp);

            styleChip(chip, b.equals(currentBranch));
            chip.setOnClickListener(v -> {
                currentBranch = b;
                currentPage   = 1;
                buildBranchChips(branches);
                applyFiltersAndDisplay();
            });
            layoutBranchChips.addView(chip);
        }
    }

    private void styleChip(Button chip, boolean selected) {
        chip.setBackgroundColor(selected
                ? Color.parseColor("#1976D2")
                : Color.parseColor("#1E3A5F"));
        chip.setTextColor(selected
                ? Color.WHITE
                : Color.parseColor("#64B5F6"));
    }

    // =========================================================================
    //  FILTER + DISPLAY
    // =========================================================================
    private void applyFiltersAndDisplay() {
        filteredList.clear();

        for (AttendanceRecord r : masterList) {
            if (!"ALL".equals(currentBranch) && !currentBranch.equals(r.department))
                continue;
            if (!searchQuery.isEmpty()) {
                boolean match =
                        r.pin.toLowerCase(Locale.ROOT).contains(searchQuery)
                                || r.name.toLowerCase(Locale.ROOT).contains(searchQuery);
                if (!match) continue;
            }
            filteredList.add(r);
        }

        updateSummary();
        buildPagination();
        showPage(currentPage);
        showEmpty(filteredList.isEmpty());
    }

    // ── Pagination ─────────────────────────────────────────────────────────────
    private int getTotalPages() {
        return Math.max(1, (int) Math.ceil((double) filteredList.size() / PAGE_SIZE));
    }

    private void showPage(int page) {
        int totalPages = getTotalPages();
        currentPage    = Math.max(1, Math.min(page, totalPages));

        int from  = (currentPage - 1) * PAGE_SIZE;
        int to    = Math.min(from + PAGE_SIZE, filteredList.size());
        List<AttendanceRecord> pageData = new ArrayList<>(filteredList.subList(from, to));
        adapter.updateList(pageData, from);
        buildPagination();
    }

    private void buildPagination() {
        if (layoutPagination == null) return;
        layoutPagination.removeAllViews();
        int total = getTotalPages();
        if (total <= 1) return;

        Button prev = makePageBtn("◀", currentPage > 1);
        prev.setOnClickListener(v -> showPage(currentPage - 1));
        layoutPagination.addView(prev);

        int start = Math.max(1, currentPage - 2);
        int end   = Math.min(total, start + 4);
        for (int i = start; i <= end; i++) {
            final int pg = i;
            Button b = makePageBtn(String.valueOf(i), true);
            if (i == currentPage) {
                b.setBackgroundColor(Color.parseColor("#1976D2"));
                b.setTextColor(Color.WHITE);
            }
            b.setOnClickListener(v -> showPage(pg));
            layoutPagination.addView(b);
        }

        if (end < total) {
            TextView dots = new TextView(this);
            dots.setText("…");
            dots.setTextColor(Color.parseColor("#90A4AE"));
            dots.setPadding(8, 0, 8, 0);
            layoutPagination.addView(dots);
            Button last = makePageBtn(String.valueOf(total), true);
            last.setOnClickListener(v -> showPage(total));
            layoutPagination.addView(last);
        }

        Button next = makePageBtn("▶", currentPage < total);
        next.setOnClickListener(v -> showPage(currentPage + 1));
        layoutPagination.addView(next);
    }

    private Button makePageBtn(String label, boolean enabled) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(11f);
        b.setPadding(14, 6, 14, 6);
        b.setEnabled(enabled);
        b.setAllCaps(false);
        b.setBackgroundColor(Color.parseColor(enabled ? "#1E3A5F" : "#0D1B2A"));
        b.setTextColor(Color.parseColor(enabled ? "#64B5F6" : "#546E7A"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(4);
        b.setLayoutParams(lp);
        return b;
    }

    // ── Summary cards update ───────────────────────────────────────────────────
    private void updateSummary() {
        int total    = filteredList.size();
        int present  = 0;
        int absent   = 0;
        int workDays = 0;

        for (AttendanceRecord r : filteredList) {
            present  += r.presentDays;
            absent   += r.absentDays;
            workDays  = Math.max(workDays, r.totalDays);
        }

        if (tvTotalStudents != null) tvTotalStudents.setText(String.valueOf(total));

        double avgPresent = total > 0 ? (double) present / total : 0;
        double avgAbsent  = total > 0 ? (double) absent  / total : 0;
        double presentPct = (total > 0 && workDays > 0)
                ? (double) present / (total * (double) workDays) * 100 : 0;

        if (tvPresentCount != null)
            tvPresentCount.setText(String.format(Locale.getDefault(), "%.1f", avgPresent));
        if (tvPresentPct != null)
            tvPresentPct.setText(String.format(Locale.getDefault(), "(%.1f%%)", presentPct));

        if (tvAbsentCount != null)
            tvAbsentCount.setText(String.format(Locale.getDefault(), "%.1f", avgAbsent));
        double absentPct = 100 - presentPct;
        if (tvAbsentPct != null)
            tvAbsentPct.setText(String.format(Locale.getDefault(), "(%.1f%%)", absentPct));

        if (tvWorkingDays != null) tvWorkingDays.setText(String.valueOf(workDays));
    }

    // =========================================================================
    //  SEND FULL REPORT
    // =========================================================================
    private void promptAndSendReport() {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        et.setHint("demo@example.invalid");

        new AlertDialog.Builder(this)
                .setTitle("Send Full Report")
                .setMessage("Enter the recipient email address:")
                .setView(et)
                .setPositiveButton("Send", (d, w) -> {
                    String email = et.getText().toString().trim();
                    if (email.isEmpty()
                            || !android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                        Toast.makeText(this, "Enter a valid email", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ApiClient.sendFullReport(this, email, json -> {
                        boolean ok = json != null
                                && "success".equalsIgnoreCase(json.optString("status"));
                        Toast.makeText(this,
                                ok  ? "✅ Report sent to " + email
                                        : "❌ Failed: " + (json != null
                                        ? json.optString("message", "Error")
                                        : "No response"),
                                Toast.LENGTH_SHORT).show();
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ── UI helpers ─────────────────────────────────────────────────────────────
    private void showProgress(boolean show) {
        if (progressBar != null)
            progressBar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void showEmpty(boolean empty) {
        if (tvEmpty      != null) tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (recyclerView != null) recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    // =========================================================================
    //  DATA MODEL
    // =========================================================================
    public static class AttendanceRecord {
        public final String pin, name, college, department, course;
        public final int    presentDays, absentDays, totalDays;
        public final double percentage;
        public final String recentStatus, photoUrl;

        public AttendanceRecord(String pin, String name, String college,
                                String department, String course,
                                int presentDays, int absentDays, int totalDays,
                                double percentage, String recentStatus, String photoUrl) {
            this.pin          = pin;
            this.name         = name;
            this.college      = college;
            this.department   = department;
            this.course       = course;
            this.presentDays  = presentDays;
            this.absentDays   = absentDays;
            this.totalDays    = totalDays;
            this.percentage   = percentage;
            this.recentStatus = recentStatus;
            this.photoUrl     = photoUrl;
        }
    }

    // =========================================================================
    //  ADAPTER
    // =========================================================================
    public interface OnRecordClickListener {
        void onClick(AttendanceRecord record);
    }

    static class NewAttendanceAdapter
            extends RecyclerView.Adapter<NewAttendanceAdapter.VH> {

        private final List<AttendanceRecord> list = new ArrayList<>();
        private final OnRecordClickListener  clickListener;
        private int startIndex = 0;

        NewAttendanceAdapter(List<AttendanceRecord> init,
                             OnRecordClickListener listener) {
            if (init != null) list.addAll(init);
            this.clickListener = listener;
        }

        void updateList(List<AttendanceRecord> newList, int startIdx) {
            this.startIndex = startIdx;
            list.clear();
            if (newList != null) list.addAll(newList);
            notifyDataSetChanged();
        }

        @Override
        public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_student_attendance_row, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(VH h, int pos) {
            AttendanceRecord r = list.get(pos);
            if (r == null) return;

            // ── Serial number ──────────────────────────────────────────────
            h.tvSerial.setText(String.valueOf(startIndex + pos + 1));

            // ── PIN ───────────────────────────────────────────────────────
            h.tvPin.setText(r.pin);

            // ── Name ──────────────────────────────────────────────────────
            h.tvName.setText(r.name);

            // ── Department (shown under name) ─────────────────────────────
            if (h.tvBranch != null) {
                String dept = (r.department != null && !r.department.isEmpty()
                        && !r.department.equals("—")) ? r.department : "";
                h.tvBranch.setText(dept);
            }

            // ── College (hidden by default in layout, kept for completeness)
            if (h.tvCollege != null) h.tvCollege.setText(r.college);

            // ── Course ────────────────────────────────────────────────────
            if (h.tvCourse != null) {
                h.tvCourse.setText((r.course != null && !r.course.isEmpty()
                        && !r.course.equals("—")) ? r.course : "");
            }

            // ── Attendance percentage — colour coded ──────────────────────
            String pctText = String.format(Locale.getDefault(), "%.1f%%", r.percentage);
            h.tvPercentage.setText(pctText);
            int col;
            if      (r.percentage >= 75) col = Color.parseColor("#4CAF50");
            else if (r.percentage >= 50) col = Color.parseColor("#FFC107");
            else                          col = Color.parseColor("#F44336");
            h.tvPercentage.setTextColor(col);

            // ── Day counts ────────────────────────────────────────────────
            h.tvPresentDays.setText(String.valueOf(r.presentDays));
            h.tvAbsentDays.setText(String.valueOf(r.absentDays));
            h.tvTotalDays.setText(String.valueOf(r.totalDays));

            // ── Status badge ──────────────────────────────────────────────
            styleStatus(h.tvStatus, r.recentStatus);

            // ── Photo — Glide with ic_person_placeholder fallback ─────────
            // photoUrl is already a full URL (BASE_URL + /student_photo/PIN)
            // Backend now returns an avatar JPEG even when no real photo
            // exists, so Glide will always show something.
            if (h.ivPhoto != null) {
                Glide.with(h.itemView.getContext())
                        .load(r.photoUrl)
                        .diskCacheStrategy(DiskCacheStrategy.NONE)   // no stale cache
                        .skipMemoryCache(false)
                        .placeholder(R.drawable.ic_person_placeholder)
                        .error(R.drawable.ic_person_placeholder)
                        .circleCrop()
                        .into(h.ivPhoto);
            }

            // ── Row click → StudentDetailsActivity ────────────────────────
            h.itemView.setOnClickListener(v -> {
                if (clickListener != null) clickListener.onClick(r);
            });
        }

        private void styleStatus(TextView tv, String status) {
            if (tv == null || status == null) return;
            tv.setText(status);
            String s = status.toLowerCase(Locale.ROOT);
            int bg, fg;
            if      (s.contains("full"))  { bg = 0xFF1B5E20; fg = Color.parseColor("#4CAF50"); }
            else if (s.contains("half"))  { bg = 0xFFE65100; fg = Color.parseColor("#FFC107"); }
            else if (s.contains("out"))   { bg = 0xFF0D47A1; fg = Color.parseColor("#64B5F6"); }
            else if (s.contains("in"))    { bg = 0xFF0D47A1; fg = Color.parseColor("#64B5F6"); }
            else                          { bg = 0xFF7F0000; fg = Color.parseColor("#F44336"); }
            tv.setBackgroundColor(bg);
            tv.setTextColor(fg);
            tv.setPadding(8, 4, 8, 4);
        }

        @Override
        public int getItemCount() { return list.size(); }

        // ── ViewHolder ─────────────────────────────────────────────────────
        static class VH extends RecyclerView.ViewHolder {
            TextView  tvSerial, tvPin, tvName, tvCollege, tvBranch, tvCourse;
            TextView  tvPercentage, tvPresentDays, tvAbsentDays, tvTotalDays, tvStatus;
            ImageView ivPhoto;

            VH(View v) {
                super(v);
                tvSerial      = v.findViewById(R.id.tvSerial);
                ivPhoto       = v.findViewById(R.id.ivStudentPhoto);
                tvPin         = v.findViewById(R.id.tvPin);
                tvName        = v.findViewById(R.id.tvName);
                tvCollege     = v.findViewById(R.id.tvCollege);
                tvBranch      = v.findViewById(R.id.tvBranch);
                tvCourse      = v.findViewById(R.id.tvCourse);
                tvPercentage  = v.findViewById(R.id.tvAttendancePct);
                tvPresentDays = v.findViewById(R.id.tvPresentDays);
                tvAbsentDays  = v.findViewById(R.id.tvAbsentDays);
                tvTotalDays   = v.findViewById(R.id.tvTotalDays);
                tvStatus      = v.findViewById(R.id.tvStatus);
            }
        }
    }
}