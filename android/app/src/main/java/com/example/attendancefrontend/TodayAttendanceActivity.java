package com.example.attendancefrontend;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * TodayAttendanceActivity v3.0
 *
 * Layout  : activity_today_attendance.xml  (fully updated)
 * Features:
 *  • College banner at top with date/time
 *  • Summary cards: Total | Present In | Present Out | Absent | %
 *  • Branch-wise filter chips (ALL + each dept from DB)
 *  • Table rows: circular capture-photo | PIN | Name | College |
 *                Branch | Status badge | Marked time
 *  • Search by name or PIN
 *  • SwipeRefresh
 *
 * PHOTO LOGIC:
 *  Backend /today_attendance returns student_photo_url for each record.
 *  That is the CAPTURE photo (taken at attendance time), stored under
 *  data/captures/<pin>/<date_time>.jpg  and served via /capture_photo/<pin>/<filename>
 *  If no capture photo exists, fall back to /student_photo/<pin>
 *  which itself falls back to an auto-generated avatar.
 */
public class TodayAttendanceActivity extends AppCompatActivity {

    // ── Views ────────────────────────────────────────────────────────────
    private TextView           tvCollegeName, tvDateTime;
    private TextView           tvTotalStudents, tvPresentIn, tvPresentOut,
            tvAbsent, tvPercent;
    private EditText           etSearch;
    private RecyclerView       recyclerView;
    private SwipeRefreshLayout swipeRefresh;
    private ProgressBar        progressBar;
    private LinearLayout       layoutBranchChips;
    private TextView           tvEmpty;

    // ── Adapter / data ───────────────────────────────────────────────────
    private TodayAdapter            adapter;
    private final List<TodayRecord> masterList   = new ArrayList<>();
    private final List<TodayRecord> filteredList = new ArrayList<>();
    private String currentBranch = "ALL";
    private String searchQuery   = "";

