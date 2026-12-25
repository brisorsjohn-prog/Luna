"""Builds the v1.7 feature test project: every new shape, effect, camera move and narration anchor.

The narration timings are synthetic (a rough speaking rate), written into each scene's "sync" block
exactly like the app's own sync output, so every anchor resolves against a timed narration.
Replace the "words" arrays with real timings from the app's sync to test against a real voiceover.
"""
import json, re, sys

OUT = sys.argv[1]

SCENES = [
    {
        "name": "Shapes",
        "kicker": "New shapes",
        "narration": "Welcome to the launch. Hearts, hexagons and speech bubbles now draw natively.",
        "keywords": ["hearts", "hexagons", "bubbles"],
        "transition": "fade",
        "draw": [
            {"type": "ngon", "id": "hex", "sides": 6, "x": 0.25, "y": 0.36, "r": 0.13,
             "fill": "#2f7cf6", "stroke": "#f6c453", "strokeWidth": 0.005, "glow": 0.5,
             "timing": {"start": "word:welcome", "end": "end", "enter": "pop"},
             "tracks": [{"prop": "rotation", "keys": [{"t": 0, "v": 0.0}, {"t": "end", "v": 1.0472, "ease": "easeInOutCubic"}]}]},
            {"type": "triangle", "x": 0.75, "y": 0.36, "r": 0.13, "fill": "#ff7d6b",
             "timing": {"start": "word:launch", "end": "end", "enter": "pop"}},
            {"type": "heart", "x": 0.25, "y": 0.72, "r": 0.13, "fill": "#ff5c8a", "glow": 0.6,
             "timing": {"start": "word:hearts", "end": "end", "enter": "pop"},
             "effects": [{"kind": "pulse", "start": "word:hearts", "end": "word:natively", "amount": 0.08, "freq": 1.1}]},
            {"type": "ring", "x": 0.75, "y": 0.72, "r": 0.12, "inner": 0.62, "stroke": "#7fb2ff", "strokeWidth": 0.006,
             "timing": {"start": "sentence:1", "end": "end", "enter": "fade"}},
            {"type": "bubble", "x": 0.5, "y": 0.52, "width": 0.46, "height": 0.15, "radius": 0.3,
             "tailX": -0.16, "tail": 0.32, "tailWidth": 0.07, "fill": "#fdfdfd", "stroke": "#14161f", "strokeWidth": 0.004,
             "timing": {"start": "word:speech", "end": "end", "enter": "pop"}},
            {"type": "text", "text": "Hello!", "x": 0.5, "y": 0.5, "size": 0.05, "color": "#14161f",
             "align": "center", "weight": 800, "timing": {"start": "word:speech", "end": "end", "enter": "fade"}},
        ],
    },
    {
        "name": "Effects",
        "kicker": "Effects",
        "narration": "Titles type out word by word. Numbers count up to the final total. Impact moments shake the scene.",
        "keywords": ["titles", "impact"],
        "transition": "slide",
        "draw": [
            {"type": "text", "text": "Titles type out word by word", "x": 0.5, "y": 0.26, "size": 0.052,
             "color": "#f6c453", "align": "center", "weight": 800,
             "timing": {"start": 0, "end": "end", "enter": "fade"},
             "effects": [{"kind": "typewriter", "start": "word:titles", "end": "word:word#2", "mode": "word", "ease": "linear"}]},
            {"type": "text", "text": "0", "x": 0.5, "y": 0.5, "size": 0.13, "color": "#c8f26b", "align": "center", "weight": 800,
             "timing": {"start": 0, "end": "end", "enter": "fade"},
             "effects": [{"kind": "countUp", "start": "word:numbers", "end": "word:total", "from": 0, "to": 1280,
                          "decimals": 0, "prefix": "$", "suffix": "k", "ease": "easeOutExpo"}]},
            {"type": "rect", "x": 0.3, "y": 0.8, "width": 0.4, "height": 0.1, "radius": 0.02, "fill": "#ffb35c",
             "timing": {"start": 0, "end": "end", "enter": "fade"},
             "effects": [{"kind": "shake", "start": "word:impact", "end": "word:scene", "amount": 0.012, "freq": 20}]},
            {"type": "circle", "x": 0.5, "y": 0.36, "r": 0.09, "fill": "#7fb2ff",
             "timing": {"start": 0, "end": "end", "enter": "fade"},
             "effects": [{"kind": "blur", "start": 0, "end": "word:numbers", "amount": 0.035, "ease": "easeOutCubic"}]},
        ],
    },
    {
        "name": "Camera",
        "kicker": "Scene camera",
        "narration": "Now the camera pushes in on the detail. Then it pulls back wide.",
        "keywords": ["camera", "detail"],
        "transition": "zoom",
        "camera": {"keys": [
            {"at": 0, "zoom": 1.0, "x": 0.5, "y": 0.5},
            {"at": "word:detail", "zoom": 2.0, "x": 0.7, "y": 0.34, "ease": "easeInOutCubic"},
            {"at": "word:pulls", "zoom": 1.0, "x": 0.5, "y": 0.5, "ease": "easeOutExpo"},
            {"at": "word:wide", "zoom": 1.0, "shake": 0.5, "ease": "linear"},
            {"at": "end", "zoom": 1.0, "shake": 0.0, "ease": "easeOutCubic"},
        ]},
        "draw": [
            {"type": "rect", "x": 0.2, "y": 0.2, "width": 0.22, "height": 0.16, "radius": 0.03, "fill": "#2f7cf6",
             "timing": {"start": 0, "end": "end", "enter": "fade"}},
            {"type": "rect", "x": 0.6, "y": 0.22, "width": 0.22, "height": 0.16, "radius": 0.03, "fill": "#ff7d6b",
             "timing": {"start": 0, "end": "end", "enter": "fade"}},
            {"type": "circle", "x": 0.7, "y": 0.34, "r": 0.07, "fill": "#c8f26b", "stroke": "#14161f", "strokeWidth": 0.005,
             "timing": {"start": 0, "end": "end", "enter": "pop"}},
            {"type": "text", "text": "DETAIL", "x": 0.7, "y": 0.48, "size": 0.035, "color": "#f7f4ec", "align": "center",
             "weight": 800, "timing": {"start": "word:detail", "end": "end", "enter": "fade"}},
            {"type": "ring", "x": 0.3, "y": 0.72, "r": 0.1, "inner": 0.7, "stroke": "#f6c453", "strokeWidth": 0.006,
             "timing": {"start": 0, "end": "end", "enter": "fade"}},
        ],
    },
    {
        "name": "Narration sync",
        "kicker": "Audio sync",
        "narration": "Every visual can start on a spoken word. Or on a sentence. Or on a phrase like timing matters.",
        "keywords": ["sentence", "timing"],
        "transition": "fade",
        "draw": [
            {"type": "text", "text": "Word anchor", "x": 0.5, "y": 0.22, "size": 0.045, "color": "#f7f4ec", "align": "center",
             "weight": 800, "timing": {"start": "word:spoken", "end": "end", "enter": "fade"}},
            {"type": "rect", "x": 0.2, "y": 0.4, "width": 0.6, "height": 0.12, "radius": 0.06, "fill": "#8ff0c0",
             "timing": {"start": {"sentence": 1}, "end": {"sentence": 2, "edge": "start"}, "enter": "pop"}},
            {"type": "text", "text": "Sentence anchor", "x": 0.5, "y": 0.46, "size": 0.035, "color": "#14161f", "align": "center",
             "weight": 800, "timing": {"start": "sentence:1+0.05", "end": "end", "enter": "fade"}},
            {"type": "ring", "x": 0.5, "y": 0.72, "r": 0.1, "inner": 0.6, "stroke": "#ff7d6b", "strokeWidth": 0.006,
             "timing": {"start": "text:timing@end", "end": "end", "enter": "fade"}},
            {"type": "text", "text": "Phrase anchor", "x": 0.5, "y": 0.9, "size": 0.035, "color": "#f6c453", "align": "center",
             "weight": 800, "timing": {"start": "text:phrase#1-0.05", "end": "end", "enter": "fade"}},
        ],
    },
    {
        "name": "Plus and arc",
        "kicker": "Finish",
        "narration": "A plus sign and a progress arc finish the demo. Thanks for watching.",
        "keywords": ["plus", "arc"],
        "transition": "cut",
        "draw": [
            {"type": "plus", "x": 0.3, "y": 0.4, "r": 0.14, "thickness": 0.3, "fill": "#f6c453",
             "timing": {"start": "word:plus", "end": "end", "enter": "pop"},
             "effects": [{"kind": "spin", "start": "word:arc", "end": "end", "amount": 120}]},
            {"type": "arc", "x": 0.7, "y": 0.4, "r": 0.13, "start": -90, "sweep": 300, "stroke": "#7fb2ff", "strokeWidth": 0.012,
             "timing": {"start": {"word": 0}, "end": "sentence:0@end", "enter": "draw"}},
            {"type": "text", "text": "Thanks for watching", "x": 0.5, "y": 0.66, "size": 0.05, "color": "#f7f4ec",
             "align": "center", "weight": 800, "timing": {"start": "word:thanks", "end": "end", "enter": "fade"},
             "effects": [{"kind": "wiggle", "start": "word:thanks", "end": "end", "amount": 3, "freq": 1.5},
                         {"kind": "flicker", "start": "end", "end": "end", "amount": 0.3, "freq": 12}]},
        ],
    },
]

