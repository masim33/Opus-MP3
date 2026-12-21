"""Audio Suite - Windows desktop app: convert (Opus/AAC), shrink video (H.265), edit tags, rename."""
import os
import queue
import threading
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

import engine as E
import tags as T

ALL_EXT = T.AUDIO_EXT | E.VIDEO_EXT


def scan(paths):
    out = []
    for p in paths:
        if os.path.isdir(p):
            for root, _, files in os.walk(p):
                for f in sorted(files):
                    if os.path.splitext(f)[1].lower() in ALL_EXT:
                        out.append(os.path.join(root, f))
        elif os.path.splitext(p)[1].lower() in ALL_EXT:
            out.append(p)
    return out


class App(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title("Audio Suite")
        self.geometry("980x640")
        self.files = []
        self.q = queue.Queue()
        self.cancel_flag = False
        self.worker = None
        self._build()
        self.after(100, self._poll)

    # ---------------------------------------------------------------- layout
    def _build(self):
        top = ttk.Frame(self, padding=6)
        top.pack(fill="x")
        ttk.Button(top, text="Add files...", command=self.add_files).pack(side="left")
        ttk.Button(top, text="Add folder...", command=self.add_folder).pack(side="left", padx=4)
        ttk.Button(top, text="Remove selected", command=self.remove_sel).pack(side="left")
        ttk.Button(top, text="Clear", command=self.clear).pack(side="left", padx=4)
        if not (os.path.isfile(E.FFMPEG) or E.shutil.which("ffmpeg")):
            ttk.Label(top, text="ffmpeg not found!", foreground="red").pack(side="right")

        cols = ("name", "type", "kbps", "size", "status")
        self.tree = ttk.Treeview(self, columns=cols, show="headings", selectmode="extended")
        for c, w in zip(cols, (380, 80, 70, 90, 300)):
            self.tree.heading(c, text=c.capitalize())
            self.tree.column(c, width=w, anchor="w")
        self.tree.pack(fill="both", expand=True, padx=6)
        self.tree.bind("<<TreeviewSelect>>", self.on_select)

        self.nb = ttk.Notebook(self)
        self.nb.pack(fill="x", padx=6, pady=6)
        self._tab_convert()
        self._tab_video()
        self._tab_tags()

        bot = ttk.Frame(self, padding=(6, 0, 6, 6))
        bot.pack(fill="x")
        self.prog = ttk.Progressbar(bot, maximum=1.0)
        self.prog.pack(side="left", fill="x", expand=True)
        self.status = ttk.Label(bot, text="Ready", width=44, anchor="e")
        self.status.pack(side="left", padx=6)

    def _tab_convert(self):
        f = ttk.Frame(self.nb, padding=8)
        self.nb.add(f, text="Convert audio")
        self.fmt = tk.StringVar(value="opus")
        self.mode = tk.StringVar(value="same")
        self.content = tk.StringVar(value="music")
        self.outdir = tk.StringVar(value="")
        self.copy_aac = tk.BooleanVar(value=True)
        r = 0
        ttk.Label(f, text="Format:").grid(row=r, column=0, sticky="w")
        ttk.Radiobutton(f, text="Opus (smallest)", variable=self.fmt, value="opus").grid(row=r, column=1, sticky="w")
        ttk.Radiobutton(f, text="AAC / M4A (most compatible)", variable=self.fmt, value="aac").grid(row=r, column=2, sticky="w")
        r += 1
        ttk.Label(f, text="Mode:").grid(row=r, column=0, sticky="w")
        ttk.Radiobutton(f, text="Same quality (default)", variable=self.mode, value="same").grid(row=r, column=1, sticky="w")
        ttk.Radiobutton(f, text="Smallest", variable=self.mode, value="smallest").grid(row=r, column=2, sticky="w")
        r += 1
        ttk.Label(f, text="Content:").grid(row=r, column=0, sticky="w")
        ttk.Radiobutton(f, text="Music", variable=self.content, value="music").grid(row=r, column=1, sticky="w")
        ttk.Radiobutton(f, text="Speech / lectures", variable=self.content, value="speech").grid(row=r, column=2, sticky="w")
        r += 1
        ttk.Checkbutton(f, text="Video -> AAC: copy the audio track without re-encoding", variable=self.copy_aac).grid(row=r, column=1, columnspan=3, sticky="w")
        r += 1
        ttk.Label(f, text="Output folder:").grid(row=r, column=0, sticky="w")
        ttk.Entry(f, textvariable=self.outdir, width=60).grid(row=r, column=1, columnspan=2, sticky="we")
        ttk.Button(f, text="Browse...", command=self.pick_out).grid(row=r, column=3, padx=4)
        ttk.Label(f, text="(empty = 'converted' folder next to each file)", foreground="gray").grid(row=r + 1, column=1, columnspan=3, sticky="w")
        ttk.Button(f, text="Convert all", command=self.run_convert).grid(row=0, column=4, rowspan=2, padx=20, sticky="e")
        ttk.Button(f, text="Cancel", command=self.cancel).grid(row=2, column=4, padx=20, sticky="e")
        f.columnconfigure(3, weight=1)

    def _tab_video(self):
        f = ttk.Frame(self.nb, padding=8)
        self.nb.add(f, text="Shrink video (H.265)")
        self.crf = tk.IntVar(value=26)
        self.preset = tk.StringVar(value="medium")
        self.hw = tk.BooleanVar(value=False)
        ttk.Label(f, text="Quality (CRF, lower = better/larger):").grid(row=0, column=0, sticky="w")
        ttk.Spinbox(f, from_=18, to=32, textvariable=self.crf, width=5).grid(row=0, column=1, sticky="w")
        ttk.Label(f, text="Speed preset:").grid(row=1, column=0, sticky="w")
        ttk.Combobox(f, textvariable=self.preset, width=12, state="readonly",
                     values=["ultrafast", "veryfast", "faster", "fast", "medium", "slow"]).grid(row=1, column=1, sticky="w")
        ttk.Checkbutton(f, text="Use NVIDIA hardware encoder (faster, slightly larger files)", variable=self.hw).grid(row=2, column=0, columnspan=3, sticky="w")
        ttk.Label(f, text="Audio is copied unchanged. If a file shrinks by less than 10%, the original is kept.",
                  foreground="gray").grid(row=3, column=0, columnspan=4, sticky="w", pady=4)
        ttk.Button(f, text="Shrink videos", command=self.run_video).grid(row=0, column=4, padx=20)

    def _tab_tags(self):
        f = ttk.Frame(self.nb, padding=8)
        self.nb.add(f, text="Tags & rename")
        self.tv = {k: tk.StringVar() for k in T.FIELDS}
        self.tchk = {k: tk.BooleanVar(value=False) for k in T.FIELDS}
        self.cover_bytes = None
        self.clear_cover = False
        labels = {"title": "Title", "artist": "Artist", "album": "Album", "albumartist": "Album artist",
                  "year": "Year", "genre": "Genre", "track": "Track #"}
        for i, k in enumerate(T.FIELDS):
            rr, cc = i % 4, (i // 4) * 4
            ttk.Checkbutton(f, variable=self.tchk[k]).grid(row=rr, column=cc)
            ttk.Label(f, text=labels[k]).grid(row=rr, column=cc + 1, sticky="w")
            ttk.Entry(f, textvariable=self.tv[k], width=30).grid(row=rr, column=cc + 2, sticky="w", padx=4)
        ttk.Label(f, text="Tick a box to write that field. With several files selected, only ticked fields change.",
                  foreground="gray").grid(row=4, column=0, columnspan=8, sticky="w")
        self.cover_lbl = ttk.Label(f, text="Cover: (unchanged)")
        self.cover_lbl.grid(row=0, column=8, sticky="w", padx=10)
        ttk.Button(f, text="Choose cover...", command=self.pick_cover).grid(row=1, column=8, padx=10, sticky="w")
        ttk.Button(f, text="Remove cover", command=self.rm_cover).grid(row=2, column=8, padx=10, sticky="w")
        ttk.Button(f, text="Save tags to selected", command=self.save_tags).grid(row=3, column=8, padx=10, sticky="w")
        self.pattern = tk.StringVar(value="%artist% - %title%")
        ttk.Label(f, text="Rename pattern:").grid(row=5, column=0, columnspan=2, sticky="w", pady=(8, 0))
        ttk.Entry(f, textvariable=self.pattern, width=40).grid(row=5, column=2, columnspan=3, sticky="we", pady=(8, 0))
        ttk.Button(f, text="Preview & rename selected", command=self.rename_sel).grid(row=5, column=5, columnspan=3, sticky="w", padx=6, pady=(8, 0))
        ttk.Label(f, text="Placeholders: %artist% %title% %album% %albumartist% %year% %genre% %track%",
                  foreground="gray").grid(row=6, column=0, columnspan=8, sticky="w")

    # ---------------------------------------------------------------- list handling
    def add_files(self):
        ps = filedialog.askopenfilenames(title="Choose audio/video files")
        if ps:
            self._add(scan(ps))

    def add_folder(self):
        p = filedialog.askdirectory(title="Choose a folder")
        if p:
            self._add(scan([p]))

    def _add(self, paths):
        known = set(self.files)
        for p in paths:
            if p in known:
                continue
            self.files.append(p)
            try:
                i = E.probe(p)
                kb, sz = i["abitrate"], E.human(i["size"])
                typ = "video" if i["vcodec"] else (i["acodec"] or "?")
            except Exception:
                kb, sz, typ = "", "", "?"
            self.tree.insert("", "end", iid=p, values=(os.path.basename(p), typ, kb, sz, ""))

    def selected(self):
        sel = list(self.tree.selection())
        return sel if sel else list(self.files)

    def remove_sel(self):
        for p in self.tree.selection():
            self.tree.delete(p)
            self.files.remove(p)

    def clear(self):
        self.tree.delete(*self.tree.get_children())
        self.files.clear()

    def set_status(self, path, text):
        if self.tree.exists(path):
            self.tree.set(path, "status", text)

    def pick_out(self):
        p = filedialog.askdirectory()
        if p:
            self.outdir.set(p)

    # ---------------------------------------------------------------- background jobs
    def cancel(self):
        self.cancel_flag = True

    def _start(self, fn, paths):
        if self.worker and self.worker.is_alive():
            messagebox.showinfo("Busy", "A job is already running.")
            return
        if not paths:
            messagebox.showinfo("Nothing to do", "Add some files first.")
            return
        self.cancel_flag = False
        self.worker = threading.Thread(target=self._job, args=(fn, paths), daemon=True)
        self.worker.start()

    def _job(self, fn, paths):
        ok = fail = 0
        saved = 0
        for n, p in enumerate(paths, 1):
            if self.cancel_flag:
                break
            self.q.put(("status", p, "working..."))
            self.q.put(("overall", "%d / %d" % (n, len(paths)), 0.0))
            try:
                r = fn(p, lambda v, n=n: self.q.put(("overall", "%d / %d" % (n, len(paths)), v)))
                ok += 1
                saved += r["src_size"] - r["dst_size"] if r.get("dst") else 0
                msg = "%s -> %s" % (E.human(r["src_size"]), E.human(r["dst_size"]))
                if "dst_kbps" in r:
                    msg = "%s kbps -> %s kbps, %s" % (r["src_kbps"], r["dst_kbps"], msg)
                if r.get("note"):
                    msg += "  (%s)" % r["note"]
                self.q.put(("status", p, "done: " + msg))
            except Exception as e:
                fail += 1
                self.q.put(("status", p, "ERROR: %s" % e))
        self.q.put(("finish", "Finished: %d ok, %d failed, %s saved" % (ok, fail, E.human(max(0, saved))), 1.0))

    def _poll(self):
        try:
            while True:
                m = self.q.get_nowait()
                if m[0] == "status":
                    self.set_status(m[1], m[2])
                else:
                    self.status.config(text=m[1])
                    self.prog["value"] = m[2]
        except queue.Empty:
            pass
        self.after(100, self._poll)

    def _outdir_for(self, p):
        return self.outdir.get().strip() or os.path.join(os.path.dirname(p), "converted")

    def run_convert(self):
        fmt, mode, content, copy = self.fmt.get(), self.mode.get(), self.content.get(), self.copy_aac.get()
        def fn(p, cb):
            return E.convert_audio(p, self._outdir_for(p), fmt, mode, content, copy, cb, lambda: self.cancel_flag)
        self._start(fn, self.selected())

    def run_video(self):
        crf, preset, hw = self.crf.get(), self.preset.get(), self.hw.get()
        def fn(p, cb):
            return E.shrink_video(p, self._outdir_for(p), crf, preset, 0.10, hw, cb, lambda: self.cancel_flag)
        vids = [p for p in self.selected() if os.path.splitext(p)[1].lower() in E.VIDEO_EXT]
        self._start(fn, vids)

    # ---------------------------------------------------------------- tags
    def on_select(self, _=None):
        sel = self.tree.selection()
        for k in T.FIELDS:
            self.tchk[k].set(False)
        self.cover_bytes, self.clear_cover = None, False
        self.cover_lbl.config(text="Cover: (unchanged)")
        if len(sel) == 1 and T.can_tag(sel[0]):
            try:
                t = T.read_tags(sel[0])
            except Exception:
                return
            for k in T.FIELDS:
                self.tv[k].set(t[k])
            self.cover_lbl.config(text="Cover: present" if t["cover"] else "Cover: none")
        elif len(sel) > 1:
            for k in T.FIELDS:
                self.tv[k].set("")

    def pick_cover(self):
        p = filedialog.askopenfilename(filetypes=[("Images", "*.jpg *.jpeg *.png")])
        if p:
            with open(p, "rb") as fh:
                self.cover_bytes = fh.read()
            self.clear_cover = False
            self.cover_lbl.config(text="Cover: will set " + os.path.basename(p))

    def rm_cover(self):
        self.cover_bytes, self.clear_cover = None, True
        self.cover_lbl.config(text="Cover: will be removed")

    def save_tags(self):
        sel = [p for p in self.tree.selection() if T.can_tag(p)]
        if not sel:
            messagebox.showinfo("Select files", "Select one or more MP3 / M4A / FLAC / Opus files in the list.")
            return
        data = {k: self.tv[k].get().strip() for k in T.FIELDS if len(sel) == 1 or self.tchk[k].get()}
        if len(sel) == 1:
            data = {k: self.tv[k].get().strip() for k in T.FIELDS}
        ok = fail = 0
        for p in sel:
            try:
                T.write_tags(p, data, cover=self.cover_bytes, clear_cover=self.clear_cover)
                self.set_status(p, "tags saved")
                ok += 1
            except Exception as e:
                self.set_status(p, "TAG ERROR: %s" % e)
                fail += 1
        self.status.config(text="Tags: %d saved, %d failed" % (ok, fail))

    def rename_sel(self):
        sel = [p for p in self.tree.selection()] or list(self.files)
        plan = T.plan_renames(sel, self.pattern.get().strip() or "%artist% - %title%")
        changes = [x for x in plan if x[2] == "ok"]
        conflicts = [x for x in plan if x[2] == "conflict"]
        if not changes:
            messagebox.showinfo("Rename", "Nothing to rename" + (" (%d name conflicts)." % len(conflicts) if conflicts else "."))
            return
        lines = ["%s  ->  %s" % (os.path.basename(a), os.path.basename(b)) for a, b, _ in changes[:15]]
        if len(changes) > 15:
            lines.append("... and %d more" % (len(changes) - 15))
        if conflicts:
            lines.append("\nSkipped (name already exists): %d" % len(conflicts))
        if not messagebox.askyesno("Confirm rename", "\n".join(lines) + "\n\nRename %d files?" % len(changes)):
            return
        done = T.apply_renames(plan)
        for old, new in done:
            i = self.files.index(old)
            self.files[i] = new
            vals = self.tree.item(old, "values")
            pos = self.tree.index(old)
            self.tree.delete(old)
            self.tree.insert("", pos, iid=new, values=(os.path.basename(new),) + tuple(vals[1:4]) + ("renamed",))
        self.status.config(text="Renamed %d files" % len(done))


if __name__ == "__main__":
    App().mainloop()
