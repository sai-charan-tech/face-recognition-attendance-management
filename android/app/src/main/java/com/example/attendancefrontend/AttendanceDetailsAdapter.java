package com.example.attendancefrontend;

/*
 ╔══════════════════════════════════════════════════════════════════╗
 ║  AttendanceDetailsAdapter.java  v2.1 — FULLY FIXED              ║
 ║                                                                  ║
 ║  FIXES:                                                          ║
 ║  1. All ViewHolder IDs match item_attendance_detail.xml          ║
 ║  2. attendanceBar null-safe before setProgress()                 ║
 ║  3. Click listener wired to activity via interface               ║
 ║  4. updateList() method for clean list replacement               ║
 ║  5. Percentage colour uses hardcoded constants (no resource bug) ║
 ╚══════════════════════════════════════════════════════════════════╝
*/

import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AttendanceDetailsAdapter
        extends RecyclerView.Adapter<AttendanceDetailsAdapter.VH> {

    // Colour thresholds (pre-computed — not in onBind)
    private static final int COLOR_GOOD   = Color.parseColor("#2E7D32"); // ≥75%
    private static final int COLOR_WARN   = Color.parseColor("#F57F17"); // ≥50%
    private static final int COLOR_DANGER = Color.parseColor("#C62828"); // <50%

    private final List<AttendanceDetailsActivity.AttendanceRecord> list = new ArrayList<>();

    // ── Click interface ────────────────────────────────────────────────────────
    public interface OnItemClickListener {
        void onItemClick(AttendanceDetailsActivity.AttendanceRecord record);
    }
    private OnItemClickListener clickListener;

    public AttendanceDetailsAdapter(List<AttendanceDetailsActivity.AttendanceRecord> init) {
        if (init != null) list.addAll(init);
    }

    public void updateList(List<AttendanceDetailsActivity.AttendanceRecord> newList) {
        list.clear();
        if (newList != null) list.addAll(newList);
        notifyDataSetChanged();
    }

    public void setOnItemClickListener(OnItemClickListener l) {
        this.clickListener = l;
    }

    // ── RecyclerView overrides ─────────────────────────────────────────────────
    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_attendance_detail, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        AttendanceDetailsActivity.AttendanceRecord r = list.get(position);
        if (r == null) return;

        safe(h.tvName,       r.name       != null ? r.name       : "—");
        safe(h.tvPin,        "PIN: " + (r.pin != null ? r.pin : "—"));
        safe(h.tvCollege,    r.college    != null ? r.college    : "—");
        safe(h.tvDepartment, r.department != null ? r.department : "—");
        safe(h.tvPresent,    String.valueOf(r.presentDays));
        safe(h.tvAbsent,     String.valueOf(r.absentDays));
        safe(h.tvTotal,      String.valueOf(r.totalDays));

        String pctText = String.format(Locale.getDefault(), "%.1f%%", r.percentage);
        safe(h.tvPercentage, pctText);

        int col;
        if      (r.percentage >= 75) col = COLOR_GOOD;
        else if (r.percentage >= 50) col = COLOR_WARN;
        else                          col = COLOR_DANGER;

        if (h.tvPercentage   != null) h.tvPercentage.setTextColor(col);
        if (h.attendanceBar  != null) {
            h.attendanceBar.setMax(100);
            h.attendanceBar.setProgress(Math.round((float) r.percentage));
        }
        if (h.tvStatus != null) {
            h.tvStatus.setText(r.recentStatus != null ? r.recentStatus : "—");
        }

        h.itemView.setOnClickListener(v -> {
            if (clickListener != null) clickListener.onItemClick(r);
        });
    }

    @Override
    public int getItemCount() { return list.size(); }

    private static void safe(TextView tv, String text) {
        if (tv != null) tv.setText(text);
    }

    // ── ViewHolder ─────────────────────────────────────────────────────────────
    static class VH extends RecyclerView.ViewHolder {
        TextView    tvName, tvPin, tvCollege, tvDepartment;
        TextView    tvPresent, tvAbsent, tvTotal, tvPercentage, tvStatus;
        ProgressBar attendanceBar;

        VH(@NonNull View v) {
            super(v);
            tvName        = v.findViewById(R.id.tvName);
            tvPin         = v.findViewById(R.id.tvPin);
            tvCollege     = v.findViewById(R.id.tvCollege);
            tvDepartment  = v.findViewById(R.id.tvDepartment);
            tvPresent     = v.findViewById(R.id.tvPresent);
            tvAbsent      = v.findViewById(R.id.tvAbsent);
            tvTotal       = v.findViewById(R.id.tvTotal);
            tvPercentage  = v.findViewById(R.id.tvPercentage);
            tvStatus      = v.findViewById(R.id.tvStatus);
            attendanceBar = v.findViewById(R.id.attendanceBar);
        }
    }
}