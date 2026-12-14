package com.example.attendancefrontend;

/**
 * AttendanceModel  v2.0  – CANONICAL VERSION
 * ────────────────────────────────────────────
 * Single source of truth for attendance data rows.
 *
 * This class is used by:
 *   • AttendanceAdapter       (RecyclerView rows)
 *   • AttendanceReportActivity (report list)
 *   • StudentDetailsActivity   (history list)
 *
 * CONSTRUCTOR (10 params — matches ALL callers):
 *   pin, name, department, college, time, date,
 *   status, totalDays, presentDays, percentage
 *
 * NOTE on StudentDetailsActivity:
 *   It uses getAttendanceHistory() which returns individual day records.
 *   Those records are mapped as:
 *     pin         = pin_number
 *     name        = student_name
 *     department  = department
 *     college     = college_name
 *     time        = time_in  (check-in time as "time" field)
 *     date        = att_date
 *     status      = status
 *     totalDays   = "—"   (not available per-record; use summary above list)
 *     presentDays = "—"
 *     percentage  = String.valueOf(percentage_credit)
 */
public class AttendanceModel {

    private final String pin;
    private final String name;
    private final String department;
    private final String college;
    private final String time;        // time_in from backend, or combined time
    private final String date;        // att_date
    private final String status;      // Present In | Half Day | Full Day | Absent
    private final String totalDays;
    private final String presentDays;
    private final String percentage;  // formatted string, e.g. "87.5%"

    // ── Constructor (10 params) ────────────────────────────────────────────────
    public AttendanceModel(
            String pin,
            String name,
            String department,
            String college,
            String time,
            String date,
            String status,
            String totalDays,
            String presentDays,
            String percentage
    ) {
        this.pin         = pin         != null ? pin         : "";
        this.name        = name        != null ? name        : "";
        this.department  = department  != null ? department  : "";
        this.college     = college     != null ? college     : "";
        this.time        = time        != null ? time        : "—";
        this.date        = date        != null ? date        : "—";
        this.status      = status      != null ? status      : "Absent";
        this.totalDays   = totalDays   != null ? totalDays   : "0";
        this.presentDays = presentDays != null ? presentDays : "0";
        this.percentage  = percentage  != null ? percentage  : "0.0%";
    }

    // ── Getters ────────────────────────────────────────────────────────────────
    public String getPin()         { return pin;         }
    public String getName()        { return name;        }
    public String getDepartment()  { return department;  }
    public String getCollege()     { return college;     }
    public String getTime()        { return time;        }
    public String getDate()        { return date;        }
    public String getStatus()      { return status;      }
    public String getTotalDays()   { return totalDays;   }
    public String getPresentDays() { return presentDays; }
    public String getPercentage()  { return percentage;  }
}