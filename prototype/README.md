# Prototype (Python + OpenCV)

Reference implementation used to prove the approach on `shoot1.mp4` before porting to Kotlin.
Not part of the app build.

```
pip install opencv-python-headless numpy
python bulls.py frame.png          # detect the 10 bulls in one frame
python scan.py                     # scan shoot1.mp4 (in this folder) with no shot times given
python shots_with_times.py         # before/after comparison at known shot times
```

Pixel constants in these scripts (Hough radius range, blob size limits, alignment tolerance) are tuned
to the first video only. The Kotlin port derives them from the calibrated disc radius instead.
`shoot1.mp4` is not in the repo; it is a release asset (v1).
