#!/usr/bin/env python3
"""
Procedural low-poly model generator for Strifelands.

Writes LibGDX .g3dj models (JSON, node hierarchy preserved so the client can animate limbs)
into game/core/src/main/resources/models/.

    python tools/models/generate_models.py

Conventions
-----------
* Y is up, the model faces +Z, +X is the character's LEFT, ground is y = 0.
* 1 unit = 1 arena world unit (arena is 1000 x 1800).
* Flat shaded (one normal per triangle), colours baked into vertices.
* Every node can hold up to three mesh parts:
    - vcol : vertex-coloured geometry
    - team : geometry the client tints with the owner's team colour
    - glow : emissive geometry (colour given per model)
* Animated nodes use fixed ids that the Kotlin side drives
  (root, body, head, arm_l/r, hand_l/r, leg_l/r, wing_l/r, turret, cannon, crossbow, castle ...).
  Nodes named "muzzle*" are empty marker nodes (projectile spawn points).
  Nodes named "flash*" are muzzle flashes, hidden by the client until an attack.
* Limbs hang down from their pivot at rest. Rotating a hanging limb about +X by a NEGATIVE angle swings it
  forward. hand_* nodes are counter-rotated so everything attached to them is authored world-aligned.
"""
import json
import math
import os

OUT_DIR = os.path.normpath(os.path.join(
    os.path.dirname(os.path.abspath(__file__)), '..', '..', 'game', 'core', 'src', 'main', 'resources', 'models'))

TEAM = 'TEAM'
GLOW = 'GLOW'


def hexc(h):
    h = h.lstrip('#')
    return tuple(int(h[i:i + 2], 16) / 255.0 for i in (0, 2, 4))


# ── Palette ──────────────────────────────────────────────────────────────────
SKIN = hexc('e8b88a')
STEEL = hexc('b4bcc8')
STEEL_DARK = hexc('6f7889')
IRON = hexc('4b4f5a')
IRON_LIGHT = hexc('9aa1b0')
GOLD = hexc('e6b422')
BROWN = hexc('7a5230')
BROWN_DARK = hexc('4a3220')
LEATHER = hexc('8a5a34')
CREAM = hexc('f3ead2')
WHITE = hexc('f4f4f4')
BLACK = hexc('1c1c22')
GREEN = hexc('3d8f45')
PINK = hexc('f06aa8')
BLOND = hexc('f2c744')
ORANGE_HAIR = hexc('d9701a')
STONE = hexc('a9aab3')
STONE_DARK = hexc('737480')
STONE_LIGHT = hexc('c4c5cc')
IRONCLAD_BLUE = hexc('8c6a45')
IRONCLAD_DARK = hexc('5a432c')
BAT_BLUE = hexc('6a82d2')
BAT_LIGHT = hexc('c4cdf0')

# ── Vector helpers ───────────────────────────────────────────────────────────


def sub(a, b): return (a[0] - b[0], a[1] - b[1], a[2] - b[2])
def cross(a, b): return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
def dot(a, b): return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
def length(a): return math.sqrt(dot(a, a))


def norm(a):
    l = length(a) or 1.0
    return (a[0] / l, a[1] / l, a[2] / l)


def rotate(p, rot):
    """Euler rotation in degrees, applied X then Y then Z."""
    rx, ry, rz = (math.radians(a) for a in rot)
    x, y, z = p
    y, z = y * math.cos(rx) - z * math.sin(rx), y * math.sin(rx) + z * math.cos(rx)
    x, z = x * math.cos(ry) + z * math.sin(ry), -x * math.sin(ry) + z * math.cos(ry)
    x, y = x * math.cos(rz) - y * math.sin(rz), x * math.sin(rz) + y * math.cos(rz)
    return (x, y, z)


def quat_euler(rot):
    """Quaternion (x, y, z, w) equal to rotate(): qz * qy * qx."""
    def q_axis(axis, deg):
        h = math.radians(deg) / 2
        s = math.sin(h)
        return (axis[0] * s, axis[1] * s, axis[2] * s, math.cos(h))

    def mul(a, b):
        ax, ay, az, aw = a
        bx, by, bz, bw = b
        return (aw * bx + ax * bw + ay * bz - az * by,
                aw * by - ax * bz + ay * bw + az * bx,
                aw * bz + ax * by - ay * bx + az * bw,
                aw * bw - ax * bx - ay * by - az * bz)

    return mul(q_axis((0, 0, 1), rot[2]), mul(q_axis((0, 1, 0), rot[1]), q_axis((1, 0, 0), rot[0])))


# ── Primitive shapes (return triangle lists, wound later) ────────────────────


def _quads(pts, faces):
    tris = []
    for a, b, c, d in faces:
        tris.append((pts[a], pts[b], pts[c]))
        tris.append((pts[a], pts[c], pts[d]))
    return tris


HEXA_FACES = [(0, 1, 2, 3), (4, 5, 6, 7), (0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7)]


def shape_box(size):
    sx, sy, sz = (s / 2 for s in size)
    pts = [(-sx, -sy, -sz), (sx, -sy, -sz), (sx, -sy, sz), (-sx, -sy, sz),
           (-sx, sy, -sz), (sx, sy, -sz), (sx, sy, sz), (-sx, sy, sz)]
    return _quads(pts, HEXA_FACES), (0, 0, 0)


