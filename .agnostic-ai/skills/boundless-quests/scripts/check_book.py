#!/usr/bin/env python3
"""Check Boundless: Quests questpacks for structural, list and tree problems.

    check_book.py PATH [--category ID ...] [--quiet]

PATH: a questpack (holds boundless/pack.json), a config/boundless/questpacks
folder, a game/instance folder, or a folder of questpacks. All packs found are
checked together, because quest ids are global.

Errors (exit 1) are things the mod will get wrong: invalid JSON, missing or
duplicate ids, unknown dependencies (quest locked forever), cycles,
unreachable quests, a category locked by its own quest, non-numeric counts,
tag rewards, overlapping tree nodes.

Warnings are things players will notice: no objectives or rewards, list
order that disagrees with dependencies, unpadded sub-category files, missing
tree coordinates or origin, text style-code traps, built-in id collisions.

Item, entity and other registry ids are not checked: verify them against the
game (mod jars, JEI/EMI, or a data dump).
"""
import argparse
import re
import sys
sys.dont_write_bytecode = True
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import questpack as qp  # noqa: E402

BUILTIN_IDS = {
    "getting_started", "stone_age", "smelting", "first_night", "iron_age",
    "diamonds", "artisan", "trading", "enchanting", "the_nether", "fortress",
    "brew_master", "wither_bones", "trims", "eye_spy", "the_end",
    "shulker_storage", "skys_the_limit", "netherite", "treasure_hunter",
    "the_wither", "the_beacon", "ocean_monuments", "totem_of_undying",
    "hero_of_the_village",
}
OBJECTIVE_KEYS = ("collect", "submit", "kill", "achieve", "advancement", "effect",
                  "observe", "check", "biome", "dimension", "xp", "levelup_level", "field")
SHAPES = {"square", "rounded_square", "rounded-square", "circle", "diamond"}
ID_RE = re.compile(r"^[a-z0-9_]+$")
STYLE_TOKEN = re.compile(r"/([wrgbyoapxliehWRGBYOAPXLIEH])")
COMMAND_TRAP = re.compile(r"(?<![\w/])/(boundless|give|tp|gamemode|time|weather|kill|effect|summon|reload|spawnpoint|locate)\b")
AMP_TRAP = re.compile(r"[A-Za-z0-9]&[0-9a-fk-orA-FK-OR]")
PREFIX_RE = re.compile(r"^(\d+)[-_ ]")
NODE = 32


class Report:
    def __init__(self):
        self.items = []

    def error(self, where, msg):
        self.items.append(("ERROR", str(where), msg))

    def warn(self, where, msg):
        self.items.append(("WARN", str(where), msg))

    @property
    def errors(self):
        return sum(1 for level, _, _ in self.items if level == "ERROR")


def rel(path, packs):
    for pack in packs:
        try:
            return f"{pack.name}/{Path(path).relative_to(pack).as_posix()}"
        except ValueError:
            continue
    return str(path)


def is_number(value):
    if isinstance(value, bool):
        return False
    if isinstance(value, (int, float)):
        return True
    try:
        float(str(value))
        return True
    except ValueError:
        return False


def check_text(entry, where, rep):
    for key in ("name", "description"):
        text = entry.data.get(key)
        if not isinstance(text, str):
            continue
        styled = False  # a style code earlier in the text is still open
        for m in STYLE_TOKEN.finditer(text):
            is_reset = m.group(1).lower() == "x"
            if is_reset and styled:  # '/oCreate/x' closes an open style: intended
                styled = False
                continue
            styled = not is_reset
            before = text[m.start() - 1] if m.start() else " "
            if before.isalnum():
                snippet = text[max(0, m.start() - 6):m.end() + 4].strip()
                rep.warn(where, f"{key}: '{snippet}' has a style code glued to a word "
                                "(write 'and or', 'km per hour', or a space after the slash)")
        for m in COMMAND_TRAP.finditer(text):
            rep.warn(where, f"{key}: '/{m.group(1)}' is read as a style code; mention commands without the slash")
        if key == "description":
            for m in AMP_TRAP.finditer(text):
                rep.warn(where, f"description: '{text[max(0, m.start() - 6):m.end() + 6].strip()}' contains an "
                                "&-code (write 'R and D')")


