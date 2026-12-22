"""Regenerate original Blick cues with Python, numpy and soundfile."""
from pathlib import Path
import json
import numpy as np
import soundfile as sf

root = Path(__file__).resolve().parents[1]
assets = root / "src/main/resources/assets/blick"
sounds = assets / "sounds"
sounds.mkdir(parents=True, exist_ok=True)
rate = 44100
# MIDI pitch, onset in ms, tail length in ms, initial pitch glide in semitones.
patterns = {
    "retreat": ("reed", [(80, 0, 183, 2), (73, 116, 250, 1)]),
    "push": ("wood", [(65, 0, 180, 1), (72, 86, 255, 1)]),
    "on_way": ("glass", [(69, 0, 220, 0), (73, 82, 210, 0), (76, 165, 302, 0)]),
    "attack": ("reed", [(61, 0, 128, 4), (61, 86, 120, 3), (68, 162, 215, 3)]),
    "assist": ("glass", [(74, 0, 200, -2), (81, 106, 230, -1), (74, 218, 235, 0)]),
    "need_vision": ("air", [(81, 0, 315, -4), (85, 147, 290, -2)]),
    "missing": ("wood", [(76, 0, 210, 1), (82, 145, 260, -5)]),
    "enemy_vision": ("air", [(84, 0, 220, 4), (77, 107, 235, 3), (84, 214, 180, 0)]),
    "mark": ("glass", [(78, 0, 310, 0)]),
    "caution": ("reed", [(70, 0, 225, -1), (70, 185, 230, -1)]),
    "hold": ("wood", [(62, 0, 225, 0), (55, 161, 290, 0)]),
    "bait": ("air", [(69, 0, 216, -5), (76, 115, 190, -5), (73, 219, 215, 1)]),
    "clear": ("glass", [(81, 0, 210, 0), (76, 79, 188, 0), (88, 158, 330, 0)]),
    "hurt": ("pulse", [(55, 0, 215, 5), (50, 131, 236, 4)]),
    "critical": ("pulse", [(59, 0, 178, 6), (59, 122, 166, 6), (52, 251, 312, 4)]),
    "reply": ("wood", [(74, 0, 119, 0), (81, 76, 193, 0)]),
}
partials = {
    "reed": [(1, 1), (2, .39), (3, .21), (4, .08)],
    "wood": [(1, 1), (2.71, .27), (4.08, .1)],
    "glass": [(1, 1), (2.003, .29), (3.01, .07), (5.37, .07)],
    "air": [(1, 1), (1.008, .45), (3, .09)],
    "pulse": [(1, .8), (2, .65), (3, .21), (5, .15)],
}
index, clips = {}, []
for key, (voice, notes) in patterns.items():
    samples = np.zeros(int((max(n[1]+n[2] for n in notes)+30)*rate/1000))
    for pitch, at, length, glide in notes:
        t = np.arange(int(length*rate/1000))/rate
        freq = 440 * 2**((pitch-69 + glide*np.exp(-t/.043))/12)
        phase = (2*np.pi/rate)*np.cumsum(freq)
        wave = sum(amp*np.sin(f*phase)*np.exp(-t*f*1100/length) for f, amp in partials[voice])
        env = (1-np.exp(-t/.004)) * np.cos(.5*np.pi*t*1000/length)**2
        start = int(at*rate/1000)
        samples[start:start+len(t)] += env*wave
    samples *= .64/np.max(abs(samples))
    path = sounds/(key+".ogg")
    sf.write(path, samples, rate, format="OGG", subtype="VORBIS")
    decoded, sr = sf.read(path)
    assert sr == rate and .35 < np.max(abs(decoded)) < .95 and np.isfinite(decoded).all()
    clips.extend((decoded, np.zeros(int(.32*rate))))
    index[key] = {"subtitle": "subtitles.blick."+key, "sounds": ["blick:"+key]}
(assets/"sounds.json").write_text(json.dumps(index, indent=2)+"\n", encoding="utf-8")
out = root/"build/distributions"
out.mkdir(exist_ok=True, parents=True)
sf.write(out/"Blick-0.10.0-cues.wav", np.concatenate(clips), rate)
print("Verified",len(patterns),"mono Vorbis cues at",rate,"Hz")
