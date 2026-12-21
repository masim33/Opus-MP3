"""Tag reading/writing and renaming for MP3, M4A/MP4, FLAC and Opus (via Mutagen).

All writes are safe: the file is copied to a temporary file, edited there, and only
swapped over the original (os.replace) when the edit succeeded.
"""
import base64
import os
import re
import shutil
import tempfile

from mutagen import File as MFile
from mutagen.flac import FLAC, Picture
from mutagen.id3 import (APIC, ID3, ID3NoHeaderError, TALB, TCON, TDRC, TIT2,
                         TPE1, TPE2, TRCK, TXXX)
from mutagen.mp3 import MP3
from mutagen.mp4 import MP4, MP4Cover, MP4FreeForm
from mutagen.oggopus import OggOpus

FIELDS = ["title", "artist", "album", "albumartist", "year", "genre", "track"]
CUSTOM = ["originalbitrate", "originalformat"]
AUDIO_EXT = {".mp3", ".m4a", ".mp4", ".aac", ".flac", ".opus", ".ogg", ".wav",
             ".wma", ".mka", ".webm"}
TAGGABLE_EXT = {".mp3", ".m4a", ".mp4", ".flac", ".opus"}


def kind_of(path):
    ext = os.path.splitext(path)[1].lower()
    if ext == ".mp3":
        return "mp3"
    if ext in (".m4a", ".mp4"):
        return "mp4"
    if ext == ".flac":
        return "flac"
    if ext == ".opus":
        return "opus"
    return None


def can_tag(path):
    return kind_of(path) is not None


# --------------------------------------------------------------------- reading
def _empty():
    d = {f: "" for f in FIELDS + CUSTOM}
    d["cover"] = None  # bytes
    return d


def read_tags(path):
    k = kind_of(path)
    d = _empty()
    if k is None:
        return d
    if k == "mp3":
        try:
            t = ID3(path)
        except ID3NoHeaderError:
            return d
        def g(key):
            fr = t.get(key)
            return str(fr.text[0]) if fr is not None and fr.text else ""
        d.update(title=g("TIT2"), artist=g("TPE1"), album=g("TALB"),
                 albumartist=g("TPE2"), year=g("TDRC"), genre=g("TCON"),
                 track=g("TRCK"))
        for fr in t.getall("TXXX"):
            if fr.desc.lower() in CUSTOM and fr.text:
                d[fr.desc.lower()] = str(fr.text[0])
        pics = t.getall("APIC")
        if pics:
            d["cover"] = pics[0].data
    elif k == "mp4":
        t = MP4(path).tags or {}
        def g(key):
            v = t.get(key)
            return str(v[0]) if v else ""
        d.update(title=g("\xa9nam"), artist=g("\xa9ART"), album=g("\xa9alb"),
                 albumartist=g("aART"), year=g("\xa9day"), genre=g("\xa9gen"))
        trk = t.get("trkn")
        if trk:
            d["track"] = str(trk[0][0]) if trk[0][0] else ""
        for c in CUSTOM:
            v = t.get("----:com.apple.iTunes:" + c.upper())
            if v:
                d[c] = bytes(v[0]).decode("utf-8", "ignore")
        if t.get("covr"):
            d["cover"] = bytes(t["covr"][0])
    else:  # flac / opus – Vorbis comments
        f = FLAC(path) if k == "flac" else OggOpus(path)
        def g(key):
            v = f.get(key)
            return v[0] if v else ""
        d.update(title=g("title"), artist=g("artist"), album=g("album"),
                 albumartist=g("albumartist"), year=g("date"), genre=g("genre"),
                 track=g("tracknumber"))
        for c in CUSTOM:
            d[c] = g(c)
        if k == "flac" and f.pictures:
            d["cover"] = f.pictures[0].data
        elif k == "opus":
            for b64 in f.get("metadata_block_picture", []):
                try:
                    d["cover"] = Picture(base64.b64decode(b64)).data
                    break
                except Exception:
                    pass
    return d


# --------------------------------------------------------------------- writing
def _mime(data):
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    return "image/jpeg"