def check_quest(q, book, rep, where):
    d = q.data
    if q.id == "all":
        rep.error(where, "quest id 'all' is reserved")
    elif not ID_RE.match(q.id):
        rep.warn(where, f"quest id '{q.id}' is not [a-z0-9_]; /boundless commands need quotes")
    if q.id in BUILTIN_IDS:
        rep.warn(where, f"id '{q.id}' replaces the built-in vanilla quest of the same id")
    if not d.get("name"):
        rep.warn(where, "no name")
    if not str(d.get("description") or "").strip():
        rep.warn(where, "no description")

    cat = q.category
    if not cat:
        rep.warn(where, "no category: the quest only shows in the All tab (default 'misc')")
    elif cat not in book.categories:
        rep.error(where, f"category '{cat}' has no category file: the quest only shows in the All tab")

    for dep in qp.deps(q):
        if dep == q.id:
            rep.error(where, "depends on itself")
        elif dep not in book.quests:
            if dep in BUILTIN_IDS:
                rep.warn(where, f"depends on built-in quest '{dep}': locked forever if the built-in pack is disabled")
            else:
                rep.error(where, f"unknown dependency '{dep}': the quest can never unlock")
        elif not qp.as_bool(d.get("optional")) and qp.as_bool(book.quests[dep].data.get("optional")):
            rep.warn(where, f"required quest depends on optional '{dep}', which players can reject")
    for dep in d.get("incompatible_dependencies") or []:
        if isinstance(dep, str) and dep not in book.quests:
            rep.warn(where, f"unknown incompatible dependency '{dep}'")

    comp = d.get("completion")
    targets = []
    if isinstance(comp, dict) and isinstance(comp.get("complete"), list):
        targets = comp["complete"]
    elif comp is not None:
        rep.warn(where, "completion is not {\"complete\": [...]} (legacy form; the editor rewrites it)")
        targets = comp if isinstance(comp, list) else comp.get("targets", []) if isinstance(comp, dict) else []
    if not targets:
        rep.warn(where, "no objectives: completes as soon as its dependencies are claimed")
    for i, t in enumerate(targets):
        if not isinstance(t, dict):
            rep.error(where, f"objective {i + 1} is not an object")
            continue
        kind = next((k for k in OBJECTIVE_KEYS if k in t), None)
        if kind is None and not any(k in t for k in ("item", "entity")):
            rep.warn(where, f"objective {i + 1} has no known kind ({', '.join(OBJECTIVE_KEYS)}); the mod drops it")
        if "count" in t and not is_number(t["count"]):
            rep.error(where, f"objective {i + 1}: non-numeric count stops the whole quest loading")

    reward = d.get("reward")
    if not isinstance(reward, dict) or not reward:
        rep.warn(where, "no reward")
    else:
        if "count" in reward and "exp" not in reward and "item" not in reward:
            rep.warn(where, "reward.count is the XP amount and does nothing without reward.exp")
        for item in reward.get("items") or []:
            iid = item.get("item") if isinstance(item, dict) else item
            if isinstance(iid, str) and iid.startswith("#"):
                rep.error(where, f"reward item '{iid}' is a tag; tag rewards are skipped")
        for cmd in reward.get("commands") or []:
            if isinstance(cmd, dict) and not cmd.get("title"):
                rep.warn(where, "command reward without a title")

    shape = d.get("tree_background")
    if shape and str(shape).lower() not in SHAPES:
        rep.warn(where, f"tree_background '{shape}' is not square, rounded_square, circle or diamond")
    check_text(q, where, rep)


