# Design notes

## Goal
Automatic scoring of an NSRA/NRA 25yd 10-bull card, from the live feed of an SVBONY SC002
Wi-Fi eyepiece camera on a spotting scope, on Android.

## Camera (verified with a PCAPdroid capture and VLC)
- Camera is `192.168.0.1`; the phone joins its Wi-Fi access point (no internet on that network).
- Video: `rtsp://192.168.0.1:554/liveRTSP/av4` (`av2` is identical). H.264, 1920x1088, 30 fps, no authentication.
- Works without the SVBONY app running.
- The app must bind to the camera network explicitly (`ConnectivityManager.bindProcessToNetwork`),
  otherwise Android may route traffic over mobile data.

## Scoring rules (confirmed against a hand-scored card)
- Black disc 52 mm across. Ring boundaries at 0.25, 0.39, 0.52, 0.67, 0.80 and 1.00 of the disc radius
  (6.5, 10.1, 13.5, 17.4, 20.8, 26.0 mm). Zones score 10, 9, 8, 7, 6, 5. Outside the disc scores 0.
- Score is set by the outer edge of the hole: a hole touching a ring line scores the lower value.
- Hole diameter 5.6 mm (.22).
- Shots within 1 mm of a line are flagged as close calls for the shooter to check.
- First video: 10 shots, hand-scored 8 10 10 8 8 9 6 8 9 9 = 85. The unit tests encode this.

## Calibration principle
Everything is relative to the measured disc. Calibration finds each bull's centre and disc radius in pixels;
millimetres, ring positions, hole size and every detector threshold are derived from that, so zoom and
scope distance can change between sessions. Each bull is calibrated separately (scope is not square-on).

## Shot detection (prototype results)
- Align each sampled frame (2 fps) to a clean baseline using the ten bull centres.
- A new dark blob inside a bull that persists about 3 s is a shot.
- On the first video: 10 of 10 shots found with no shot times supplied, no false positives.
  About 14% of sampled frames were skipped for poor alignment (never hid a shot).

## Stages
1. Skeleton, scoring core, CI (this commit)
2. Video-file frame source, bull calibration, baseline capture
3. Shot detection and scoring port (OpenCV for Android), checked against shoot1.mp4
4. Live RTSP (Media3) bound to the camera network
5. Session history, tap-to-correct, export

## Open items
- Test on more footage: different zoom, shadow, hand in view, glare.
- Confirm ring fractions against the printed card specification.