WORD_RE = re.compile(r"[A-Za-z0-9']+")

def timed_words(text, t0):
    """Synthetic timings: about 0.3 s per word, longer for long words, with a pause after punctuation."""
    out, t = [], t0
    for tok in text.split():
        core = tok.strip(".,!?;:")
        dur = 0.22 + 0.035 * len(core)
        s = round(t, 3)
        e = round(t + dur, 3)
        out.append({"w": tok, "s": s, "e": e})
        t = e + 0.05
        if tok[-1] in ".!?":
            t += 0.38
        elif tok[-1] in ",;:":
            t += 0.15
    return out, t

def build():
    scenes, cursor = [], 0.3
    for s in SCENES:
        words, end = timed_words(s["narration"], cursor)
        sync = {"startSec": round(cursor, 3), "endSec": round(end + 0.4, 3), "fit": True, "stretch": False, "words": words}
        scene = {k: v for k, v in s.items()}
        scene.update({"kind": "draw", "durationSec": round(end + 0.4 - cursor, 3), "seed": len(scenes) + 1,
                      "sync": sync})
        scenes.append(scene)
        cursor = end + 0.4
    return {
        "name": "Feature test 1.7",
        "aspectRatio": "9:16",
        "titleLine1": "Engine 1.7",
        "titleLine2": "Feature test",
        "footerLabel": "Feature test",
        "themeId": "obsidian-gold",
        "style": {"energy": 0.62, "particleDensity": 0.4, "glowIntensity": 0.7, "grain": 0.3, "vignette": 0.5,
                  "toggles": {"grid": True, "particles": True, "captions": True, "footer": True, "title": True, "karaoke": True}},
        "scenes": scenes,
    }

if __name__ == "__main__":
    doc = build()
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(doc, f, indent=2, ensure_ascii=False)
    print("wrote", OUT, "scenes:", len(doc["scenes"]), "total seconds:", doc["scenes"][-1]["sync"]["endSec"])