def check_graph(book, rep, where_of):
    # cycles
    state, stack, cycles = {}, [], []

    def visit(qid):
        state[qid] = 1
        stack.append(qid)
        for dep in qp.deps(book.quests[qid]):
            if dep not in book.quests:
                continue
            if state.get(dep) == 1:
                cycles.append(stack[stack.index(dep):] + [dep])
            elif dep not in state:
                visit(dep)
        stack.pop()
        state[qid] = 2

    sys.setrecursionlimit(max(10000, len(book.quests) * 4))
    for qid in sorted(book.quests):
        if qid not in state:
            visit(qid)
    for cyc in cycles:
        rep.error(where_of(cyc[0]), "dependency cycle: " + " -> ".join(cyc))

    # reachability (every dependency must be claimable)
    reachable, changed = set(), True
    while changed:
        changed = False
        for qid, q in book.quests.items():
            if qid not in reachable and all(d in reachable for d in qp.deps(q)):
                reachable.add(qid)
                changed = True
    cat_lock = {cid: str(c.data.get("dependency") or "").strip() for cid, c in book.categories.items()}
    for qid in sorted(set(book.quests) - reachable):
        rep.error(where_of(qid), "unreachable: some dependency can never be claimed")
    for qid in sorted(reachable):
        lock = cat_lock.get(book.quests[qid].category)
        if lock and lock in book.quests and lock not in reachable:
            rep.error(where_of(qid), f"its tab is locked by unreachable quest '{lock}'")


def check_category(cat, book, rep, packs, only):
    where = rel(cat.path, packs)
    d = cat.data
    if cat.id == "all":
        rep.error(where, "category id 'all' is reserved for the All tab")
    quests = book.quests_in(cat.id)
    if not quests:
        rep.warn(where, "category has no quests")
        return
    lock = str(d.get("dependency") or "").strip()
    if lock:
        if lock not in book.quests:
            rep.warn(where, f"dependency '{lock}' is not a known quest: the tab is never locked")
        elif book.quests[lock].category.lower() == cat.id.lower():
            rep.error(where, f"dependency '{lock}' is inside this tab: the tab can never unlock")
    ids = {q.id for q in quests}
    entries = [q for q in quests if not any(dep in ids for dep in qp.deps(q))]
    if not entries:
        rep.error(where, "no entry quest: every quest depends on another quest in this tab")
    check_text(cat, where, rep)

    layout = str(d.get("layout") or "list").lower()
    if layout == "tree":
        check_tree(cat, quests, rep, packs)
    else:
        check_list(cat, quests, book, rep, packs)


def check_list(cat, quests, book, rep, packs):
    # quest listed above its own dependency (same group)
    pos = {q.id: i for i, q in enumerate(quests)}
    for q in quests:
        for dep in qp.deps(q):
            if dep in pos and pos[dep] > pos[q.id] and qp.subcategory_of(book.quests[dep]) == qp.subcategory_of(q):
                rep.warn(rel(q.path, packs), f"listed above its dependency '{dep}': renumber the files")
    unnumbered = [q for q in quests if not PREFIX_RE.match(q.path.name)]
    if unnumbered and len(quests) > 1:
        rep.warn(rel(cat.path, packs), f"{len(unnumbered)} quest file(s) without a number prefix "
                                       f"(list order is the file path), e.g. {unnumbered[0].path.name}")
    # sub-categories
    subs = book.subcategories_for(cat.id)
    known = {s.id for s in subs}
    used = {qp.subcategory_of(q) for q in quests} - {""}
    for sid in sorted(used - known):
        rep.warn(rel(cat.path, packs), f"sub-category '{sid}' has no file: an automatic header is used "
                                       "(typo, or add a sub-category file)")
    own = [s for s in subs if s.category]
    widths = {len(m.group(1)) for s in own if (m := PREFIX_RE.match(s.path.name))}
    if len(widths) > 1:
        rep.warn(rel(cat.path, packs), "sub-category file prefixes have different widths: zero-pad them (01-, 02-, 10-)")
    for s in own:
        if not PREFIX_RE.match(s.path.name):
            rep.warn(rel(s.path, packs), "sub-category file has no number prefix: groups are listed by file name")
    orders = [qp.as_int(s.data.get("order"), 0) for s in own]
    if any(b < a for a, b in zip(orders, orders[1:])):
        rep.warn(rel(cat.path, packs), "sub-category 'order' values disagree with the file-name order the list uses")


