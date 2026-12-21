"""Conversion engine: audio (Opus / AAC), video->audio extraction, H.265 video shrink.

No GUI code here so it can be tested headless.
"""
import json
import os
import shutil
import subprocess
import sys

import tags as T

VIDEO_EXT = {".mp4", ".mkv", ".webm", ".avi", ".mov", ".3gp", ".m4v", ".flv", ".wmv", ".ts"}
AUDIO_IN_EXT = {".mp3", ".m4a", ".aac", ".flac", ".wav", ".ogg", ".opus", ".wma", ".mka"}
NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def _find(name):
    exe = name + (".exe" if os.name == "nt" else "")
    bases = []
    if getattr(sys, "frozen", False):
        bases.append(getattr(sys, "_MEIPASS", ""))
        bases.append(os.path.dirname(sys.executable))
    bases.append(os.path.dirname(os.path.abspath(__file__)))
    for b in bases:
        p = os.path.join(b, exe)
        if b and os.path.isfile(p):
            return p
    return shutil.which(name) or exe


FFMPEG = _find("ffmpeg")
FFPROBE = _find("ffprobe")


def probe(path):
    """Return dict: acodec, abitrate (kbps, int or 0), vcodec, duration, size."""
    r = subprocess.run([FFPROBE, "-v", "error", "-print_format", "json", "-show_format",
                        "-show_streams", path], capture_output=True, text=True,
                       creationflags=NO_WINDOW)
    if r.returncode != 0:
        raise RuntimeError("Cannot read file: " + (r.stderr.strip() or path))
    j = json.loads(r.stdout)
    out = {"acodec": "", "abitrate": 0, "vcodec": "", "duration": 0.0,
           "size": os.path.getsize(path)}
    for s in j.get("streams", []):
        if s.get("codec_type") == "audio" and not out["acodec"]:
            out["acodec"] = s.get("codec_name", "")
            out["abitrate"] = int(float(s.get("bit_rate") or 0) / 1000)
        elif s.get("codec_type") == "video" and not out["vcodec"]:
            if s.get("disposition", {}).get("attached_pic"):
                continue                      # cover art, not real video
            out["vcodec"] = s.get("codec_name", "")
    fmt = j.get("format", {})
    out["duration"] = float(fmt.get("duration") or 0)
    if not out["abitrate"] and out["duration"]:
        out["abitrate"] = int(out["size"] * 8 / out["duration"] / 1000)
    return out


# ------------------------------------------------------------------ bitrate plan
def target_bitrate(src_kbps, fmt, mode, content):
    """Pick the target bitrate (kbps).

    fmt: 'opus' | 'aac'; mode: 'same' | 'smallest'; content: 'music' | 'speech'.
    Never goes above the source bitrate (re-encoding upward only wastes space).
    """
    src = src_kbps or 128
    if mode == "smallest":
        t = {("opus", "speech"): 32, ("opus", "music"): 64,
             ("aac", "speech"): 48, ("aac", "music"): 96}[(fmt, content)]
    else:  # same quality
        if src <= 96:
            t = 64
        elif src <= 128:
            t = 88
        elif src <= 192:
            t = 112
        elif src <= 256:
            t = 128
        else:
            t = 160
        if fmt == "aac":                    # AAC needs a little more than Opus
            t = int(round(t * 1.15 / 8.0) * 8)
    return max(16, min(t, src))


# ------------------------------------------------------------------ helpers
def _run(cmd, progress_cb=None, duration=0.0, cancel=None):
    full = [FFMPEG, "-hide_banner", "-nostdin", "-y", "-loglevel", "error",
            "-progress", "pipe:1"] + cmd
    p = subprocess.Popen(full, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                         creationflags=NO_WINDOW)
    for line in p.stdout:
        if cancel and cancel():
            p.kill()
            raise RuntimeError("Cancelled")
        if progress_cb and duration and line.startswith("out_time_ms="):
            try:
                sec = int(line.split("=")[1]) / 1_000_000
                progress_cb(min(1.0, sec / duration))
            except ValueError:
                pass
    err = p.stderr.read()
    if p.wait() != 0:
        raise RuntimeError("ffmpeg failed: " + err.strip()[-400:])


def _unique(path):
    if not os.path.exists(path):
        return path
    base, ext = os.path.splitext(path)
    i = 2
    while os.path.exists("%s (%d)%s" % (base, i, ext)):
        i += 1
    return "%s (%d)%s" % (base, i, ext)