def shape_frustum(bottom, top, h):
    bx, bz = bottom[0] / 2, bottom[1] / 2
    tx, tz = top[0] / 2, top[1] / 2
    pts = [(-bx, 0, -bz), (bx, 0, -bz), (bx, 0, bz), (-bx, 0, bz),
           (-tx, h, -tz), (tx, h, -tz), (tx, h, tz), (-tx, h, tz)]
    return _quads(pts, HEXA_FACES), (0, h / 2, 0)


def shape_cyl(r0, r1, h, sides, a0=0.0, scale=(1.0, 1.0)):
    ring0, ring1 = [], []
    for i in range(sides):
        a = math.radians(a0) + 2 * math.pi * i / sides
        ring0.append((math.cos(a) * r0 * scale[0], 0, math.sin(a) * r0 * scale[1]))
        ring1.append((math.cos(a) * r1 * scale[0], h, math.sin(a) * r1 * scale[1]))
    tris = []
    for i in range(sides):
        j = (i + 1) % sides
        tris.append((ring0[i], ring0[j], ring1[j]))
        tris.append((ring0[i], ring1[j], ring1[i]))
        tris.append(((0, 0, 0), ring0[j], ring0[i]))
        tris.append(((0, h, 0), ring1[i], ring1[j]))
    return tris, (0, h / 2, 0)


_ICO_CACHE = {}


def shape_ball(r, detail, scale):
    if detail not in _ICO_CACHE:
        t = (1 + 5 ** 0.5) / 2
        verts = [norm(v) for v in [(-1, t, 0), (1, t, 0), (-1, -t, 0), (1, -t, 0), (0, -1, t), (0, 1, t),
                                   (0, -1, -t), (0, 1, -t), (t, 0, -1), (t, 0, 1), (-t, 0, -1), (-t, 0, 1)]]
        faces = [(0, 11, 5), (0, 5, 1), (0, 1, 7), (0, 7, 10), (0, 10, 11), (1, 5, 9), (5, 11, 4), (11, 10, 2),
                 (10, 7, 6), (7, 1, 8), (3, 9, 4), (3, 4, 2), (3, 2, 6), (3, 6, 8), (3, 8, 9), (4, 9, 5),
                 (2, 4, 11), (6, 2, 10), (8, 6, 7), (9, 8, 1)]
        for _ in range(detail):
            cache, new_faces = {}, []

            def mid(i, j):
                key = (min(i, j), max(i, j))
                if key not in cache:
                    m = norm(tuple((verts[i][k] + verts[j][k]) / 2 for k in range(3)))
                    verts.append(m)
                    cache[key] = len(verts) - 1
                return cache[key]

            for a, b, c in faces:
                ab, bc, ca = mid(a, b), mid(b, c), mid(c, a)
                new_faces += [(a, ab, ca), (b, bc, ab), (c, ca, bc), (ab, bc, ca)]
            faces = new_faces
        _ICO_CACHE[detail] = (verts, faces)
    verts, faces = _ICO_CACHE[detail]
    tris = [tuple((verts[i][0] * r * scale[0], verts[i][1] * r * scale[1], verts[i][2] * r * scale[2])
                  for i in f) for f in faces]
    return tris, (0, 0, 0)


# ── Scene graph ──────────────────────────────────────────────────────────────


class Node:
    def __init__(self, id, pos=(0, 0, 0), rot=(0, 0, 0)):
        self.id, self.pos, self.rot = id, pos, rot
        self.kids, self.geo = [], []
        self.group_rot = (0, 0, 0)

    def child(self, node):
        self.kids.append(node)
        return node

    def group(self, rot):
        """Rotate everything added from now on about this node's origin (use (0,0,0) to reset)."""
        self.group_rot = rot
        return self

    def _put(self, shape, color, pos, rot):
        tris, center = shape
        out = []
        for a, b, c in tris:
            n = cross(sub(b, a), sub(c, a))
            if length(n) < 1e-9:
                continue
            cen = ((a[0] + b[0] + c[0]) / 3, (a[1] + b[1] + c[1]) / 3, (a[2] + b[2] + c[2]) / 3)
            if dot(n, sub(cen, center)) < 0:      # shapes are convex: normals must point away from the centre
                b, c = c, b
            tri = []
            for p in (a, b, c):
                p = rotate(p, rot)
                p = (p[0] + pos[0], p[1] + pos[1], p[2] + pos[2])
                tri.append(rotate(p, self.group_rot))
            out.append(tuple(tri))
        self.geo.append((out, color))
        return self

    def box(self, size, pos, color, rot=(0, 0, 0)):
        return self._put(shape_box(size), color, pos, rot)

    def frustum(self, bottom, top, h, pos, color, rot=(0, 0, 0)):
        return self._put(shape_frustum(bottom, top, h), color, pos, rot)

    def cyl(self, r0, r1, h, pos, color, sides=8, rot=(0, 0, 0), a0=0.0, scale=(1.0, 1.0)):
        return self._put(shape_cyl(r0, r1, h, sides, a0, scale), color, pos, rot)

    def ball(self, r, pos, color, detail=1, scale=(1.0, 1.0, 1.0), rot=(0, 0, 0)):
        return self._put(shape_ball(r, detail, scale), color, pos, rot)


