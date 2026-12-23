# GPS regression ride

Use the debug build with the `.testing` package suffix on a test phone. It keeps its own data. Use a second GPS recorder or a calibrated odometer for comparison. Have a passenger operate the phone or pull over safely before interacting with it.

1. Select Ready to ride outdoors. Travel about 3 km. Lock the screen, leave the app in the background, and stop for 15 minutes with a clear view of the sky. Continue another kilometre without opening the app. Confirm one ride, no automatic save, no jump during the stop, and about 15 minutes of idle time.
2. Repeat with location disabled during the break. Restore location after changing position. Expect one trip, unknown time, a visible break on the offline and online maps, and no distance for the missing section. End another ride while location is still off.
3. Manually pause and change position. Confirm that moving does not restart the trip. Resume and check that the gap adds no distance. Check that moving, idle, paused, and unknown time sum to the total within display rounding.
4. Reopen after process death and separately after reboot. Confirm the previous ID and distance survive, no line crosses the interruption, and stopping twice creates only one saved trip. Repeat after revoking and restoring permission. Android force-stop requires explicitly reopening the app.
5. Repeat with data disabled and a 30-minute stop. Check the reminder and confirm that ignoring it leaves the ride active.
6. Record device, Android version, build, elapsed time, measured kilometres, reference kilometres and coverage gaps. On uninterrupted rides calculate 100 × absolute distance difference / reference distance. Investigate errors above 5%. A suggested route is not an independent measurement.

Run `python3 tests/trip_migration.py` for the SQLite schema check and `gradle testDebugUnitTest` for the deterministic JVM tests. Neither test measures real GPS accuracy or background behavior.