def out_path(src, out_dir, ext, suffix=""):
    os.makedirs(out_dir, exist_ok=True)
    name = os.path.splitext(os.path.basename(src))[0] + suffix + ext
    return _unique(os.path.join(out_dir, name))


# ------------------------------------------------------------------ audio
def convert_audio(src, out_dir, fmt="opus", mode="same", content="music",
                  video_copy=True, progress_cb=None, cancel=None):
    """Convert any audio (or the audio track of a video) to Opus or AAC(M4A).

    Returns dict(dst, src_kbps, dst_kbps, src_size, dst_size, note).
    """
    info = probe(src)
    if not info["acodec"]:
        raise RuntimeError("No audio stream found")
    is_video = bool(info["vcodec"])
    ext = ".opus" if fmt == "opus" else ".m4a"
    dst = out_path(src, out_dir, ext)
    tmp = dst + ".part" + ext
    note = ""
    try:
        if is_video and fmt == "aac" and video_copy and info["acodec"] == "aac":
            # lossless extraction of the existing AAC track
            _run(["-i", src, "-map", "0:a:0", "-vn", "-c:a", "copy", "-map_metadata", "0", tmp],
                 progress_cb, info["duration"], cancel)
            kbps = info["abitrate"]
            note = "audio copied, no quality loss"
        else:
            kbps = target_bitrate(info["abitrate"], fmt, mode, content)
            if fmt == "opus":
                codec = ["-c:a", "libopus", "-b:a", "%dk" % kbps, "-vbr", "on",
                         "-application", "audio" if content == "music" else "voip"]
                if content == "speech":
                    codec += ["-ac", "1"] if kbps <= 32 else []
            else:
                codec = ["-c:a", "aac", "-b:a", "%dk" % kbps]
                if content == "speech" and kbps <= 48:
                    codec += ["-ac", "1"]
            _run(["-i", src, "-map", "0:a:0", "-vn", "-map_metadata", "0"] + codec + [tmp],
                 progress_cb, info["duration"], cancel)
        os.replace(tmp, dst)
    finally:
        if os.path.exists(tmp):
            os.remove(tmp)
    # carry cover art + tags, record the original bitrate for a later re-encode
    try:
        T.copy_tags(src, dst, extra={"originalbitrate": str(info["abitrate"]),
                                     "originalformat": os.path.splitext(src)[1].lstrip(".").lower()})
    except Exception as e:                       # tagging must never lose the converted file
        note = (note + "; " if note else "") + "tag copy failed: %s" % e
    return {"dst": dst, "src_kbps": info["abitrate"], "dst_kbps": kbps,
            "src_size": info["size"], "dst_size": os.path.getsize(dst), "note": note}


# ------------------------------------------------------------------ video
def shrink_video(src, out_dir, crf=26, preset="medium", min_saving=0.10,
                 hardware=False, progress_cb=None, cancel=None):
    """Re-encode video to H.265 with audio copied. Keeps nothing if saving < min_saving."""
    info = probe(src)
    if not info["vcodec"]:
        raise RuntimeError("No video stream found")
    if info["vcodec"] == "hevc":
        return {"dst": None, "src_size": info["size"], "dst_size": info["size"],
                "note": "already H.265 - skipped"}
    dst = out_path(src, out_dir, ".mp4", "_h265")
    tmp = dst + ".part.mp4"
    if hardware:
        vcodec = ["-c:v", "hevc_nvenc", "-preset", "p5", "-rc", "vbr", "-cq", str(crf)]
    else:
        vcodec = ["-c:v", "libx265", "-crf", str(crf), "-preset", preset]
    try:
        _run(["-i", src, "-map", "0:v:0", "-map", "0:a?", "-map_metadata", "0"] + vcodec +
             ["-tag:v", "hvc1", "-c:a", "copy", "-movflags", "+faststart", tmp],
             progress_cb, info["duration"], cancel)
        new = os.path.getsize(tmp)
        saving = 1 - new / info["size"]
        if saving < min_saving:
            os.remove(tmp)
            return {"dst": None, "src_size": info["size"], "dst_size": new,
                    "note": "only %.0f%% smaller - original kept" % (saving * 100)}
        os.replace(tmp, dst)
    finally:
        if os.path.exists(tmp):
            os.remove(tmp)
    return {"dst": dst, "src_size": info["size"], "dst_size": new,
            "note": "%.0f%% smaller" % (saving * 100)}


def human(n):
    for u in ("B", "KB", "MB", "GB"):
        if n < 1024 or u == "GB":
            return ("%d %s" % (n, u)) if u == "B" else ("%.1f %s" % (n, u))
        n /= 1024.0
