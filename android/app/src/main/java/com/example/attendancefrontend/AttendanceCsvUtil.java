package com.example.attendancefrontend;

/*
 * ╔══════════════════════════════════════════════════════════════════╗
 * ║  AI FACE ATTENDANCE SYSTEM  –  AttendanceCsvUtil.java v2.0       ║
 * ║                                                                  ║
 * ║  BUGS FIXED vs original:                                         ║
 * ║   1. Used Environment.getExternalStoragePublicDirectory() which  ║
 * ║      requires WRITE_EXTERNAL_STORAGE (blocked on API 29+).       ║
 * ║      → Now uses Context.getExternalFilesDir() (no permission     ║
 * ║        needed on API 19+, works on all modern Android).          ║
 * ║   2. CSV columns only matched old schema (Name, Course, College, ║
 * ║      Time). Now aligned with the full backend attendance table:  ║
 * ║      PIN, Name, College, Department, Date, Time In, Time Out,    ║
 * ║      Status, Credit, Percentage.                                 ║
 * ║   3. No CSV value escaping → commas inside values broke the CSV. ║
 * ║      → All values now wrapped in quotes and internal quotes      ║
 * ║        doubled per RFC 4180.                                      ║
 * ║   4. FileWriter not closed in finally block → resource leak on   ║
 * ║      exception. → Now uses try-with-resources.                   ║
 * ║   5. No return value → caller couldn't tell if save succeeded.   ║
 * ║      → Now returns the absolute file path on success, null on    ║
 * ║        failure.                                                   ║
 * ║   6. readCsv() method added so UI can display saved records.     ║
 * ╚══════════════════════════════════════════════════════════════════╝
 */

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class AttendanceCsvUtil {

    private static final String TAG      = "AttendanceCsvUtil";
    private static final String DIR_NAME = "AttendanceExports";
    private static final String CSV_NAME = "attendance_export.csv";

    /** Header row – must stay in sync with {@link #appendRow}. */
    private static final String CSV_HEADER =
            "PIN,Name,College,Department,Date,Time In,Time Out,"
                    + "Status,Attendance Type,Credit,Percentage\n";

    // =========================================================================
    //  WRITE
    // =========================================================================

    /**
     * Appends one attendance record to the CSV file.
     *
     * BUG FIX 1: Uses {@code Context.getExternalFilesDir()} instead of
     * {@code Environment.getExternalStoragePublicDirectory()} so that no
     * WRITE_EXTERNAL_STORAGE permission is required on Android 10+.
     *
     * BUG FIX 2: Column set expanded to match the full backend attendance table.
     *
     * BUG FIX 3: All values are RFC 4180 quoted so commas inside strings
     * don't corrupt the CSV structure.
     *
     * BUG FIX 4: Uses try-with-resources to guarantee the writer is closed
     * even if an exception is thrown mid-write.
     *
     * @param pin         student PIN number
     * @param name        student full name
     * @param college     college name
     * @param department  department / branch
     * @param date        attendance date  (e.g. "2026-05-18")
     * @param timeIn      time-in  string  (e.g. "08:30:00", or "—" if absent)
     * @param timeOut     time-out string  (e.g. "15:45:00", or "—")
     * @param status      "Present In" | "Half Day" | "Full Day" | "Absent"
     * @param attType     "Present In" | "Present Out" | "Absent"
     * @param credit      percentage credit for this day  (0.0, 0.25, 0.5, 1.0)
     * @param percentage  overall attendance percentage for this student
     * @return absolute path of the CSV file, or null on failure
     */
    public static String appendRow(
            Context context,
            String pin,
            String name,
            String college,
            String department,
            String date,
            String timeIn,
            String timeOut,
            String status,
            String attType,
            double credit,
            double percentage) {

        File dir = getCsvDir(context);
        if (dir == null) {
            Log.e(TAG, "Could not resolve CSV directory");
            return null;
        }

        File file = new File(dir, CSV_NAME);
        boolean needHeader = !file.exists();

        // BUG FIX 4: try-with-resources
        try (FileWriter writer = new FileWriter(file, /* append= */ true)) {
            if (needHeader) {
                writer.write(CSV_HEADER);
            }
            writer.write(buildRow(
                    pin, name, college, department,
                    date, timeIn, timeOut,
                    status, attType,
                    String.valueOf(credit),
                    String.format(Locale.US, "%.2f", percentage)));
            writer.flush();
            Log.d(TAG, "CSV row written → " + file.getAbsolutePath());
            return file.getAbsolutePath();
        } catch (IOException e) {
            Log.e(TAG, "appendRow failed", e);
            return null;
        }
    }

    /**
     * Convenience overload – uses today's date and blank time fields.
     * Matches the signature expected by callers that only have basic info.
     *
     * This replaces the original {@code saveAttendance()} method but keeps
     * backward compatibility with code that calls with the old 4-param form.
     *
     * @param name        student full name
     * @param course      course / department name
     * @param college     college name
     * @param time        combined time string (used as timeIn)
     * @return absolute path of the CSV file, or null on failure
     */
    public static String saveAttendance(
            Context context,
            String name,
            String course,
            String college,
            String time) {

        String today = new SimpleDateFormat(
                "yyyy-MM-dd", Locale.getDefault()).format(new Date());

        return appendRow(
                context,
                "—",        // pin unknown in old-style call
                name,
                college,
                course,     // course used as department
                today,
                time,       // timeIn
                "—",        // timeOut unknown
                "Present In",
                "Present In",
                0.25,
                0.0);
    }

    // =========================================================================
    //  READ
    // =========================================================================

    /**
     * Reads all rows from the CSV file and returns them as a list of string
     * arrays (one array per row, split by comma – header row excluded).
     *
     * NEW METHOD: caller can display the saved data in a RecyclerView or share.
     *
     * @return list of String[] rows; empty list if file does not exist or error
     */
    public static List<String[]> readAll(Context context) {
        List<String[]> rows = new ArrayList<>();
        File file = new File(getCsvDir(context), CSV_NAME);
        if (!file.exists()) return rows;

        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            boolean first = true;
            while ((line = br.readLine()) != null) {
                if (first) { first = false; continue; }   // skip header
                if (!line.trim().isEmpty()) {
                    rows.add(parseCsvLine(line));
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "readAll failed", e);
        }
        return rows;
    }

    /**
     * Returns the absolute path of the CSV file, or null if it has not been
     * created yet.
     */
    public static String getCsvFilePath(Context context) {
        File file = new File(getCsvDir(context), CSV_NAME);
        return file.exists() ? file.getAbsolutePath() : null;
    }

    /**
     * Deletes the CSV file (e.g. after sharing it).
     *
     * @return true if deleted or file did not exist; false on failure
     */
    public static boolean deleteCsv(Context context) {
        File file = new File(getCsvDir(context), CSV_NAME);
        return !file.exists() || file.delete();
    }

    // =========================================================================
    //  PRIVATE HELPERS
    // =========================================================================

    /**
     * Resolves (and creates if needed) the CSV export directory inside the
     * app's external files dir – no WRITE_EXTERNAL_STORAGE permission required.
     */
    private static File getCsvDir(Context context) {
        // BUG FIX 1: use app-scoped external storage
        File base = context.getExternalFilesDir(null);
        if (base == null) {
            // Fallback to internal storage when external is unavailable
            base = context.getFilesDir();
        }
        File dir = new File(base, DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            Log.e(TAG, "Could not create directory: " + dir.getAbsolutePath());
            return null;
        }
        return dir;
    }

    /**
     * Builds a single CSV row from the given values.
     * BUG FIX 3: values are RFC 4180 quoted to survive commas and quotes inside.
     */
    private static String buildRow(String... values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            sb.append(csvQuote(values[i] != null ? values[i] : ""));
            if (i < values.length - 1) sb.append(',');
        }
        sb.append('\n');
        return sb.toString();
    }

    /**
     * Wraps a value in double-quotes and escapes any internal double-quotes
     * by doubling them (RFC 4180 §2).
     */
    private static String csvQuote(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    /**
     * Naïve CSV line parser that handles RFC 4180 quoted fields.
     * Sufficient for the columns this utility writes (no embedded newlines).
     */
    private static String[] parseCsvLine(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;                    // skip doubled quote
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == ',' && !inQuotes) {
                tokens.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        tokens.add(current.toString());
        return tokens.toArray(new String[0]);
    }
}