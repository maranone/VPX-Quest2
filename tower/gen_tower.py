"""Procedural 10-floor tower table generator.

Builds on the extracted blankTable (vpxtool extract) in ./blank and writes ./out, then `vpxtool assemble out`.
Floor 1 is the normal playfield. Floors 2..10 are glass decks stacked above it, terraced towards the back.
Each floor: two flippers, inlane guides, V wedges funnelling into a drain kicker (drops the ball one floor),
three bumpers and a lift saucer (sends the ball one floor up). Floor 10 has a jackpot saucer instead.
Usage: python gen_tower.py [seed]
"""
import colorsys, copy, json, os, random, shutil, sys

HERE = os.path.dirname(os.path.abspath(__file__))
SRC, OUT = os.path.join(HERE, "blank"), os.path.join(HERE, "out")
SEED = int(sys.argv[1]) if len(sys.argv) > 1 else 10
rng = random.Random(SEED)

FLOORS = 10
FLOOR_H = 200.0   # vertical spacing (VPX units, ~11 cm)
STEP = 110.0      # each floor's front edge moves this much towards the back
X0, X1 = 35.0, 839.0          # deck extent (main playfield is left of the plunger lane)
XL, XR = 47.0, 827.0          # inner side of the rails
CX = 437.0                    # between the flipper pivots (278 / 596)
LPX, RPX = 278.2138, 595.869  # flipper pivots x (same as the main table)

if os.path.exists(OUT):
    shutil.rmtree(OUT)
shutil.copytree(SRC, OUT)
GI = os.path.join(OUT, "gameitems")
index = json.load(open(os.path.join(OUT, "gameitems.json")))
tmpl_flip = json.load(open(os.path.join(GI, "Flipper.LeftFlipper.json")))["Flipper"]
tmpl_rflip = json.load(open(os.path.join(GI, "Flipper.RightFlipper.json")))["Flipper"]
tmpl_kick = json.load(open(os.path.join(GI, "Kicker.BallRelease.json")))["Kicker"]
tmpl_wall = json.load(open(os.path.join(GI, "Wall.LeftSlingShot.json")))["Wall"]
tmpl_pt = tmpl_wall["drag_points"][0]


def add(kind, obj):
    name = obj["name"]
    fn = f"{kind}.{name}.json"
    with open(os.path.join(GI, fn), "w") as f:
        json.dump({kind: obj}, f, indent=2)
    index.append({"file_name": fn, "is_locked": False, "editor_layer": 1, "editor_layer_name": "Visuals", "editor_layer_visibility": True})


def wall(name, pts, bottom, top, material, visible=True, top_visible=True, solid_bottom=False, reflect=False):
    w = copy.deepcopy(tmpl_wall)
    w.update(name=name, height_bottom=bottom, height_top=top, top_material=material, side_material=material,
             slingshot_material="", image="", side_image="", is_top_bottom_visible=visible and top_visible,
             is_side_visible=visible, is_bottom_solid=solid_bottom, is_droppable=False, is_collidable=True,
             hit_event=False, slingshot_animation=False, overwrite_physics=False, physics_material="",
             elasticity=0.3, friction=0.3, scatter=0.0, is_reflection_enabled=reflect, part_group_name="Visuals")
    w["drag_points"] = []
    for x, y in pts:
        p = copy.deepcopy(tmpl_pt)
        p.update(x=float(x), y=float(y), z=0.0, smooth=False, is_slingshot=False)
        w["drag_points"].append(p)
    add("Wall", w)


def kicker(name, x, y, surface, ktype="invisible", radius=25.0):
    k = copy.deepcopy(tmpl_kick)
    k.update(name=name, center={"x": float(x), "y": float(y)}, surface=surface, kicker_type=ktype, radius=radius,
             material="Metal" if ktype != "invisible" else "", part_group_name="Visuals", legacy_mode=True)
    add("Kicker", k)


def bumper(name, x, y, surface, cap, base):
    add("Bumper", {
        "center": {"x": float(x), "y": float(y)}, "radius": 40.0, "is_timer_enabled": False, "timer_interval": 100,
        "threshold": 1.0, "force": 12.0, "scatter": 0.0, "height_scale": 70.0, "ring_speed": 0.5, "orientation": 0.0,
        "ring_drop_offset": 0.0, "cap_material": cap, "base_material": base, "socket_material": "Metal",
        "ring_material": "Metal", "surface": surface, "name": name, "is_cap_visible": True, "is_base_visible": True,
        "is_ring_visible": True, "is_socket_visible": True, "hit_event": True, "is_collidable": True,
        "is_reflection_enabled": False, "part_group_name": "Visuals"})


