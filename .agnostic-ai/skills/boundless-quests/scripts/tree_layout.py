#!/usr/bin/env python3
"""Lay out Boundless: Quests categories as quest trees, from their dependencies.

    tree_layout.py PATH --category ID [--category ID ...] [--dry-run]
                   [--dx 64] [--dy 48] [--max-rows 4] [--no-bands]
                   [--no-labels] [--keep]

PATH: a questpack, questpacks folder or game folder. Edits files in place:
sets "layout": "tree" on each chosen category and writes tree_x / tree_y on
every quest in it, plus one tree_origin. Run with --dry-run first.

How the tree view (Boundless 12.1) draws: a node is 32 px, centred on
(tree_x, tree_y), +y is down; connectors follow `dependencies`; the view
opens centred on the tree_origin quest; sub-categories are not drawn.

Layout rules:
* Left to right: a quest goes at least one column right of every quest it
  depends on in the same tab (entry quests in column 0).
* One horizontal band per sub-category, in sub-category file order (quests
  without one first), stacked top to bottom with a 24 px gap. --no-bands
  puts everything in one band.
* In a band a quest takes the row of the quest it depends on when that cell
  is free, so spines are straight; otherwise the nearest free row. A column
  holds at most --max-rows quests per band; extra siblings spill right.
* Unless --no-labels, each sub-category band gets a text sticker with its
  name, 44 px above the band's first row. Earlier labels with the same text
  are replaced; other stickers are kept.
* tree_origin goes on the first entry quest (cleared on the others).
* --keep leaves quests that already have both coordinates where they are
  (and an existing tree_origin and the stickers), places the rest where a
  fresh layout would, and nudges them right until they clear kept nodes.
"""
import argparse
import re
import sys
sys.dont_write_bytecode = True
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import questpack as qp  # noqa: E402

LABEL_GAP = 24
LABEL_RISE = 44
NODE = 32
STYLE = re.compile(r"/[wrgbyoapxliehWRGBYOAPXLIEH]|&[0-9a-fk-orA-FK-OR]")


def prettify(raw):
    return " ".join(p.capitalize() for p in re.split(r"[_\-\s]+", raw) if p)


def plain(text):
    return STYLE.sub("", str(text or "")).strip()