def check_tree(cat, quests, rep, packs):
    where = rel(cat.path, packs)
    missing = [q for q in quests
               if qp.as_int(q.data.get("tree_x")) == -1 or qp.as_int(q.data.get("tree_y")) == -1]
    if missing:
        rep.warn(where, f"{len(missing)} quest(s) without tree_x/tree_y fall into the automatic grid "
                        f"(e.g. {missing[0].id}); run tree_layout.py")
    origins = [q.id for q in quests if qp.as_bool(q.data.get("tree_origin"))]
    if not origins:
        rep.warn(where, "no tree_origin quest: the view opens on (0, 0)")
    elif len(origins) > 1:
        rep.warn(where, f"{len(origins)} tree_origin quests ({', '.join(origins)}); only one is used")
    placed = [(q, qp.as_int(q.data.get("tree_x")), qp.as_int(q.data.get("tree_y"))) for q in quests
              if q not in missing]
    for i, (a, ax, ay) in enumerate(placed):
        for b, bx, by in placed[i + 1:]:
            if abs(ax - bx) < NODE and abs(ay - by) < NODE:
                rep.error(rel(b.path, packs), f"tree node overlaps '{a.id}' ({ax},{ay} vs {bx},{by})")
            elif abs(ax - bx) < NODE + 8 and abs(ay - by) < NODE + 8:
                rep.warn(rel(b.path, packs), f"tree node nearly touches '{a.id}' (keep 48 px or more between centres)")
    if any(qp.subcategory_of(q) for q in quests):
        stickers = cat.data.get("stickers") or []
        if not any(isinstance(s, dict) and str(s.get("type", "")).lower() == "text" for s in stickers):
            rep.warn(where, "tree tab uses sub-categories but has no text stickers; groups are invisible in a tree")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("path", help="questpack, questpacks folder, or game folder")
    ap.add_argument("--category", action="append", default=[], help="only report on these categories (repeatable)")
    ap.add_argument("--quiet", action="store_true", help="print errors only")
    args = ap.parse_args(argv)

    book = qp.load(args.path)
    if not book.packs:
        print(f"no questpack found under {args.path}", file=sys.stderr)
        return 2
    rep = Report()
    packs = book.packs
    for path, msg in book.errors:
        rep.error(rel(path, packs), msg)
    for kind, xid, first, second in book.duplicates:
        rep.error(rel(second, packs), f"duplicate {kind} id '{xid}' (also in {rel(first, packs)}); one replaces the other")
    for pack in packs:
        if not (pack / "boundless" / "pack.json").is_file():
            rep.warn(pack.name, "no boundless/pack.json")

    only = {c.lower() for c in args.category}

    def in_scope(cat_id):
        return not only or cat_id.lower() in only

    for q in book.quests.values():
        if in_scope(q.category):
            check_quest(q, book, rep, rel(q.path, packs))
    for cat in book.categories.values():
        if in_scope(cat.id):
            check_category(cat, book, rep, packs, only)
    graph_rep = Report()
    check_graph(book, graph_rep, lambda qid: rel(book.quests[qid].path, packs))
    rep.items += [i for i in graph_rep.items
                  if not only or any(in_scope(q.category) for q in book.quests.values()
                                     if i[1] == rel(q.path, packs))]

    for level, where, msg in rep.items:
        if level == "ERROR" or not args.quiet:
            print(f"{level:5} {where}: {msg}")
    n_tree = sum(1 for c in book.categories.values() if str(c.data.get("layout") or "").lower() == "tree")
    print(f"\n{len(book.packs)} questpack(s), {len(book.categories)} categories ({n_tree} tree), "
          f"{len(book.subcategories)} sub-categories, {len(book.quests)} quests: "
          f"{rep.errors} error(s), {len(rep.items) - rep.errors} warning(s)")
    return 1 if rep.errors else 0


if __name__ == "__main__":
    sys.exit(main())
