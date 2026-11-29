import json, os, glob
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import Polygon, Circle

GI = os.path.join(os.path.dirname(os.path.abspath(__file__)), "out", "gameitems")
items = {}
for f in glob.glob(os.path.join(GI, "*.json")):
    d = json.load(open(f)); k = next(iter(d)); items[d[k].get("name", f)] = (k, d[k])
decks = {n: o["height_top"] for n, (k, o) in items.items() if k == "Wall" and n.startswith("Deck")}

fig, (ax, ax2) = plt.subplots(1, 2, figsize=(14, 12))
for n, (k, o) in items.items():
    z = decks.get(o.get("surface", ""), 0.0)
    col = plt.cm.viridis(z / 2000)
    if k == "Wall" and (n.startswith(("Deck", "Guide", "Wedge", "Rail")) ):
        pts = [(p["x"], p["y"]) for p in o["drag_points"]]
        ax.add_patch(Polygon(pts, closed=True, fill=n.startswith("Deck") is False, alpha=0.5 if not n.startswith("Deck") else 1, ec=plt.cm.viridis(o["height_bottom"] / 2000), fc=plt.cm.viridis(o["height_bottom"] / 2000), lw=0.6))
        ys = [p[1] for p in pts]
        ax2.plot([min(ys), max(ys)], [o["height_top"]] * 2, color=plt.cm.viridis(o["height_bottom"] / 2000), lw=2 if n.startswith("Deck") else 0.5)
    elif k == "Bumper":
        ax.add_patch(Circle((o["center"]["x"], o["center"]["y"]), o["radius"], color=col)); ax2.plot(o["center"]["y"], z + 30, "o", color=col)
    elif k == "Kicker":
        c = "red" if n.startswith("Drain") else ("lime" if n.startswith("Lift") else "orange")
        ax.add_patch(Circle((o["center"]["x"], o["center"]["y"]), o["radius"], color=c)); ax2.plot(o["center"]["y"], z, "s", color=c)
        ax.text(o["center"]["x"], o["center"]["y"], n, fontsize=6)
    elif k == "Flipper":
        import math
        a = math.radians(o["start_angle"]); cx, cy = o["center"]["x"], o["center"]["y"]
        ax.plot([cx, cx + o["flipper_radius_max"] * math.sin(a)], [cy, cy - o["flipper_radius_max"] * math.cos(a)], color="k", lw=3)
        ax2.plot(cy, z + 25, ">", color="k")
ax.set_xlim(0, 960); ax.set_ylim(2200, 0); ax.set_aspect("equal"); ax.set_title("top view (colour = floor height)")
ax2.set_xlim(0, 2200); ax2.set_ylim(0, 2200); ax2.set_aspect("equal"); ax2.set_title("side view (y vs z)")
plt.tight_layout(); plt.savefig(os.path.join(os.path.dirname(GI), "..", "tower_layout.png"), dpi=80)