def _apply(path, k, tags, cover, clear_cover):
    """Edit `path` in place. `tags` = dict of field -> str; only keys present are written."""
    if k == "mp3":
        try:
            t = ID3(path)
        except ID3NoHeaderError:
            t = ID3()
        m = {"title": TIT2, "artist": TPE1, "album": TALB, "albumartist": TPE2,
             "year": TDRC, "genre": TCON, "track": TRCK}
        for f, cls in m.items():
            if f in tags:
                t.delall(cls.__name__)
                if tags[f]:
                    t.add(cls(encoding=3, text=tags[f]))
        for c in CUSTOM:
            if c in tags:
                for fr in list(t.getall("TXXX")):
                    if fr.desc.lower() == c:
                        t.delall("TXXX:" + fr.desc)
                if tags[c]:
                    t.add(TXXX(encoding=3, desc=c, text=tags[c]))
        if clear_cover:
            t.delall("APIC")
        if cover:
            t.delall("APIC")
            t.add(APIC(encoding=3, mime=_mime(cover), type=3, desc="Cover", data=cover))
        t.save(path, v2_version=3)
    elif k == "mp4":
        f = MP4(path)
        if f.tags is None:
            f.add_tags()
        t = f.tags
        m = {"title": "\xa9nam", "artist": "\xa9ART", "album": "\xa9alb",
             "albumartist": "aART", "year": "\xa9day", "genre": "\xa9gen"}
        for fld, key in m.items():
            if fld in tags:
                if tags[fld]:
                    t[key] = [tags[fld]]
                elif key in t:
                    del t[key]
        if "track" in tags:
            if tags["track"]:
                try:
                    t["trkn"] = [(int(str(tags["track"]).split("/")[0]), 0)]
                except ValueError:
                    pass
            elif "trkn" in t:
                del t["trkn"]
        for c in CUSTOM:
            if c in tags:
                key = "----:com.apple.iTunes:" + c.upper()
                if tags[c]:
                    t[key] = [MP4FreeForm(tags[c].encode("utf-8"))]
                elif key in t:
                    del t[key]
        if clear_cover and "covr" in t:
            del t["covr"]
        if cover:
            fmt = MP4Cover.FORMAT_PNG if _mime(cover) == "image/png" else MP4Cover.FORMAT_JPEG
            t["covr"] = [MP4Cover(cover, imageformat=fmt)]
        f.save()
    else:  # flac / opus
        f = FLAC(path) if k == "flac" else OggOpus(path)
        m = {"title": "title", "artist": "artist", "album": "album",
             "albumartist": "albumartist", "year": "date", "genre": "genre",
             "track": "tracknumber"}
        for fld, key in m.items():
            if fld in tags:
                if tags[fld]:
                    f[key] = [tags[fld]]
                elif key in f:
                    del f[key]
        for c in CUSTOM:
            if c in tags:
                if tags[c]:
                    f[c] = [tags[c]]
                elif c in f:
                    del f[c]
        if k == "flac":
            if clear_cover or cover:
                f.clear_pictures()
            if cover:
                p = Picture()
                p.type, p.mime, p.data = 3, _mime(cover), cover
                f.add_picture(p)
        else:
            if clear_cover or cover:
                if "metadata_block_picture" in f:
                    del f["metadata_block_picture"]
            if cover:
                p = Picture()
                p.type, p.mime, p.data = 3, _mime(cover), cover
                f["metadata_block_picture"] = [base64.b64encode(p.write()).decode("ascii")]
        f.save()


def write_tags(path, tags, cover=None, clear_cover=False):
    """Safely write tags. Returns None on success; raises on failure (original untouched)."""
    k = kind_of(path)
    if k is None:
        raise ValueError("Tag editing is not supported for this file type.")
    folder = os.path.dirname(os.path.abspath(path))
    fd, tmp = tempfile.mkstemp(suffix=os.path.splitext(path)[1], dir=folder)
    os.close(fd)
    try:
        shutil.copy2(path, tmp)
        _apply(tmp, k, tags, cover, clear_cover)
        os.replace(tmp, path)
    except Exception:
        if os.path.exists(tmp):
            os.remove(tmp)
        raise


def copy_tags(src, dst, extra=None):
    """Copy tags + cover from src file to dst (already converted). `extra` adds custom fields."""
    tags = {}
    cover = None
    if kind_of(src):
        s = read_tags(src)
        tags = {f: s[f] for f in FIELDS}
        cover = s["cover"]
    if extra:
        tags.update(extra)
    if kind_of(dst) and (tags or cover):
        write_tags(dst, tags, cover=cover)


# --------------------------------------------------------------------- renaming
_BAD = re.compile(r'[<>:"/\\|?*\x00-\x1f]')


def clean_name(s):
    s = _BAD.sub("_", s).strip().rstrip(".")
    return re.sub(r"\s+", " ", s)


def _track_num(t):
    m = re.match(r"\s*(\d+)", t or "")
    return m.group(1).zfill(2) if m else ""


def render_pattern(pattern, tags, fallback):
    """Pattern placeholders: %artist% %title% %album% %albumartist% %year% %genre% %track%"""
    vals = dict(tags)
    vals["track"] = _track_num(tags.get("track", ""))
    out = pattern
    for key in FIELDS:
        out = out.replace("%" + key + "%", vals.get(key, "") or "")
    out = re.sub(r"\s*[-_]\s*[-_]\s*", " - ", out)     # collapse separators left by empty fields
    out = out.strip(" -_.")
    out = clean_name(out)
    return out or fallback


def plan_renames(paths, pattern):
    """Return list of (old_path, new_path, status). status: 'ok', 'same', 'conflict'."""
    plan, used = [], set()
    for p in paths:
        base, ext = os.path.splitext(os.path.basename(p))
        t = read_tags(p) if can_tag(p) else _empty()
        new = render_pattern(pattern, t, base) + ext
        np_ = os.path.join(os.path.dirname(p), new)
        key = os.path.normcase(np_)
        if os.path.normcase(p) == key:
            status = "same"
        elif os.path.exists(np_) or key in used:
            status = "conflict"
        else:
            status = "ok"
        used.add(key)
        plan.append((p, np_, status))
    return plan


def apply_renames(plan):
    """Apply 'ok' entries. Returns list of (old, new)."""
    done = []
    for old, new, status in plan:
        if status == "ok":
            os.rename(old, new)
            done.append((old, new))
    return done
