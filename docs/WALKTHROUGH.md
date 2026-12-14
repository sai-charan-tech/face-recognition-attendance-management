# Face Recognition Attendance Management walkthrough

## A visit from enrollment to reporting

1. Watch [enrollment and recognition](walkthrough.mp4). The animation represents a fictional student. The gallery illustrates the corresponding Android screens.
2. In the [local calculator](http://127.0.0.1:8080/demo/#demo), choose **No entry yet**, set the time to 08:00 and keep the distance at 400 m. An arrival carries 0.25 credit.
3. Set **Arrived at 08:00**, then try the boundary values below. Each trial represents a separate possible visit.
4. Move the distance past 1,200 m, or choose **Already checked out**. Neither case permits another mark.

| Time | Expected result |
| --- | --- |
| 10:59 | Too early |
| 11:00 | Half day, 0.50 |
| 14:00 | Full day, 1.00 |
| 18:00 | Outside the sample window |

## Follow the implementation

Use [example.py](../example.py) to isolate timing. In [the server](../backend/app.py), follow `/upload_sample`, `/train`, `/recognize`, `/mark_attendance` and `/today_attendance`. The report tables project the visit history into daily and cumulative totals. The mobile app delegates requests to [ApiClient](../android/app/src/main/java/com/example/attendancefrontend/ApiClient.java).

A claimed PIN, a match and a written record are separate steps in this prototype. A production version needs a short-lived, server-verifiable link between recognition and the mark, plus a review path for incorrect matches.

[Back to the project](../README.md)
