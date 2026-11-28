#!/usr/bin/env node
// Adds a soundtrack (OST) file to the shared EXea pack so a model's <id>_ost.json can play it.
//
//   node exea_ost.mjs <model_id> <track_name> <audio file (mp3/wav/flac/ogg)> [--quality 4] [--pack <dir>]
//
// It converts the audio with ffmpeg to Ogg Vorbis (what Minecraft plays) at
//   <pack>/assets/exea/sounds/ost/<model_id>/<track_name>.ogg
// and adds the sound event  exea:ost.<model_id>.<track_name>  (streamed) to <pack>/assets/exea/sounds.json.
// sounds.json is read from disk and merged: other entries stay as they are.
// <pack> defaults to EXeaEntityCore/pack (bundled into the jar). The plugin reads the track length
// from the .ogg, so <id>_ost.json does not need a "length".
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const args = process.argv.slice(2);
const opt = (name, def) => {
    const i = args.indexOf(name);
    if (i < 0) return def;
    const v = args[i + 1];
    args.splice(i, 2);
    return v;
};
const quality = opt('--quality', '4');
const packDir = path.resolve(opt('--pack', path.join(__dirname, '..', '..', 'pack')));
const [modelId, track, input] = args;
const NAME = /^[a-z0-9_]+$/;
if (!modelId || !track || !input) {
    console.log('Usage: node exea_ost.mjs <model_id> <track_name> <audio file> [--quality 0-10] [--pack <dir>]');
    process.exit(1);
}
if (!NAME.test(modelId) || !NAME.test(track)) {
    console.error('model_id and track_name may only use a-z, 0-9 and _ (Minecraft resource names).');
    process.exit(1);
}
if (!fs.existsSync(input)) {
    console.error(`No such file: ${input}`);
    process.exit(1);
}

const outDir = path.join(packDir, 'assets', 'exea', 'sounds', 'ost', modelId);
fs.mkdirSync(outDir, { recursive: true });
const out = path.join(outDir, `${track}.ogg`);
// Stereo 44.1 kHz Vorbis. -map_metadata -1 drops tags and cover art (cover art breaks Minecraft's decoder).
execFileSync('ffmpeg', ['-y', '-hide_banner', '-loglevel', 'error', '-i', input, '-map', '0:a:0', '-map_metadata', '-1',
    '-vn', '-ac', '2', '-ar', '44100', '-c:a', 'libvorbis', '-q:a', quality, out], { stdio: 'inherit' });
let seconds = NaN;
try {
    seconds = parseFloat(execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', out]).toString());
} catch { /* ffprobe is optional */ }

const soundsPath = path.join(packDir, 'assets', 'exea', 'sounds.json');
const sounds = fs.existsSync(soundsPath) ? JSON.parse(fs.readFileSync(soundsPath, 'utf8')) : {};
const event = `ost.${modelId}.${track}`;
sounds[event] = { sounds: [{ name: `exea:ost/${modelId}/${track}`, stream: true }] };
fs.writeFileSync(soundsPath, JSON.stringify(sounds, null, 2) + '\n');

const kib = Math.round(fs.statSync(out).size / 1024);
console.log(`[OK] ${path.relative(process.cwd(), out)} (${kib} KiB${Number.isFinite(seconds) ? `, ${seconds.toFixed(2)} s` : ''})`);
console.log(`[OK] sound event exea:${event} in ${path.relative(process.cwd(), soundsPath)}`);
console.log(`Use "sound": "exea:${event}" in models/${modelId}_ost.json, then build the jar (or /exea reload for a data-folder pack).`);