def flipper(name, tmpl, surface, y):
    f = copy.deepcopy(tmpl)
    f.update(name=name, surface=surface, part_group_name="Visuals", is_reflection_enabled=False)
    f["center"] = {"x": tmpl["center"]["x"], "y": float(y)}
    add("Flipper", f)


# --- materials: one tinted glass per deck --------------------------------------------------------------------------
mats = json.load(open(os.path.join(OUT, "materials.json")))
base_glass = copy.deepcopy(next(m for m in mats if m["name"] == "Plastic"))
for k in range(2, FLOORS + 1):
    r, g, b = colorsys.hsv_to_rgb((k - 2) / (FLOORS - 1) * 0.8, 0.65, 1.0)
    m = copy.deepcopy(base_glass)
    m.update(name=f"DeckGlass{k}", base_color="#%02x%02x%02x" % (int(r * 255), int(g * 255), int(b * 255)),
             opacity=0.28, opacity_active=True, edge=1.0, edge_alpha=1.0, roughness=0.1)
    mats.append(m)
json.dump(mats, open(os.path.join(OUT, "materials.json"), "w"), indent=2)
CAPS = ["Plastic Red", "Plastic Cobalt Blue", "Plastic White"]


def place_bumpers_and_lift(k, surface, y_min, y_max, taken):
    """Random non-overlapping positions for 3 bumpers + 1 saucer inside [XL..XR] x [y_min..y_max]."""
    spots = []
    tries = 0
    while len(spots) < 4 and tries < 5000:
        tries += 1
        r = 100 if len(spots) < 3 else 80
        x, y = rng.uniform(XL + 90, XR - 90), rng.uniform(y_min, y_max)
        if all((x - a) ** 2 + (y - b) ** 2 > (r + rb) ** 2 for a, b, rb in spots + taken):
            spots.append((x, y, r))
    if len(spots) < 4:
        raise SystemExit(f"floor {k}: could not place objects")
    for i, (x, y, _) in enumerate(spots[:3]):
        bumper(f"Bump{k}_{i + 1}", x, y, surface, CAPS[i % 3], "Plastic Black")
    lx, ly, _ = spots[3]
    kicker(f"Lift{k}", lx, ly, surface, "cup", 30.0)


# --- floor 1: the existing playfield gets bumpers, a lift saucer and an entry kicker ---------------------------------
kicker("Entry1", CX, 330, "")
place_bumpers_and_lift(1, "", 450, 1150, [(CX, 330, 80), (898, 600, 120)])

# --- floors 2..10 ------------------------------------------------------------------------------------------------
for k in range(2, FLOORS + 1):
    z = (k - 1) * FLOOR_H
    F = 1900.0 - (k - 1) * STEP  # deck front edge
    deck = f"Deck{k}"
    mat = f"DeckGlass{k}"
    # the deck itself: solid from above (floor) and from below (ceiling of the floor underneath)
    # deck top is invisible (9 stacked transparent planes cost ~4 ms of GPU on Quest 2); only its edges show
    wall(deck, [(X0, 28), (X1, 28), (X1, F), (X0, F)], z - 8, z, mat, top_visible=False, solid_bottom=True)
    top = z + 55
    # rails
    wall(f"RailL{k}", [(X0, 28), (XL, 28), (XL, F), (X0, F)], z, top, "Metal")
    wall(f"RailR{k}", [(XR, 28), (X1, 28), (X1, F), (XR, F)], z, top, "Metal")
    wall(f"RailT{k}", [(X0, 28), (X1, 28), (X1, 40), (X0, 40)], z, top, "Metal")
    wall(f"RailF{k}", [(X0, F - 6), (X1, F - 6), (X1, F), (X0, F)], z, top, "Metal")
    # inlane guide blocks and drain wedges (funnel everything that passes the flippers into the drain kicker)
    py = F - 110.0
    wall(f"GuideL{k}", [(XL, F - 340), (LPX - 16, py - 18), (LPX - 16, F), (XL, F)], z, top, "Plastic Cobalt Blue")
    wall(f"GuideR{k}", [(XR, F - 340), (RPX + 16, py - 18), (RPX + 16, F), (XR, F)], z, top, "Plastic Cobalt Blue")
    wall(f"WedgeL{k}", [(LPX - 16, F - 95), (CX - 42, F - 22), (CX - 42, F), (LPX - 16, F)], z, z + 20, "Plastic White")
    wall(f"WedgeR{k}", [(RPX + 16, F - 95), (CX + 42, F - 22), (CX + 42, F), (RPX + 16, F)], z, z + 20, "Plastic White")
    flipper(f"LF{k}", tmpl_flip, deck, py)
    flipper(f"RF{k}", tmpl_rflip, deck, py)
    kicker(f"Drain{k}", CX, F - 28, deck, "invisible", 40.0)
    kicker(f"Entry{k}", CX, 120, deck)
    place_bumpers_and_lift(k, deck, 260, F - 480, [(CX, 120, 90)])

