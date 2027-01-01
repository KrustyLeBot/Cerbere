'use strict';

// What happened on the cameras, for the admin: who watched, talked, moved a
// camera or switched something, and the health alerts. Codes only: the app
// writes the sentences. Admin commands are in it too, motion detections are
// not (they are the clips).
//
// An entry: { id, time, camera, user, guest, action, value?, seconds?, open? }
//   user null: the bridge itself (health alerts)
//   open: still going on (a live view, a talk); seconds: how long it lasted
//
// The last MAX entries are kept, in journal.json next to the alarm profiles
// when that folder is mounted, else in memory only.

const fs = require('fs');
const log = require('./log');

const MAX = 1000;
const SAVE_MS = 2000;
// Arrow presses this close together are one "moved the camera".
const MOVE_MERGE_MS = 60000;

class Journal {
  constructor({ file = null, now = () => Date.now(), max = MAX } = {}) {
    this.file = file;
    this.now = now;
    this.max = max;
    this.entries = []; // oldest first
    this.nextId = 1;
    this.timer = null;
    this.load();
  }

  load() {
    if (!this.file) return;
    try {
      const data = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      if (data.version !== 1 || !Array.isArray(data.entries)) return;
      this.entries = data.entries.slice(-this.max);
      for (const e of this.entries) {
        delete e.open; // cut by the restart: its end is unknown
        this.nextId = Math.max(this.nextId, e.id + 1);
      }
    } catch (err) {
      if (err.code !== 'ENOENT') log.warn('journal', `cannot read ${this.file}: ${err.message}`);
    }
  }

  // Writes are grouped: a busy minute is one write.
  changed() {
    if (!this.file || this.timer) return;
    this.timer = setTimeout(() => this.flush(), SAVE_MS);
    this.timer.unref();
  }

  flush() {
    clearTimeout(this.timer);
    this.timer = null;
    if (!this.file) return;
    const tmp = `${this.file}.tmp`;
    try {
      fs.writeFileSync(tmp, JSON.stringify({ version: 1, entries: this.entries }));
      fs.renameSync(tmp, this.file);
    } catch (err) {
      if (!this.warned) log.warn('journal', `cannot write ${this.file} (${err.message}): kept in memory only`);
      this.warned = true;
    }
  }

  // `who`: { name, guest }, or null for the bridge itself.
  add(camera, who, action, fields = {}) {
    const entry = { id: this.nextId, time: this.now(), camera, user: who ? who.name : null, guest: Boolean(who && who.guest), action, ...fields };
    this.nextId += 1;
    this.entries.push(entry);
    if (this.entries.length > this.max) this.entries.shift();
    this.changed();
    return entry;
  }

  // Something that lasts. Returns the function to call when it ends.
  begin(camera, who, action) {
    const entry = this.add(camera, who, action, { open: true });
    return () => {
      if (!entry.open) return;
      delete entry.open;
      entry.seconds = Math.round((this.now() - entry.time) / 1000);
      this.changed();
    };
  }

  moved(camera, who) {
    for (let i = this.entries.length - 1; i >= 0; i -= 1) {
      const e = this.entries[i];
      if (this.now() - (e.last || e.time) > MOVE_MERGE_MS) break;
      if (e.action === 'move' && e.camera === camera && e.user === who.name) {
        e.last = this.now();
        this.changed();
        return;
      }
    }
    this.add(camera, who, 'move');
  }

  // Newest first. Next page: pass the smallest id as `before`.
  list({ limit = 200, before = Infinity } = {}) {
    const out = [];
    for (let i = this.entries.length - 1; i >= 0 && out.length < limit; i -= 1) {
      if (this.entries[i].id >= before) continue;
      const { last, ...shown } = this.entries[i];
      out.push(shown);
    }
    return out;
  }
}

module.exports = { Journal };
