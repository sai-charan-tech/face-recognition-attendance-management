"""Apply the example campus policy to synthetic visits. All times are local."""
from datetime import time


def credit(now: time, metres: int, *, matched=True, arrival=None, closed=False) -> float:
    if metres < 0:
        raise ValueError("Distance must be nonnegative")
    if not matched:
        raise ValueError("No verified match")
    if not time(7) <= now < time(18):
        raise ValueError("Outside attendance hours")
    if metres > 1200:
        raise ValueError("Outside the example campus")
    if closed:
        raise ValueError("Visit already closed")
    if arrival is None:
        return 0.25
    if not time(7) <= arrival <= now:
        raise ValueError("Invalid arrival")
    def seconds(t):
        return 3600 * t.hour + 60 * t.minute + t.second
    elapsed = seconds(now) - seconds(arrival)
    if elapsed < 3 * 3600:
        raise ValueError("A three-hour visit is required for check-out")
    return 1.0 if elapsed >= 6 * 3600 else 0.5


if __name__ == "__main__":
    for hour in [8, 11, 14]:
        start = None if hour == 8 else time(8)
        print(f"{hour:02}:00   {credit(time(hour), 400, arrival=start):.2f} credit")
