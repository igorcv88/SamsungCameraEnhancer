#!/usr/bin/env python3
"""Compare residual image motion in paired clips with a static textured background."""

import argparse
import json
import math
from pathlib import Path
import statistics
import subprocess
import tempfile


WIDTH = 480
CADENCE = 30


def estimate(video):
    normalize = f"fps={CADENCE},scale={WIDTH}:-2"
    with tempfile.TemporaryDirectory(prefix="sce-motion-") as work:
        def run(filter_chain):
            subprocess.run([
                "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-i", str(video.resolve()),
                "-map", "0:v:0", "-an", "-filter_threads", "1",
                "-vf", f"{normalize},{filter_chain}", "-f", "null", "-",
            ], cwd=work, check=True)

        run("vidstabdetect=result=motion.trf")
        run("vidstabtransform=input=motion.trf:debug=1:smoothing=0:optzoom=0")
        transforms = Path(work, "global_motions.trf").read_text().splitlines()

    translation = []
    rotation = []
    frame_pairs = 0
    for line in transforms:
        if not line or line.startswith("#"):
            continue
        _, x, y, angle, _, unavailable = line.split()
        frame_pairs += 1
        if unavailable == "0":
            translation.append(math.hypot(float(x), float(y)))
            rotation.append(abs(math.degrees(float(angle))))
    if len(translation) < 10:
        raise ValueError(f"{video}: poucos pares com movimento estimável ({len(translation)})")
    ordered = sorted(translation)
    return {
        "usable_pairs": len(translation),
        "reported_frames": frame_pairs,
        "median_translation_px": round(statistics.median(translation), 3),
        "p90_translation_px": round(ordered[math.ceil(0.9 * len(ordered)) - 1], 3),
        "median_rotation_deg": round(statistics.median(rotation), 4),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("control", type=Path)
    parser.add_argument("experiment", type=Path)
    args = parser.parse_args()
    try:
        results = {"analysis_width": WIDTH, "analysis_fps": CADENCE,
                   "control": estimate(args.control), "experiment": estimate(args.experiment)}
    except (OSError, subprocess.CalledProcessError, ValueError) as exc:
        parser.exit(1, f"{exc}\n")
    print(json.dumps(results, indent=2))


if __name__ == "__main__":
    main()