# ── g3dj writer ──────────────────────────────────────────────────────────────


def write_model(name, root, glow=(1.0, 0.6, 0.2)):
    verts, parts, tri_count = [], [], [0]

    def node_json(node):
        buckets = {'vcol': [], 'team': [], 'glow': []}
        for tris, color in node.geo:
            kind = 'team' if color == TEAM else 'glow' if color == GLOW else 'vcol'
            col = (1.0, 1.0, 1.0) if kind != 'vcol' else color
            buckets[kind].append((tris, col))
        node_parts = []
        for kind, items in buckets.items():
            if not items:
                continue
            idx = []
            for tris, col in items:
                for a, b, c in tris:
                    nrm = norm(cross(sub(b, a), sub(c, a)))
                    for p in (a, b, c):
                        idx.append(len(verts) // 10)
                        verts.extend([round(p[0], 3), round(p[1], 3), round(p[2], 3),
                                      round(nrm[0], 3), round(nrm[1], 3), round(nrm[2], 3),
                                      col[0], col[1], col[2], 1.0])
                    tri_count[0] += 1
            pid = '%s_%s' % (node.id, kind)
            parts.append({'id': pid, 'type': 'TRIANGLES', 'indices': idx})
            node_parts.append({'meshpartid': pid, 'materialid': kind})
        js = {'id': node.id}
        if node.pos != (0, 0, 0):
            js['translation'] = [round(v, 3) for v in node.pos]
        if node.rot != (0, 0, 0):
            js['rotation'] = [round(v, 6) for v in quat_euler(node.rot)]
        if node_parts:
            js['parts'] = node_parts
        if node.kids:
            js['children'] = [node_json(k) for k in node.kids]
        return js

    nodes = [node_json(root)]
    doc = {
        'version': [0, 1],
        'id': name,
        'meshes': [{'attributes': ['POSITION', 'NORMAL', 'COLOR'], 'vertices': verts, 'parts': parts}],
        'materials': [
            {'id': 'vcol', 'diffuse': [1, 1, 1]},
            {'id': 'team', 'diffuse': [1, 1, 1]},
            {'id': 'glow', 'diffuse': [0, 0, 0], 'emissive': list(glow)},
        ],
        'nodes': nodes,
        'animations': [],
    }
    os.makedirs(OUT_DIR, exist_ok=True)
    path = os.path.join(OUT_DIR, name + '.g3dj')
    with open(path, 'w') as f:
        json.dump(doc, f, separators=(',', ':'))
    print('%-16s %5d triangles  %7.1f KB' % (name, tri_count[0], os.path.getsize(path) / 1024))


# ── Humanoid skeleton ────────────────────────────────────────────────────────


def humanoid(skin, torso, torso_col, hip, leg_w, leg_col, boot_col, head_r, arm_len, arm_w, arm_col,
             hand_r, arm_rest_l, arm_rest_r, head_col=None, hand_col=None):
    """root > body(torso, head, arm_l/r > hand_l/r) + leg_l/r. Returns the nodes by id."""
    tw, th, td = torso
    root = Node('root')
    body = root.child(Node('body', (0, hip, 0)))
    body.box((tw, th, td), (0, th / 2, 0), torso_col)
    head = body.child(Node('head', (0, th, 0)))
    head.ball(head_r, (0, head_r * 0.85, 0), head_col or skin)
    nodes = {'root': root, 'body': body, 'head': head}
    for side, sx in (('l', 1), ('r', -1)):
        leg = root.child(Node('leg_' + side, (sx * leg_w * 0.62, hip, 0)))
        leg.box((leg_w, hip - 3, leg_w), (0, -(hip - 3) / 2 - 1, 0), leg_col)
        leg.box((leg_w + 1.2, 4, leg_w + 5), (0, -hip + 2, 2.2), boot_col)
        rest = arm_rest_l if side == 'l' else arm_rest_r
        arm = body.child(Node('arm_' + side, (sx * (tw / 2 + arm_w / 2 - 0.5), th - 2.5, 0), (rest, 0, 0)))
        arm.box((arm_w, arm_len, arm_w), (0, -arm_len / 2, 0), arm_col)
        hand = arm.child(Node('hand_' + side, (0, -arm_len, 0), (-rest, 0, 0)))
        hand.ball(hand_r, (0, 0, 0), hand_col or skin, detail=0)
        nodes['leg_' + side], nodes['arm_' + side], nodes['hand_' + side] = leg, arm, hand
    return nodes


# ── Units ────────────────────────────────────────────────────────────────────


def make_knight():
    n = humanoid(SKIN, (20, 17, 12), STEEL, 16, 5.5, STEEL_DARK, BROWN_DARK, 7.0, 13, 5, STEEL, 2.8, -15, -55)
    body, head = n['body'], n['head']
    body.box((20.8, 3, 12.8), (0, 2, 0), BROWN_DARK)
    body.box((9, 13, 0.8), (0, 8.5, 6.4), TEAM)
    body.box((9, 13, 0.8), (0, 8.5, -6.4), TEAM)
    for sx in (-1, 1):
        body.ball(4.8, (sx * 12, 15.2, 0), STEEL, detail=1, scale=(1, 0.75, 1))
    head.ball(8.2, (0, 6.4, 0), STEEL)                              # helmet
    head.box((10.6, 2.2, 2.2), (0, 7.0, 7.5), BLACK)                # visor slit
    head.box((2.2, 4.5, 11), (0, 14.4, -0.5), TEAM)                 # crest
    n['hand_l'].box((2, 21, 15.5), (3.4, 0, 4), STEEL_DARK)         # shield rim
    n['hand_l'].box((2, 18, 13), (4.4, 0, 4), TEAM)                 # shield face
    n['hand_l'].box((2.2, 4, 4), (5.4, 0, 4), GOLD)                 # boss
    hr = n['hand_r'].group((-45, 0, 0))                             # sword points up-forward
    hr.box((1.8, 1.8, 6), (0, 0, 0), BROWN_DARK)
    hr.box((9, 1.6, 1.6), (0, 0, 3.4), GOLD)
    hr.box((3.4, 1.0, 24), (0, 0, 16.5), IRON_LIGHT)
    hr.box((1.4, 1.1, 3), (0, 0, 29.5), IRON_LIGHT, rot=(0, 0, 0))
    n['hand_r'].child(Node('muzzle', (0, 12, 14)))
    write_model('knight', n['root'])


def make_raider():
    n = humanoid(SKIN, (19, 16, 11), SKIN, 15, 6, BROWN, BROWN_DARK, 6.8, 13, 5.5, SKIN, 3, -10, -60)
    body, head = n['body'], n['head']
    body.box((19.8, 11, 11.8), (0, 7.5, 0), LEATHER)                # vest
    body.box((20.2, 3.2, 12.2), (0, 1.6, 0), TEAM)                  # belt
    body.box((9, 9, 0.9), (0, -3.5, 6.2), TEAM)                     # loincloth
    for sx in (-1, 1):
        body.ball(5, (sx * 11, 14.5, 0), TEAM, detail=0, scale=(1, 0.7, 1))
    head.ball(7.6, (0, 6.6, -2.4), BLOND)                           # hair
    head.box((6.6, 5, 4), (0, 2.2, 5.3), BLOND)                     # beard
    head.box((9, 1.6, 1.6), (0, 8.4, 6.6), BROWN_DARK)              # brow
    hr = n['hand_r'].group((-40, 0, 0))
    hr.box((2, 2, 6), (0, 0, 0), BROWN_DARK)
    hr.box((7, 1.6, 1.6), (0, 0, 3.4), GOLD)
    hr.box((5, 1.2, 19), (0, 0, 14), IRON_LIGHT)
    hr.box((3.4, 1.2, 4), (0, 0, 25), IRON_LIGHT)
    write_model('raider', n['root'])


def make_archer():
    n = humanoid(SKIN, (15, 14, 10), TEAM, 15, 4.6, BROWN_DARK, BROWN, 6.4, 12, 3.8, LEATHER, 2.4, -75, -45)
    body, head = n['body'], n['head']
    body.box((15.6, 2.4, 10.6), (0, 1.5, 0), BROWN_DARK)
    body.box((4, 13, 4), (-2.5, 9, -7), BROWN_DARK, rot=(12, 0, 0))            # quiver
    for i, dx in enumerate((-1.2, 0.2, 1.4)):
        body.box((0.8, 3, 1.6), (-2.5 + dx, 16.8 + i * 0.2, -8.2), WHITE, rot=(12, 0, 0))
    head.ball(7.2, (0, 6.2, -1), GREEN)                                         # hood
    head.ball(5.2, (0, 5.8, 3.0), SKIN)                                         # face
    head.ball(2.6, (-2.4, 4.4, -7.0), PINK, detail=0)                           # braids
    head.ball(2.6, (2.4, 4.4, -7.0), PINK, detail=0)
    head.ball(3.4, (0, 11.6, -1.5), PINK, detail=0)
    hl = n['hand_l']                                                            # bow
    hl.box((1.8, 7, 1.8), (0, 0, 0), BROWN_DARK)
    hl.box((1.4, 10.3, 1.4), (0, 8.2, -1.3), BROWN, rot=(-20, 0, 0))
    hl.box((1.4, 10.3, 1.4), (0, -8.2, -1.3), BROWN, rot=(20, 0, 0))
    hl.box((0.5, 26, 0.5), (0, 0, -3.3), WHITE)                                 # string
    hl.child(Node('muzzle', (0, 0, 2)))
    write_model('archer', n['root'])


SCAMP_SKIN = hexc('72c04c')
SCAMP_DARK = hexc('4f9a36')
CLOAK = hexc('2f4f5a')
CLOAK_DARK = hexc('1f343d')


def scamp_base(headband=False):
    """Small, green, big-eared, fast. Shared by the dagger and the spear scamp."""
    n = humanoid(SCAMP_SKIN, (11, 10, 7.5), LEATHER, 10, 3.6, BROWN_DARK, BROWN, 6.2, 9, 3, SCAMP_SKIN, 2.2, -15, -55)
    body, head = n['body'], n['head']
    body.box((11.8, 2.4, 8.3), (0, 1.5, 0), TEAM)                                   # belt
    body.box((6, 7, 0.8), (0, -3, 4.2), TEAM)                                       # loincloth
    for sx in (-1, 1):
        head.box((7.5, 1.3, 3.2), (sx * 8.6, 5.6, -0.4), SCAMP_SKIN, rot=(0, 0, sx * 18))      # ears
        head.box((1.6, 1.6, 0.8), (sx * 2.3, 5.8, 5.2), hexc('ffe14a'))                          # eyes
        head.box((3.2, 0.8, 0.8), (sx * 2.5, 7.0, 5.4), SCAMP_DARK, rot=(0, 0, sx * -14))        # brows
    head.box((1.8, 2.8, 2.2), (0, 4.0, 6.0), SCAMP_DARK)                                         # nose
    head.box((4.6, 0.9, 0.8), (0, 2.2, 5.2), BROWN_DARK)                                          # grin
    if headband:
        head.cyl(6.5, 6.5, 2.0, (0, 5.4, 0), TEAM, sides=10)
    return n


def make_scamp():
    n = scamp_base()
    hr = n['hand_r'].group((-40, 0, 0))                                             # dagger
    hr.box((1.8, 1.8, 4), (0, 0, 0), BROWN_DARK)
    hr.box((5, 1.2, 1.2), (0, 0, 2.2), GOLD)
    hr.box((1.6, 1.0, 11), (0, 0, 8), IRON_LIGHT)
    hr.cyl(1.0, 0, 3, (0, 0, 13.5), IRON_LIGHT, sides=4, rot=(90, 0, 0))
    write_model('scamp', n['root'])


BONE = hexc('e8e2cc')
BONE_DARK = hexc('b9b090')


def make_skeleton():
    """A small walking skeleton: thin bone limbs, ribs, dark eye sockets, a rusty blade. Eight of them make one card."""
    n = humanoid(BONE, (9, 10, 6), BONE, 11, 2.6, BONE, BONE_DARK, 6.0, 10, 2.4, BONE, 1.8, -15, -55)
    body, head = n['body'], n['head']
    for k in range(3):                                                              # ribs
        body.box((10.4, 1.0, 6.8), (0, 2.2 + k * 2.8, 0), BONE_DARK)
    body.box((3.4, 3.4, 4.0), (0, -1.2, 0), BONE_DARK)                              # pelvis
    for sx in (-1, 1):
        head.box((2.2, 2.4, 1.0), (sx * 2.2, 5.6, 5.0), BLACK)                       # eye sockets
    head.box((3.6, 0.9, 1.0), (0, 2.2, 5.0), BLACK)                                  # teeth gap
    head.box((4.6, 2.0, 4.0), (0, 1.8, 2.4), BONE)                                   # jaw
    hr = n['hand_r'].group((-40, 0, 0))                                              # rusty blade
    hr.box((1.6, 1.6, 3.5), (0, 0, 0), BROWN_DARK)
    hr.box((4.2, 1.0, 1.0), (0, 0, 2.0), BROWN)
    hr.box((1.4, 0.8, 10), (0, 0, 7.5), hexc('8a6e4f'))
    write_model('skeleton', n['root'])


def make_slinger():
    n = scamp_base(headband=True)
    hr = n['hand_r'].group((-40, 0, 0))                                             # spear
    hr.box((1.3, 1.3, 30), (0, 0, 8), BROWN)
    hr.cyl(2.2, 0, 7, (0, 0, 23), IRON_LIGHT, sides=4, rot=(90, 0, 0))
    hr.box((3.4, 0.6, 2.4), (0, 0, 22), TEAM)                                       # pennant
    hr.child(Node('muzzle', (0, 0, 30)))
    write_model('slinger', n['root'])


def make_sharpshooter():
    n = humanoid(SKIN, (14, 15, 9), CLOAK, 17, 4.2, CLOAK_DARK, BLACK, 6.0, 13, 3.4, CLOAK, 2.4, -75, -45)
    body, head = n['body'], n['head']
    body.box((14.8, 17, 1.4), (0, 5.5, -5.2), CLOAK_DARK)                           # long cloak at the back
    body.box((14.6, 2.2, 9.6), (0, 1.8, 0), BROWN_DARK)                             # belt
    body.box((9.6, 3.2, 9.8), (0, 14, 0), TEAM)                                     # scarf
    body.box((3.0, 8, 1.2), (-3.5, 8.5, 5.0), TEAM)                                 # scarf tail
    head.ball(6.8, (0, 5.4, -1.2), CLOAK)                                           # hood
    head.ball(4.7, (0, 5.0, 2.6), SKIN)                                             # face
    head.box((5.4, 1.4, 1.4), (0, 6.3, 5.6), CLOAK_DARK)                            # shadow over the eyes
    head.cyl(2.2, 2.2, 3.0, (2.6, 4.6, 5.2), GLOW, sides=8, rot=(90, 0, 0))         # aiming lens
    hl = n['hand_l']                                                                # long bow
    hl.box((1.9, 8, 1.9), (0, 0, 0), BROWN_DARK)
    hl.box((1.4, 15, 1.4), (0, 11.0, -2.0), BROWN, rot=(-22, 0, 0))
    hl.box((1.4, 15, 1.4), (0, -11.0, -2.0), BROWN, rot=(22, 0, 0))
    hl.box((0.5, 42, 0.5), (0, 0, -5.6), WHITE)                                     # string
    hl.child(Node('muzzle', (0, 0, 8)))
    write_model('sharpshooter', n['root'], glow=(0.5, 0.9, 1.0))


def make_bolt():
    """Shock's lightning bolt (card art and spell effect)."""
    root = Node('root')
    pts = [(0, 70), (-9, 52), (8, 36), (-7, 20), (3, 6)]
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        ln = math.hypot(x1 - x0, y1 - y0)
        ang = math.degrees(math.atan2(x1 - x0, y1 - y0))
        root.box((3.4, ln + 2, 3.4), ((x0 + x1) / 2, (y0 + y1) / 2, 0), GLOW, rot=(0, 0, -ang))
    root.ball(6, (3, 5, 0), GLOW, detail=1)
    write_model('bolt', root, glow=(0.55, 0.85, 1.0))


def make_giant():
    n = humanoid(hexc('d9a070'), (34, 26, 20), hexc('8c5a32'), 24, 11, hexc('463a34'), hexc('26201c'), 8.6,
                 22, 10, hexc('d9a070'), 6, -12, -12)
    body, head = n['body'], n['head']
    body.box((34.8, 5, 20.8), (0, 3, 0), TEAM)                                   # belt
    body.box((9, 7, 1), (0, 3, 10.6), GOLD)                                      # buckle
    body.box((6, 28, 0.8), (-6, 14, 10.4), BROWN_DARK, rot=(0, 0, -18))          # chest strap
    body.box((6, 28, 0.8), (-6, 14, -10.4), BROWN_DARK, rot=(0, 0, -18))
    head.ball(9.6, (0, 8, -3), ORANGE_HAIR)                                      # hair
    head.box((11, 8, 5), (0, 2.6, 7.6), ORANGE_HAIR)                             # beard
    head.box((11, 1.8, 1.8), (0, 9.6, 8), BROWN_DARK)                            # brow
    for side in ('l', 'r'):
        n['arm_' + side].cyl(6.4, 6.4, 5.5, (0, -19, 0), TEAM, sides=8)          # wristband
    write_model('giant', n['root'])


def make_rifleman():
    n = humanoid(SKIN, (17, 16, 11), TEAM, 16, 5, hexc('2e2a36'), BLACK, 6.6, 13, 4.5, TEAM, 2.6, -70, -65)
    body, head = n['body'], n['head']
    body.box((17.8, 9, 11.8), (0, -2, 0), TEAM)                                  # coat tails
    body.box((7, 5, 7.6), (0, 15.5, 0.4), CREAM)                                 # collar
    body.box((17.4, 2.4, 11.4), (0, 2, 0), BROWN_DARK)                           # belt
    for i in range(3):
        body.box((1.4, 1.4, 0.8), (0, 5 + i * 3.6, 5.8), GOLD)                   # buttons
    head.box((6.4, 1.3, 1.4), (0, 4.6, 6.4), BROWN_DARK)                         # moustache
    head.cyl(11.5, 11.5, 1.8, (0, 11.6, 0), BROWN_DARK, sides=3, a0=90)          # tricorn brim
    head.cyl(6.2, 5.2, 5.2, (0, 12.6, 0), BROWN_DARK, sides=8)                   # crown
    head.ball(2.6, (0, 17.4, -2.6), WHITE, detail=0, scale=(1, 1.4, 1))          # plume
    hr = n['hand_r']                                                             # musket
    hr.box((3, 4.4, 14), (0, -0.6, -5), BROWN)
    hr.box((1.9, 1.9, 28), (0, 1.2, 14), IRON)
    for z in (6, 15, 24):
        hr.box((2.6, 2.6, 1.2), (0, 1.2, z), GOLD)
    hr.child(Node('muzzle', (0, 1.2, 28.5)))
    flash = hr.child(Node('flash', (0, 1.2, 30)))
    flash.ball(4.4, (0, 0, 2), GLOW, detail=0)
    flash.cyl(2.8, 0, 12, (0, 0, 2), GLOW, sides=5, rot=(90, 0, 0))
    write_model('rifleman', n['root'], glow=(1.0, 0.8, 0.3))


def make_ironclad():
    n = humanoid(IRONCLAD_DARK, (22, 17, 14), IRONCLAD_BLUE, 17, 7, IRONCLAD_DARK, hexc('2e2418'), 7.4, 14, 7, IRONCLAD_BLUE, 4,
                 -15, -50)
    body, head = n['body'], n['head']
    body.box((11, 9, 1.2), (0, 10, 7.2), TEAM)                                   # chest emblem
    body.box((19, 23, 1.6), (0, 10, -7.8), TEAM)                                 # cape
    body.box((22.6, 3, 14.6), (0, 2, 0), IRONCLAD_DARK)
    for sx in (-1, 1):
        body.ball(7, (sx * 14.5, 15, 0), IRONCLAD_DARK, detail=1, scale=(1, 0.8, 1))
        head.box((2.4, 2.2, 1.2), (sx * 3.4, 7.8, 8.2), GLOW)                    # two eye slits
    head.ball(8.6, (0, 7, 0), IRONCLAD_BLUE)                                             # helmet
    head.box((1.8, 8, 12), (0, 15, -1), IRONCLAD_DARK)                           # crest fin
    hr = n['hand_r'].group((-42, 0, 0))
    hr.box((2.6, 2.6, 7), (0, 0, 0), IRONCLAD_DARK)
    hr.box((14, 2.8, 2.8), (0, 0, 4), IRONCLAD_DARK)
    hr.box((6.4, 1.8, 30), (0, 0, 20.5), hexc('8e9ac8'))
    hr.box((1.4, 2.2, 28), (0, 0, 20.5), GLOW)                                   # glowing edge
    write_model('ironclad', n['root'], glow=(0.3, 0.9, 1.0))


def make_bat():
    root = Node('root')
    body = root.child(Node('body', (0, 14, 0)))
    body.ball(8.6, (0, 0, 0), BAT_BLUE, scale=(1, 1.1, 1))
    body.ball(5.8, (0, -1.5, 5), BAT_LIGHT, detail=0)
    head = body.child(Node('head', (0, 9, 2)))
    head.ball(7.2, (0, 0, 0), BAT_BLUE)
    for sx in (-1, 1):
        head.ball(2.4, (sx * 3.2, 1.2, 6), hexc('ffe14a'), detail=0)
        head.ball(1.1, (sx * 3.2, 1.2, 8.1), BLACK, detail=0)
        head.cyl(2.2, 0, 7, (sx * 4.4, 5.4, -0.5), BLACK, sides=5, rot=(0, 0, -sx * 22))   # horns
        head.cyl(0.9, 0, 2.6, (sx * 1.6, -3.2, 6.4), WHITE, sides=4, rot=(180, 0, 0))       # fangs
    head.child(Node('muzzle', (0, -1.5, 8)))
    body.cyl(1.8, 0, 9, (0, -4, -6), BLACK, sides=5, rot=(-100, 0, 0))                       # tail
    for side, sx in (('l', 1), ('r', -1)):
        wing = body.child(Node('wing_' + side, (sx * 5, 4, -3)))
        wing.box((16, 0.7, 11), (sx * 9, 0, -1), TEAM, rot=(0, -sx * 14, 0))
        wing.box((16.5, 1.2, 1.4), (sx * 9, 0.2, 4), BLACK, rot=(0, -sx * 14, 0))
        arm = body.child(Node('arm_' + side, (sx * 8, -1, 3), (-55, 0, 0)))
        arm.cyl(1.7, 1.4, -7, (0, 0, 0), BAT_BLUE, sides=5)
        arm.ball(2.4, (0, -7, 0), BLACK, detail=0)
    write_model('bat', root)


# ── Towers ───────────────────────────────────────────────────────────────────


def crenellations(node, y, half, size, h, color):
    for x in (-half, 0, half):
        for z in (-half, 0, half):
            if (x, z) != (0, 0) and (abs(x) == half or abs(z) == half):
                node.box((size, h, size), (x, y + h / 2, z), color)


def make_tower():
    root = Node('root')
    root.frustum((68, 68), (56, 56), 26, (0, 0, 0), STONE_DARK)
    root.frustum((54, 54), (48, 48), 64, (0, 26, 0), STONE)
    for y in (42, 58, 74):
        root.box((55, 2.2, 55), (0, y, 0), STONE_DARK)
    root.box((52, 8, 52), (0, 70, 0), TEAM)
    root.frustum((50, 50), (66, 66), 9, (0, 88, 0), STONE_DARK)
    root.box((62, 3, 62), (0, 98.5, 0), STONE_LIGHT)
    crenellations(root, 100, 27, 10, 9, STONE)
    turret = root.child(Node('turret', (0, 100, 0)))
    turret.cyl(8, 5.5, 15, (0, 0, 0), TEAM, sides=8)                            # tabard
    turret.cyl(5.8, 5.8, 1.8, (0, 11, 0), IRON, sides=8)                        # belt
    turret.ball(4.6, (0, 19, 0), SKIN)
    turret.cyl(5.2, 5.6, 4.4, (0, 19.6, 0), IRON, sides=8)                      # helmet
    turret.ball(5.0, (0, 23.4, 0), IRON, detail=1)
    turret.box((1.2, 3.4, 5), (0, 27, 0), TEAM)                                 # crest
    xbow = turret.child(Node('crossbow', (0, 13, 5)))
    xbow.box((2.6, 2.6, 17), (0, 0, 5), BROWN)
    for sx in (-1, 1):
        xbow.box((13, 1.8, 2.2), (sx * 6, 0.4, 12.5), IRON, rot=(0, -sx * 14, 0))
    xbow.box((24, 0.5, 0.5), (0, 0.4, 8.8), WHITE)
    xbow.child(Node('muzzle', (0, 1.5, 17)))
    write_model('tower_small', root)


def make_castle():
    root = Node('root')
    root.frustum((104, 104), (90, 90), 30, (0, 0, 0), STONE_DARK)
    root.frustum((88, 88), (78, 78), 72, (0, 30, 0), STONE)
    for y in (48, 66, 84):
        root.box((90, 2.4, 90), (0, y, 0), STONE_DARK)
    root.box((84, 10, 84), (0, 78, 0), TEAM)
    root.frustum((80, 80), (104, 104), 10, (0, 102, 0), STONE_DARK)
    root.box((100, 3, 100), (0, 113.5, 0), STONE_LIGHT)
    crenellations(root, 115, 43, 14, 11, STONE)
    for sx in (-1, 1):                                                           # banners
        for sz in (-1, 1):
            root.box((13, 38, 1), (sx * 24, 74, sz * 40), TEAM)
            root.box((15, 3, 2), (sx * 24, 94, sz * 40), GOLD)
    for sx, side in ((-1, 'l'), (1, 'r')):                                       # wings with one cannon each
        root.box((32, 52, 100), (sx * 90, 26, 10), STONE)
        root.box((36, 4, 104), (sx * 90, 54, 10), STONE_DARK)
        root.box((36, 2.4, 104), (sx * 90, 58, 10), STONE_LIGHT)
        turret = root.child(Node('turret_' + side, (sx * 96, 59.5, 40)))
        turret.box((22, 6, 22), (0, 3, 0), IRON)
        cannon = turret.child(Node('cannon_' + side, (0, 14, 0)))
        cannon.cyl(8, 6.2, 34, (0, 0, -8), IRON, sides=10, rot=(90, 0, 0))
        cannon.cyl(7.7, 7.7, 3.6, (0, 0, 21), GOLD, sides=10, rot=(90, 0, 0))
        cannon.ball(8.4, (0, 0, -8), IRON)
        for k in (-1, 1):
            cannon.cyl(7, 7, 3.6, (k * 11, -5, 0), BROWN, sides=8, rot=(0, 0, 90))
        cannon.child(Node('muzzle_' + side, (0, 0, 28)))
        flash = cannon.child(Node('flash_' + side, (0, 0, 27)))
        flash.ball(8, (0, 0, 3), GLOW, detail=1)
        flash.cyl(5, 0, 20, (0, 0, 3), GLOW, sides=6, rot=(90, 0, 0))
    flag = root.child(Node('flag', (0, 115, 0)))                                 # banner on the keep
    flag.box((2.4, 52, 2.4), (0, 26, 0), IRON)
    flag.ball(3.4, (0, 53, 0), GOLD, detail=1)
    flag.box((26, 16, 1.2), (14, 40, 0), TEAM)
    flag.box((26, 3, 1.6), (14, 48.5, 0), GOLD)
    write_model('tower_castle', root)


def make_ruins():
    root = Node('root')
    root.cyl(40, 38, 1.2, (0, 0, 0), hexc('3b3a40'), sides=10)
    root.box((30, 12, 26), (-16, 6, 6), STONE_DARK, rot=(0, 15, 4))
    root.box((22, 18, 22), (16, 9, -8), STONE, rot=(6, -25, 0))
    root.box((16, 9, 14), (4, 4.5, 20), STONE, rot=(0, 40, -6))
    root.box((12, 8, 12), (-20, 4, -20), STONE_DARK, rot=(10, 20, 8))
    root.box((8, 5, 10), (24, 2.5, 18), STONE_LIGHT, rot=(0, -10, 14))
    root.box((4, 1.2, 28), (0, 14, 0), TEAM, rot=(10, 30, 8))                    # fallen banner
    write_model('ruins', root)


# ── Projectiles and effects ──────────────────────────────────────────────────


def make_arrow():
    root = Node('root')
    root.box((1, 1, 17), (0, 0, 0), BROWN)
    root.cyl(1.7, 0, 5, (0, 0, 8.5), IRON_LIGHT, sides=4, rot=(90, 0, 0))
    root.box((3.6, 0.4, 4.4), (0, 0, -7), WHITE)
    root.box((0.4, 3.6, 4.4), (0, 0, -7), WHITE)
    write_model('arrow', root)


def make_bullet():
    root = Node('root')
    root.ball(2.4, (0, 0, 0), GLOW, detail=1, scale=(1, 1, 2.2))
    write_model('bullet', root, glow=(1.0, 0.85, 0.3))


def make_cannonball():
    root = Node('root')
    root.ball(6.5, (0, 0, 0), hexc('2c2e36'))
    write_model('cannonball', root)


def make_orb():
    root = Node('root')
    root.ball(4, (0, 0, 0), GLOW, detail=1)
    write_model('orb', root, glow=(0.75, 0.35, 1.0))


def make_fireball():
    root = Node('root')
    root.ball(13, (0, 0, 0), GLOW, detail=1)
    for dx, dy, ln in ((0, 0, 34), (-7, 4, 24), (7, 3, 26), (-3, -7, 22), (4, -6, 20)):
        root.cyl(6, 0, ln, (dx, dy, -6), GLOW, sides=5, rot=(-90, 0, 0))
    write_model('fireball', root, glow=(1.0, 0.5, 0.1))


def make_blast():
    root = Node('root')
    root.ball(1, (0, 0, 0), GLOW, detail=1)
    write_model('blast', root, glow=(1.0, 0.55, 0.15))


if __name__ == '__main__':
    for fn in (make_knight, make_raider, make_archer, make_giant, make_rifleman, make_ironclad, make_bat,
               make_scamp, make_skeleton, make_slinger, make_sharpshooter, make_bolt,
               make_tower, make_castle, make_ruins,
               make_arrow, make_bullet, make_cannonball, make_orb, make_fireball, make_blast):
        fn()