def layout_category(book, cat, args):
    quests = book.quests_in(cat.id)
    if not quests:
        return None, f"category '{cat.id}' has no quests"
    by_id = {q.id: q for q in quests}
    in_deps = {q.id: [d for d in qp.deps(q) if d in by_id and d != q.id] for q in quests}

    kept = {}
    if args.keep:
        for q in quests:
            x, y = qp.as_int(q.data.get("tree_x")), qp.as_int(q.data.get("tree_y"))
            if x != -1 and y != -1:
                kept[q.id] = (x, y)

    # depth = longest in-tab dependency chain (cycle-safe)
    memo, active = {}, set()

    def depth(qid):
        if qid in memo:
            return memo[qid]
        if qid in active:
            return 0
        active.add(qid)
        memo[qid] = 1 + max((depth(d) for d in in_deps[qid]), default=-1)
        active.discard(qid)
        return memo[qid]

    for q in quests:
        depth(q.id)

    # bands
    band_of, band_order, labels = {}, [""], {"": ""}
    if not args.no_bands:
        for s in book.subcategories_for(cat.id):
            if s.id not in labels:
                band_order.append(s.id)
                labels[s.id] = plain(s.data.get("name")) or prettify(s.id)
        for q in quests:
            sid = qp.subcategory_of(q)
            if sid and sid not in labels:
                band_order.append(sid)
                labels[sid] = prettify(sid)
    for q in quests:
        band_of[q.id] = "" if args.no_bands else qp.subcategory_of(q)

    # place in cells
    order = sorted(quests, key=lambda q: (memo[q.id], band_order.index(band_of[q.id]), q.sort_key))
    # every quest is placed as in a fresh layout; --keep restores the kept
    # ones afterwards, so new quests land in their band's region
    col, row, used = {}, {}, {b: set() for b in band_order}
    for q in order:
        band = band_of[q.id]
        c = 1 + max((col[d] for d in in_deps[q.id] if d in col), default=-1)
        same_band = [d for d in in_deps[q.id] if d in row and band_of[d] == band]
        pref = row[same_band[0]] if same_band else 0
        rows = sorted(range(args.max_rows), key=lambda r: (abs(r - pref), r < pref))
        while True:
            free = [r for r in rows if (c, r) not in used[band]]
            if free:
                break
            c += 1
        col[q.id], row[q.id] = c, free[0]
        used[band].add((c, free[0]))

    # band tops
    tops, top = {}, 0
    for band in band_order:
        rows_used = [r for (_c, r) in used[band]]
        if not rows_used:
            continue
        tops[band] = top
        top += (max(rows_used) + 1) * args.dy + LABEL_GAP

    pos = {q.id: (col[q.id] * args.dx, tops[band_of[q.id]] + row[q.id] * args.dy) for q in order}
    pos.update(kept)

    # nudge new nodes off kept ones (and off each other after nudging)
    if kept:
        taken = list(kept.values())
        for q in order:
            if q.id in kept:
                continue
            x, y = pos[q.id]
            while any(abs(x - kx) < NODE + 16 and abs(y - ky) < NODE + 16 for kx, ky in taken):
                x += args.dx
            pos[q.id] = (x, y)
            taken.append((x, y))

    # origin
    origin = None
    if args.keep:
        origin = next((q.id for q in quests if q.id in kept and qp.as_bool(q.data.get("tree_origin"))), None)
    if origin is None:
        entries = [q for q in order if not in_deps[q.id]]
        origin = (entries or order)[0].id

    # stickers
    stickers = None  # --keep leaves hand-placed stickers alone
    if not args.no_labels and not args.no_bands and not kept:
        new = [{"type": "text", "value": labels[b], "x": -NODE // 2, "y": tops[b] - LABEL_RISE, "scale": 1.0}
               for b in band_order if b and b in tops]
        if new:
            names = {s["value"] for s in new}
            old = [s for s in (cat.data.get("stickers") or [])
                   if not (isinstance(s, dict) and str(s.get("type", "")).lower() == "text"
                           and plain(s.get("value")) in names)]
            stickers = old + new

    plan = {
        "category": cat, "quests": quests, "pos": pos, "origin": origin, "kept": kept,
        "band_of": band_of, "labels": labels, "stickers": stickers,
        "depth": memo,
    }
    return plan, None


def apply(plan, dry_run):
    changed = []
    cat = plan["category"]
    cdata = dict(cat.data)
    cdata["layout"] = "tree"
    if plan["stickers"] is not None:
        cdata["stickers"] = plan["stickers"]
    if cdata != cat.data:
        changed.append((cat.path, cdata))
    for q in plan["quests"]:
        d = dict(q.data)
        x, y = plan["pos"][q.id]
        d["tree_x"], d["tree_y"] = x, y
        if q.id == plan["origin"]:
            d["tree_origin"] = True
        elif "tree_origin" in d:
            d.pop("tree_origin")
        if d != q.data:
            changed.append((q.path, d))
    if not dry_run:
        for path, data in changed:
            qp.write_json(path, data)
    return changed


def describe(plan):
    lines = []
    cat = plan["category"]
    xs = [p[0] for p in plan["pos"].values()]
    ys = [p[1] for p in plan["pos"].values()]
    lines.append(f"category {cat.id}: {len(plan['quests'])} quests, "
                 f"x {min(xs)}..{max(xs)}, y {min(ys)}..{max(ys)}, origin {plan['origin']}")
    width = max(len(q.id) for q in plan["quests"])
    for q in sorted(plan["quests"], key=lambda q: (plan["pos"][q.id][1], plan["pos"][q.id][0])):
        x, y = plan["pos"][q.id]
        band = plan["labels"].get(plan["band_of"][q.id], "") or "-"
        flag = " kept" if q.id in plan["kept"] else ""
        flag += " origin" if q.id == plan["origin"] else ""
        deps = ", ".join(qp.deps(q)) or "-"
        lines.append(f"  {q.id:<{width}}  x={x:<5} y={y:<5} band={band:<16} deps={deps}{flag}")
    if plan["stickers"] is not None:
        for s in plan["stickers"]:
            if isinstance(s, dict) and s.get("type") == "text":
                lines.append(f"  sticker '{s.get('value')}' at {s.get('x')},{s.get('y')}")
    return "\n".join(lines)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("path")
    ap.add_argument("--category", action="append", required=True, help="category id (repeatable)")
    ap.add_argument("--dx", type=int, default=64, help="column spacing in px (default 64)")
    ap.add_argument("--dy", type=int, default=48, help="row spacing in px (default 48)")
    ap.add_argument("--max-rows", type=int, default=4, help="rows per column in one band (default 4)")
    ap.add_argument("--no-bands", action="store_true", help="ignore sub-categories: one band")
    ap.add_argument("--no-labels", action="store_true", help="don't write band label stickers")
    ap.add_argument("--keep", action="store_true", help="keep quests that already have coordinates")
    ap.add_argument("--dry-run", action="store_true", help="print the layout, write nothing")
    args = ap.parse_args(argv)
    if args.dx < 40 or args.dy < 40:
        ap.error("--dx and --dy below 40 make 32 px nodes touch")
    if args.max_rows < 1:
        ap.error("--max-rows must be at least 1")

    book = qp.load(args.path)
    if not book.packs:
        print(f"no questpack found under {args.path}", file=sys.stderr)
        return 2
    status = 0
    for cid in args.category:
        cat = book.categories.get(cid)
        if cat is None:
            print(f"unknown category '{cid}' (known: {', '.join(sorted(book.categories)) or 'none'})", file=sys.stderr)
            status = 1
            continue
        plan, err = layout_category(book, cat, args)
        if err:
            print(err, file=sys.stderr)
            status = 1
            continue
        print(describe(plan))
        changed = apply(plan, args.dry_run)
        verb = "would change" if args.dry_run else "changed"
        print(f"  {verb} {len(changed)} file(s)\n")
    return status


if __name__ == "__main__":
    sys.exit(main())
