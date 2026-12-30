'use strict';

// The last picture seen on each camera's own feed, for the camera lists: a
// live-only camera has no detection photo at all, and one whose last detection
// is days old would show a scene from days ago.
//
// No camera is ever woken for this. A picture is taken only while a camera is
// up for another reason: a live view (shortly after it starts, every few
// seconds, and when it closes), the health check, a PIR or privacy switch.
//
// One JPEG per camera, <dir>/<camera>.jpg, its mtime being when it was taken.
// Without a writable folder it lives in memory until the next restart.

const fs = require('fs');
const path = require('path');
const log = require('./log');

const wait = (ms) => new Promise((resolve) => { setTimeout(resolve, ms).unref(); });

class Previews {
  // `skip(camera)`: true while its picture would be black (privacy mode).
  constructor({ neolink = null, dir = null, skip = () => false, settleMs = 2000, everyMs = 10000 }) {
    this.neolink = neolink;
    this.dir = dir;
    this.skip = skip;
    this.settleMs = settleMs; // exposure and white balance settle after a wake-up
    this.everyMs = everyMs;
    this.shots = new Map(); // camera -> { time, jpeg }
    this.running = new Map(); // camera -> the capture in flight, shared by concurrent callers
    this.failing = new Map(); // camera -> last error logged, so that a repeated one is logged once
    this.load();
  }

  load() {
    if (!this.dir) return;
    try {
      fs.mkdirSync(this.dir, { recursive: true });
      for (const name of fs.readdirSync(this.dir)) {
        if (!name.endsWith('.jpg')) continue;
        const file = path.join(this.dir, name);
        this.shots.set(decodeURIComponent(name.slice(0, -4)), { time: Math.round(fs.statSync(file).mtimeMs), jpeg: fs.readFileSync(file) });
      }
    } catch (err) {
      log.warn('preview', `cannot use ${this.dir} (${err.message}): pictures may be lost at the next restart`);
    }
  }

  get(camera) {
    return this.shots.get(camera) || null;
  }

  // Never rejects: a missing picture must not disturb what woke the camera.
  capture(camera) {
    if (!this.neolink || this.skip(camera)) return Promise.resolve();
    if (!this.running.has(camera)) {
      this.running.set(camera, this.take(camera).finally(() => this.running.delete(camera)));
    }
    return this.running.get(camera);
  }

  async take(camera) {
    try {
      const shot = await this.neolink.snapshot(camera);
      if (this.skip(camera)) return; // went dark meanwhile
      this.shots.set(camera, shot);
      this.failing.delete(camera);
      this.save(camera, shot);
    } catch (err) {
      if (this.failing.get(camera) !== err.message) log.warn('preview', `${camera}: no picture (${err.message})`);
      this.failing.set(camera, err.message);
    }
  }

  save(camera, { time, jpeg }) {
    if (!this.dir) return;
    const file = path.join(this.dir, `${encodeURIComponent(camera)}.jpg`);
    try {
      fs.writeFileSync(`${file}.tmp`, jpeg);
      fs.utimesSync(`${file}.tmp`, time / 1000, time / 1000);
      fs.renameSync(`${file}.tmp`, file);
    } catch (err) {
      if (!this.saveWarned) log.warn('preview', `cannot write ${file} (${err.message}): pictures kept in memory only`);
      this.saveWarned = true;
    }
  }

  // The camera was just woken for a command: resolves once the picture is taken.
  async onAwake(camera) {
    await wait(this.settleMs);
    await this.capture(camera);
  }

  // A live view whose picture just appeared; call the returned function when it closes.
  watch(camera) {
    const first = setTimeout(() => this.capture(camera), this.settleMs);
    const every = setInterval(() => this.capture(camera), this.everyMs);
    return () => {
      clearTimeout(first);
      clearInterval(every);
      this.capture(camera); // neolink keeps the camera up a few seconds after its last viewer
    };
  }
}

module.exports = { Previews };
