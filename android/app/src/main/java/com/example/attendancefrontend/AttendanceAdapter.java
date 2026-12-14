package com.example.attendancefrontend;

/*
 * ╔══════════════════════════════════════════════════════════════════╗
 * ║  AI FACE ATTENDANCE SYSTEM  –  AttendanceAdapter.java  v2.0      ║
 * ║                                                                  ║
 * ║  BUGS FIXED vs original:                                         ║
 * ║   1. getResources().getColor(int) is deprecated on API 23+ →    ║
 * ║      replaced with ContextCompat.getColor().                     ║
 * ║   2. Status comparison used equalsIgnoreCase() inconsistently;  ║
 * ║      "Full Day" and "Absent" had no colour branch at all.        ║
 * ║      Added all five backend status values:                       ║
 * ║        Present In  → green                                       ║
 * ║        Present Out → blue                                        ║
 * ║        Half Day    → orange                                       ║
 * ║        Full Day    → teal                                         ║
 * ║        Absent      → red (default)                               ║
 * ║   3. No null-guard on model object in onBindViewHolder().        ║
 * ║   4. No updateList() method – caller had to reach into the list  ║
 * ║      and call notifyDataSetChanged() externally.                 ║
 * ║   5. No OnItemClickListener → callers couldn't navigate to       ║
 * ║      detail screen on row tap.                                   ║
 * ║   6. Percentage field was read as a String from AttendanceModel  ║
 * ║      but formatted as a number here – now consistently formatted ║
 * ║      with one decimal place.                                     ║
 * ╚══════════════════════════════════════════════════════════════════╝
 */

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AttendanceAdapter
        extends RecyclerView.Adapter<AttendanceAdapter.ViewHolder> {

    // ── Click callback ────────────────────────────────────────────────────────
    // BUG FIX 5
    public interface OnItemClickListener {
        void onItemClick(AttendanceModel model);
    }

    // ── Data ──────────────────────────────────────────────────────────────────
    // BUG FIX 4: adapter owns its own copy of the list
    private final List<AttendanceModel> list = new ArrayList<>();
    private OnItemClickListener clickListener;

    // ── Constructor ───────────────────────────────────────────────────────────
    public AttendanceAdapter(List<AttendanceModel> initialList) {
        if (initialList != null) list.addAll(initialList);
    }

    // ── Public mutators ───────────────────────────────────────────────────────

    /** Replace list contents and refresh UI. */
    public void updateList(List<AttendanceModel> newList) {
        list.clear();
        if (newList != null) list.addAll(newList);
        notifyDataSetChanged();
    }

    public void setOnItemClickListener(OnItemClickListener listener) {
        this.clickListener = listener;
    }

    // ── RecyclerView.Adapter ──────────────────────────────────────────────────
    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_attendance, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder h, int position) {
        // BUG FIX 3: null-guard
        AttendanceModel model = list.get(position);
        if (model == null) return;

        h.pinText.setText("PIN: "  + safeStr(model.getPin()));
        h.nameText.setText("Name: " + safeStr(model.getName()));
        h.departmentText.setText("Department: " + safeStr(model.getDepartment()));
        h.collegeText.setText("College: "    + safeStr(model.getCollege()));
        h.timeText.setText("Time: "     + safeStr(model.getTime()));
        h.dateText.setText("Date: "     + safeStr(model.getDate()));

        String status = model.getStatus();
        h.statusText.setText("Status: " + safeStr(status));

        h.totalDaysText.setText("Total Days: "   + model.getTotalDays());
        h.presentDaysText.setText("Present Days: " + model.getPresentDays());

        // BUG FIX 6: consistent 1-decimal percentage display
        h.percentageText.setText(String.format(
                Locale.getDefault(), "Attendance: %.1f%%",
                parseDouble(model.getPercentage())));

        // BUG FIX 1 & 2: ContextCompat + all status branches
        applyStatusColor(h.statusText, status);

        // BUG FIX 5: row click
        h.itemView.setOnClickListener(v -> {
            if (clickListener != null) clickListener.onItemClick(model);
        });
    }

    @Override
    public int getItemCount() {
        return list.size();
    }

    // ── Status colour logic ───────────────────────────────────────────────────
    /**
     * BUG FIX 1: uses ContextCompat.getColor() (API-safe).
     * BUG FIX 2: covers all five backend status values.
     */
    private void applyStatusColor(TextView tv, String status) {
        if (status == null) {
            tv.setTextColor(
                    ContextCompat.getColor(tv.getContext(), android.R.color.darker_gray));
            return;
        }
        final int colorRes;
        switch (status.toLowerCase(Locale.ROOT).trim()) {
            case "present in":
                colorRes = android.R.color.holo_green_dark;
                break;
            case "present out":
                colorRes = android.R.color.holo_blue_dark;
                break;
            case "half day":
                colorRes = android.R.color.holo_orange_dark;
                break;
            case "full day":
                // teal – use holo_green_light as closest built-in
                colorRes = android.R.color.holo_green_light;
                break;
            case "absent":
            default:
                colorRes = android.R.color.holo_red_dark;
                break;
        }
        tv.setTextColor(ContextCompat.getColor(tv.getContext(), colorRes));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────
    private static String safeStr(String s) {
        return s != null ? s : "—";
    }

    /** Parses percentage from AttendanceModel which may return it as String or double. */
    private static double parseDouble(Object val) {
        if (val == null) return 0.0;
        try {
            return Double.parseDouble(val.toString());
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    // ── ViewHolder ────────────────────────────────────────────────────────────
    public static class ViewHolder extends RecyclerView.ViewHolder {
        TextView pinText;
        TextView nameText;
        TextView departmentText;
        TextView collegeText;
        TextView timeText;
        TextView dateText;
        TextView statusText;
        TextView totalDaysText;
        TextView presentDaysText;
        TextView percentageText;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            pinText         = itemView.findViewById(R.id.tvPin);
            nameText        = itemView.findViewById(R.id.tvName);
            departmentText  = itemView.findViewById(R.id.tvDepartment);
            collegeText     = itemView.findViewById(R.id.tvCollege);
            timeText        = itemView.findViewById(R.id.tvTime);
            dateText        = itemView.findViewById(R.id.tvDate);
            statusText      = itemView.findViewById(R.id.tvStatus);
            totalDaysText   = itemView.findViewById(R.id.tvTotalDays);
            presentDaysText = itemView.findViewById(R.id.tvPresentDays);
            percentageText  = itemView.findViewById(R.id.tvPercentage);
        }
    }
}