# floor 10's saucer is the jackpot
json.dump(index, open(os.path.join(OUT, "gameitems.json"), "w"), indent=2)

# --- table settings: glass high enough for the whole tower --------------------------------------------------------
gd = json.load(open(os.path.join(OUT, "gamedata.json")))
gd["glass_top_height"] = FLOORS * FLOOR_H + 200
gd["glass_bottom_height"] = FLOORS * FLOOR_H + 200
json.dump(gd, open(os.path.join(OUT, "gamedata.json"), "w"), indent=2)

# --- script -------------------------------------------------------------------------------------------------------
script = open(os.path.join(SRC, "script.vbs"), encoding="latin-1").read()
lfs = ", ".join(["LeftFlipper"] + [f"LF{k}" for k in range(2, FLOORS + 1)])
rfs = ", ".join(["RightFlipper"] + [f"RF{k}" for k in range(2, FLOORS + 1)])
script = script.replace("LeftFlipper.RotateToEnd", "FlipAll LFs, True").replace("RightFlipper.RotateToEnd", "FlipAll RFs, True")
script = script.replace("LeftFlipper.RotateToStart", "FlipAll LFs, False").replace("RightFlipper.RotateToStart", "FlipAll RFs, False")
gen = [f"""
'*****************************************************************************************************
' TOWER (procedurally generated, seed {SEED}): {FLOORS} floors
' Drain on floor N drops the ball to floor N-1 (only floor 1 loses the ball). Lift saucers go one floor up.
'*****************************************************************************************************
Dim LFs, RFs, Score, CurFloor, BestFloor
LFs = Array({lfs})
RFs = Array({rfs})
Score = 0 : CurFloor = 1 : BestFloor = 1

Sub FlipAll(arr, up)
    Dim f
    For Each f In arr
        If up Then
            f.RotateToEnd
        Else
            f.RotateToStart
        End If
    Next
End Sub

Sub AddScore(points)
    Score = Score + points
    On Error Resume Next
    ScoreText.Text = "FLOOR " & CurFloor & "  BEST " & BestFloor & "  " & FormatNumber(Score, 0)
    On Error Goto 0
End Sub

Sub GoFloor(dest, fromKicker, toKicker)
    fromKicker.DestroyBall
    toKicker.CreateBall
    toKicker.Kick 180 + (Rnd * 40 - 20), 4
    CurFloor = dest
    If dest > BestFloor Then BestFloor = dest
    PlaySound SoundFX("ballrelease", DOFContactors), 0, 1, AudioPan(toKicker), 0.25, 0, 0, 1, AudioFade(toKicker)
    AddScore 0
End Sub
"""]
for k in range(1, FLOORS + 1):
    for i in range(1, 4):
        gen.append(f"Sub Bump{k}_{i}_Hit : PlaySound SoundFX(\"fx_bumper1\", DOFContactors), 0, 1, AudioPan(Bump{k}_{i}), 0.05, 0, 0, 1, AudioFade(Bump{k}_{i}) : AddScore {100 * k} : End Sub")
    if k < FLOORS:
        gen.append(f"Sub Lift{k}_Hit : AddScore {1000 * k} : GoFloor {k + 1}, Lift{k}, Entry{k + 1} : End Sub")
    else:
        gen.append(f"Sub Lift{k}_Hit : AddScore 1000000 : PlaySound \"kicker_enter_center\" : Lift{k}.TimerInterval = 800 : Lift{k}.TimerEnabled = True : End Sub")
        gen.append(f"Sub Lift{k}_Timer : Lift{k}.TimerEnabled = False : Lift{k}.Kick 180 + (Rnd * 30 - 15), 8 : End Sub")
    if k > 1:
        gen.append(f"Sub Drain{k}_Hit : PlaySound \"drain\", 0, 1, AudioPan(Drain{k}), 0.25, 0, 0, 1, AudioFade(Drain{k}) : GoFloor {k - 1}, Drain{k}, Entry{k - 1} : End Sub")
# rolling sounds on every deck (height above the floor the ball is on), shadows only on the ground floor
script = script.replace("BOT(b).z < 30 Then", f"(BOT(b).z - Int((BOT(b).z + 20) / {FLOOR_H:g}) * {FLOOR_H:g}) < 30 Then")
script = script.replace("If BOT(b).Z > 20 Then", "If BOT(b).Z > 20 And BOT(b).Z < 120 Then")
script = script.replace("Sub Drain_Hit()","Sub Drain_Hit()\n\tCurFloor = 1", 1)
script += "\n".join(gen) + "\n"
open(os.path.join(OUT, "script.vbs"), "w", encoding="latin-1", newline="\r\n").write(script)
print(f"generated {FLOORS} floors, seed {SEED}, {len(index)} items")