    // ════════════════════════════════════════════════════════════════════
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_today_attendance);

        if (getSupportActionBar() != null) getSupportActionBar().hide();

        bindViews();

        tvDateTime.setText(new SimpleDateFormat(
                "EEE, dd MMM yyyy  HH:mm", Locale.getDefault()).format(new Date()));

        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TodayAdapter(filteredList);
        recyclerView.setAdapter(adapter);

        swipeRefresh.setColorSchemeResources(R.color.accent_blue);
        swipeRefresh.setOnRefreshListener(() -> loadToday());

        ImageButton btnBack = findViewById(R.id.btnBack);
        if (btnBack != null) btnBack.setOnClickListener(v -> finish());

        setupSearch();
        loadToday();
    }

    // ── Bind ────────────────────────────────────────────────────────────
    private void bindViews() {
        tvCollegeName   = findViewById(R.id.tvCollegeName);
        tvDateTime      = findViewById(R.id.tvDateTime);
        tvTotalStudents = findViewById(R.id.tvTotalStudents);
        tvPresentIn     = findViewById(R.id.tvPresentIn);
        tvPresentOut    = findViewById(R.id.tvPresentOut);
        tvAbsent        = findViewById(R.id.tvAbsent);
        tvPercent       = findViewById(R.id.tvPercent);
        etSearch        = findViewById(R.id.etSearch);
        recyclerView    = findViewById(R.id.recyclerView);
        swipeRefresh    = findViewById(R.id.swipeRefresh);
        progressBar     = findViewById(R.id.progressBar);
        layoutBranchChips = findViewById(R.id.layoutBranchChips);
        tvEmpty         = findViewById(R.id.tvEmpty);
    }

    // ── Search ──────────────────────────────────────────────────────────
    private void setupSearch() {
        if (etSearch == null) return;
        etSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                searchQuery = s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }
            public void afterTextChanged(Editable s) {}
        });
    }

    // ════════════════════════════════════════════════════════════════════
    //  LOAD  GET /today_attendance
    // ════════════════════════════════════════════════════════════════════
    private void loadToday() {
        showProgress(true);
        if (tvEmpty != null) tvEmpty.setVisibility(View.GONE);

        ApiClient.getTodayAttendance(this, json -> {
            swipeRefresh.setRefreshing(false);
            showProgress(false);

            if (json == null || !"success".equalsIgnoreCase(json.optString("status"))) {
                Toast.makeText(this, "Failed to load today's data", Toast.LENGTH_SHORT).show();
                showEmpty(true);
                return;
            }

            // ── College name from first record ──────────────────────────
            String collegeName = "";

            masterList.clear();
            Set<String> branches = new LinkedHashSet<>();
            branches.add("ALL");

            int totalPresIn  = 0;
            int totalPresOut = 0;
            int totalAbsent  = 0;
            int totalCount   = 0;

            // ── Parse summary-level data ────────────────────────────────
            // Backend returns data[] = list of dept objects each with records[]
            JSONArray deptArr = json.optJSONArray("data");

            // Also check for flat absent list (students with no attendance today)
            // We need ALL students + their status, so we also load all_students
            JSONArray allStudents = json.optJSONArray("all_students");

            if (deptArr != null) {
                for (int i = 0; i < deptArr.length(); i++) {
                    JSONObject dept = deptArr.optJSONObject(i);
                    if (dept == null) continue;

                    String deptName = dept.optString("department", "Unknown");
                    branches.add(deptName);

                    JSONArray records = dept.optJSONArray("records");
                    if (records == null) continue;

                    for (int j = 0; j < records.length(); j++) {
                        JSONObject r = records.optJSONObject(j);
                        if (r == null) continue;

                        String status = r.optString("status", "—");

                        // Use capture photo URL if available, else fall back to profile photo
                        String capturePhotoUrl = r.optString("capture_photo_url", "");
                        String profilePhotoUrl = ApiClient.BASE_URL +
                                r.optString("student_photo_url",
                                        "/student_photo/" + r.optString("pin_number", ""));

                        // prefer capture photo (taken at mark time), fallback to profile
                        String photoUrl = (!capturePhotoUrl.isEmpty())
                                ? capturePhotoUrl
                                : profilePhotoUrl;

                        // Determine marked time: use time_in for Present In,
                        // time_out for Present Out / Full Day / Half Day
                        String markedTime = "—";
                        String timeIn  = r.optString("time_in",  "");
                        String timeOut = r.optString("time_out", "");
                        if (!timeOut.isEmpty() && !timeOut.equals("null"))
                            markedTime = timeOut;
                        else if (!timeIn.isEmpty() && !timeIn.equals("null"))
                            markedTime = timeIn;

                        String college = r.optString("college_name", "");
                        if (collegeName.isEmpty() && !college.isEmpty())
                            collegeName = college;

                        masterList.add(new TodayRecord(
                                r.optString("pin_number",   ""),
                                r.optString("student_name", ""),
                                college,
                                deptName,
                                status,
                                timeIn,
                                timeOut,
                                markedTime,
                                photoUrl
                        ));

                        String st = status.toLowerCase(Locale.ROOT);
                        if (st.contains("in"))   totalPresIn++;
                        else if (st.contains("out") || st.contains("full") || st.contains("half")) totalPresOut++;
                        else totalAbsent++;
                        totalCount++;
                    }
                }
            }

            // ── Also add absent students if backend sends them ──────────
            if (allStudents != null) {
                Set<String> presentPins = new LinkedHashSet<>();
                for (TodayRecord r : masterList) presentPins.add(r.pin);

                for (int i = 0; i < allStudents.length(); i++) {
                    JSONObject s = allStudents.optJSONObject(i);
                    if (s == null) continue;
                    String pin = s.optString("pin_number", "");
                    if (presentPins.contains(pin)) continue;

                    String dept = s.optString("department", "Unknown");
                    branches.add(dept);
                    String college = s.optString("college_name", "");
                    if (collegeName.isEmpty() && !college.isEmpty())
                        collegeName = college;

                    masterList.add(new TodayRecord(
                            pin,
                            s.optString("student_name", ""),
                            college, dept,
                            "Absent", "", "", "—",
                            ApiClient.BASE_URL + "/student_photo/" + pin
                    ));
                    totalAbsent++;
                    totalCount++;
                }
            }

            // ── Update college name banner ───────────────────────────────
            if (tvCollegeName != null)
                tvCollegeName.setText(collegeName.isEmpty() ? "College" : collegeName);

            // ── Update summary cards ─────────────────────────────────────
            safe(tvTotalStudents, String.valueOf(totalCount));
            safe(tvPresentIn,     String.valueOf(totalPresIn));
            safe(tvPresentOut,    String.valueOf(totalPresOut));
            safe(tvAbsent,        String.valueOf(totalAbsent));

            double pct = totalCount > 0
                    ? ((totalPresIn + totalPresOut) * 100.0 / totalCount) : 0;
            safe(tvPercent, String.format(Locale.getDefault(), "%.1f%%", pct));

            buildBranchChips(new ArrayList<>(branches));
            applyFilter();
        });
    }

    // ── Branch chips ─────────────────────────────────────────────────────
    private void buildBranchChips(List<String> branches) {
        if (layoutBranchChips == null) return;
        layoutBranchChips.removeAllViews();

        for (String b : branches) {
            // Count for label
            long cnt = masterList.stream()
                    .filter(r -> "ALL".equals(b) || r.department.equals(b))
                    .count();

            Button chip = new Button(this);
            chip.setText(b + "\n(" + cnt + ")");
            chip.setTextSize(11f);
            chip.setPadding(24, 10, 24, 10);
            chip.setAllCaps(false);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(8);
            chip.setLayoutParams(lp);

            boolean selected = b.equals(currentBranch);
            chip.setBackgroundColor(selected
                    ? 0xFF1976D2   // blue selected
                    : 0xFF1E3A5F); // dark default
            chip.setTextColor(selected ? 0xFFFFFFFF : 0xFF64B5F6);

            chip.setOnClickListener(v -> {
                currentBranch = b;
                buildBranchChips(branches);
                applyFilter();
            });
            layoutBranchChips.addView(chip);
        }
    }

    // ── Apply filter + search ────────────────────────────────────────────
    private void applyFilter() {
        filteredList.clear();
        for (TodayRecord r : masterList) {
            if (!"ALL".equals(currentBranch) && !r.department.equals(currentBranch))
                continue;
            if (!searchQuery.isEmpty()) {
                boolean match = r.pin.toLowerCase(Locale.ROOT).contains(searchQuery)
                        || r.name.toLowerCase(Locale.ROOT).contains(searchQuery);
                if (!match) continue;
            }
            filteredList.add(r);
        }
        adapter.notifyDataSetChanged();
        showEmpty(filteredList.isEmpty());
    }

    private List<String> getAllBranches() {
        Set<String> set = new LinkedHashSet<>();
        set.add("ALL");
        for (TodayRecord r : masterList) set.add(r.department);
        return new ArrayList<>(set);
    }

    // ── Helpers ──────────────────────────────────────────────────────────
    private void showProgress(boolean show) {
        if (progressBar != null)
            progressBar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void showEmpty(boolean empty) {
        if (tvEmpty      != null) tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (recyclerView != null) recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void safe(TextView tv, String text) {
        if (tv != null) tv.setText(text);
    }

    // ════════════════════════════════════════════════════════════════════
    //  DATA MODEL
    // ════════════════════════════════════════════════════════════════════
    public static class TodayRecord {
        public final String pin, name, college, department,
                status, timeIn, timeOut, markedTime, photoUrl;

        public TodayRecord(String pin, String name, String college,
                           String department, String status,
                           String timeIn, String timeOut,
                           String markedTime, String photoUrl) {
            this.pin        = pin;
            this.name       = name;
            this.college    = college;
            this.department = department;
            this.status     = status;
            this.timeIn     = timeIn;
            this.timeOut    = timeOut;
            this.markedTime = markedTime;
            this.photoUrl   = photoUrl;
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  ADAPTER  — table rows
    // ════════════════════════════════════════════════════════════════════
    static class TodayAdapter extends RecyclerView.Adapter<TodayAdapter.VH> {

        private final List<TodayRecord> list;

        TodayAdapter(List<TodayRecord> list) { this.list = list; }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_today_attendance, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            TodayRecord r = list.get(pos);
            if (r == null) return;

            // ── Serial ────────────────────────────────────────────────
            if (h.tvSerial != null) h.tvSerial.setText(String.valueOf(pos + 1));

            // ── Photo: capture photo (at attendance time) OR profile ──
            if (h.ivPhoto != null) {
                Glide.with(h.itemView.getContext())
                        .load(r.photoUrl)
                        .diskCacheStrategy(DiskCacheStrategy.NONE)
                        .skipMemoryCache(true)
                        .placeholder(R.drawable.ic_person_placeholder)
                        .error(R.drawable.ic_person_placeholder)
                        .circleCrop()
                        .into(h.ivPhoto);
            }

            // ── Text fields ───────────────────────────────────────────
            safe(h.tvPin,     r.pin);
            safe(h.tvName,    r.name.isEmpty() ? "—" : r.name);
            safe(h.tvCollege, r.college.isEmpty() ? "—" : r.college);
            safe(h.tvBranch,  r.department.isEmpty() ? "—" : r.department);
            safe(h.tvTime,    r.markedTime);

            // ── Status badge ──────────────────────────────────────────
            styleStatus(h.tvStatus, r.status);
        }

        private void styleStatus(TextView tv, String status) {
            if (tv == null) return;
            tv.setText(status == null || status.isEmpty() ? "Absent" : status);
            if (status == null) { tv.setBackgroundColor(0xFF7F0000); tv.setTextColor(0xFFF44336); return; }
            String s = status.toLowerCase(Locale.ROOT);
            int bg, fg;
            if      (s.contains("full"))  { bg = 0xFF1B5E20; fg = 0xFF4CAF50; }
            else if (s.contains("half"))  { bg = 0xFF4E2600; fg = 0xFFFFC107; }
            else if (s.contains("out"))   { bg = 0xFF0D47A1; fg = 0xFF64B5F6; }
            else if (s.contains("in") && !s.contains("absent"))
            { bg = 0xFF1B5E20; fg = 0xFF66BB6A; }
            else                          { bg = 0xFF7F0000; fg = 0xFFF44336; }
            tv.setBackgroundColor(bg);
            tv.setTextColor(fg);
            tv.setPadding(16, 6, 16, 6);
        }

        private void safe(TextView tv, String text) {
            if (tv != null) tv.setText(text);
        }

        @Override
        public int getItemCount() { return list.size(); }

        // ── ViewHolder ────────────────────────────────────────────────
        static class VH extends RecyclerView.ViewHolder {
            TextView  tvSerial, tvPin, tvName, tvCollege, tvBranch, tvStatus, tvTime;
            ImageView ivPhoto;

            VH(@NonNull View v) {
                super(v);
                tvSerial  = v.findViewById(R.id.tvSerial);
                ivPhoto   = v.findViewById(R.id.ivStudentPhoto);
                tvPin     = v.findViewById(R.id.tvPin);
                tvName    = v.findViewById(R.id.tvName);
                tvCollege = v.findViewById(R.id.tvCollege);
                tvBranch  = v.findViewById(R.id.tvBranch);
                tvStatus  = v.findViewById(R.id.tvStatus);
                tvTime    = v.findViewById(R.id.tvMarkedTime);
            }
        }
    }
}