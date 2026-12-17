#!/usr/bin/env python3
"""pmq - query Pack Master dumps for quest authoring, and validate questlines.

Stdlib only. Run `pmq.py <command> -h` for options.

Run selection: --run DIR, else $PACKMASTER_RUN, else the newest complete run
(one with manifest.json) under --root DIR(s) or ./packmaster_dumps,
./run/packmaster_dumps, ./run-server/packmaster_dumps.
"""
from __future__ import annotations

import argparse
import fnmatch
import heapq
import json
import math
import os
import re
import sys
from collections import Counter, defaultdict, deque
from functools import cached_property
from pathlib import Path

INF = float("inf")
FLUID = "fluid:"  # recipe_graph schema 2 prefixes fluid node ids
LOOT_FALLBACK_COST = 8.0
# Vanilla structures whose chest tables are not named after the structure id.
STRUCTURE_LOOT_ALIASES = {
    "minecraft:fortress": ["nether_bridge"], "minecraft:bastion_remnant": ["bastion_"],
    "minecraft:mansion": ["woodland_mansion"], "minecraft:jungle_pyramid": ["jungle_temple"],
    "minecraft:igloo": ["igloo_chest"], "minecraft:end_city": ["end_city_treasure"],
    "minecraft:mineshaft": ["abandoned_mineshaft"], "minecraft:mineshaft_mesa": ["abandoned_mineshaft"],
    "minecraft:stronghold": ["stronghold_"], "minecraft:trial_chambers": ["trial_chambers/"],
    "minecraft:trail_ruins": ["trail_ruins"], "minecraft:ocean_ruin_cold": ["underwater_ruin_", "ocean_ruin_cold"],
    "minecraft:ocean_ruin_warm": ["underwater_ruin_", "ocean_ruin_warm"],
    "minecraft:shipwreck": ["shipwreck_"], "minecraft:shipwreck_beached": ["shipwreck_"],
    "minecraft:ruined_portal": ["ruined_portal"], "minecraft:ruined_portal_desert": ["ruined_portal"],
    "minecraft:ruined_portal_jungle": ["ruined_portal"], "minecraft:ruined_portal_mountain": ["ruined_portal"],
    "minecraft:ruined_portal_nether": ["ruined_portal"], "minecraft:ruined_portal_ocean": ["ruined_portal"],
    "minecraft:ruined_portal_swamp": ["ruined_portal"],
    **{f"minecraft:village_{v}": ["village/"] for v in ("plains", "desert", "savanna", "snowy", "taiga")},
}
GATHERED_FLUIDS = {"fluid:minecraft:water", "fluid:minecraft:lava"}
DEFAULT_ROOTS = ["packmaster_dumps", "run/packmaster_dumps", "run-server/packmaster_dumps"]
OBJECTIVE_TYPES = {"acquire", "produce", "consume", "visit", "defeat", "complete", "custom"}
REWARD_TYPES = {"item", "experience", "command", "unlock_recipe", "custom"}
QUEST_KEYS = {"schema_version", "id", "title", "description", "completion",
              "objectives", "rewards", "metadata"}
ITEM_OBJECTIVES = {"acquire", "produce", "consume"}
NATURAL_BLOCK_CATEGORIES = {"plant", "ore", "coral"}
# Placed by surface rules / noise settings, which are not in configured_features.
VANILLA_SURFACE_BLOCKS = {f"minecraft:{b}" for b in (
    "stone deepslate bedrock dirt coarse_dirt grass_block podzol mycelium mud sand red_sand "
    "sandstone red_sandstone gravel clay snow_block powder_snow ice packed_ice terracotta "
    "white_terracotta orange_terracotta yellow_terracotta brown_terracotta red_terracotta "
    "light_gray_terracotta netherrack soul_sand soul_soil basalt blackstone crimson_nylium "
    "warped_nylium end_stone water lava calcite tuff").split()}
ASSEMBLY_TYPES = re.compile(r"crafting|stonecutting|smithing|application|deploying|assembly")


def die(msg: str, code: int = 2):
    print(f"pmq: {msg}", file=sys.stderr)
    sys.exit(code)


def jload(path: Path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        return None


# ---------------------------------------------------------------- run lookup

def find_runs(roots: list[str]) -> list[dict]:
    runs = []
    for root in roots:
        base = Path(root)
        if not base.is_dir():
            continue
        for pack in base.iterdir():
            if not pack.is_dir():
                continue
            for run in pack.iterdir():
                if not (run / "datasets").is_dir():
                    continue
                ds = sorted(p.name for p in (run / "datasets").iterdir() if p.is_dir())
                runs.append({
                    "path": str(run),
                    "pack_id": pack.name,
                    "run_id": run.name,
                    "complete": (run / "manifest.json").is_file(),
                    "has_quest_authoring": "quest_authoring" in ds,
                    "has_recipe_graph": "recipe_graph" in ds or "quest_authoring" in ds,
                    "datasets": len(ds),
                })
    runs.sort(key=lambda r: (r["complete"], r["has_recipe_graph"], r["run_id"]), reverse=True)
    return runs


def resolve_run(args) -> Path:
    if args.run:
        p = Path(args.run)
    elif os.environ.get("PACKMASTER_RUN"):
        p = Path(os.environ["PACKMASTER_RUN"])
    else:
        runs = find_runs(args.root or DEFAULT_ROOTS)
        if not runs:
            die("no Pack Master runs found; pass --run or --root, or run `/pm dump all` in-game")
        p = Path(runs[0]["path"])
    if p.name == "datasets":
        p = p.parent
    if not (p / "datasets").is_dir():
        die(f"{p} is not a Pack Master run directory (no datasets/)")
    if not (p / "manifest.json").is_file():
        print(f"pmq: warning: {p} has no manifest.json (incomplete or single-dataset run)",
              file=sys.stderr)
    return p


# ---------------------------------------------------------------- dump model

class Dump:
    def __init__(self, run: Path):
        self.run = run
        self.ds = run / "datasets"

    def load(self, rel: str):
        return jload(self.ds / rel)

    def _index(self, rel: str, key: str = "id") -> dict[str, dict]:
        data = self.load(rel) or {}
        return {e[key]: e for e in data.get("entries", []) if key in e}

    def has(self, rel: str) -> bool:
        return (self.ds / rel).exists()

    # registries / indexes
    @cached_property
    def items(self): return self._index("registries/items/index.json")
    @cached_property
    def blocks(self): return self._index("registries/blocks/index.json")
    @cached_property
    def entities(self): return self._index("registries/entities/index.json")
    @cached_property
    def fluids(self): return self._index("registries/fluids/index.json")
    @cached_property
    def mobs(self): return self._index("mobs/index.json")
    @cached_property
    def biomes(self): return self._index("biomes/index.json")
    @cached_property
    def dimensions(self): return self._index("dimensions/index.json")
    @cached_property
    def structures(self): return self._index("worldgen/structures/index.json")
    @cached_property
    def advancements(self): return self._index("advancements/index.json")
    @cached_property
    def loot_tables(self): return self._index("loot_tables/index.json")
    @cached_property
    def raw_recipes(self): return self._index("recipes/index.json")
    @cached_property
    def item_tags(self): return self._index("tags/items/index.json", "tag_id")
    @cached_property
    def entity_tags(self): return self._index("tags/entities/index.json", "tag_id")

    def tag_members(self, kind: str, tag: str) -> list[str]:
        idx = self.item_tags if kind == "items" else self.entity_tags
        e = idx.get(tag.lstrip("#"))
        if not e:
            return []
        data = self.load(f"tags/{kind}/{e['file_path']}") or {}
        return data.get("members", [])

    def item_detail(self, item: str) -> dict:
        e = self.items.get(item)
        if not e:
            return {}
        return self.load(f"registries/items/{e['by_mod_path']}") or {}

    def entry_detail(self, dataset: str, idx: dict, ident: str) -> dict:
        e = idx.get(ident)
        if not e:
            return {}
        rel = e.get("by_mod_path") or e.get("file_path")
        return (self.load(f"{dataset}/{rel}") or {}) if rel else {}

    def display_name(self, item: str) -> str | None:
        return self.item_detail(item).get("display_name")

    # recipe graph
    @cached_property
    def graph(self) -> dict:
        g = self.load("recipe_graph/recipe_graph.json") or self.load("quest_authoring/recipe_graph.json")
        if not g:
            die("run has no recipe_graph or quest_authoring dataset; run `/pm dump all` on a current build")
        return g

    @cached_property
    def schema(self) -> int:
        return int(self.graph.get("schema_version", 1))

    @cached_property
    def recipes(self) -> dict[str, dict]:
        recipes = {r["id"]: r for r in self.graph.get("recipes", [])}
        if self.schema >= 2:
            # Filling a bucket from / emptying it into the world is not a recipe;
            # model "empty <fluid>_bucket -> 1000 mB fluid" so bucketable fluids resolve.
            for fid in self.fluids:
                info = self.entry_detail("registries/fluids", self.fluids, fid)
                bucket = info.get("bucket_item")
                if info.get("is_source") and bucket and bucket != "minecraft:air":
                    rid = f"pmq:bucket/{fid}"
                    recipes[rid] = {"id": rid, "type": "pmq:bucket", "namespace": "pmq", "synthetic": True,
                                    "completeness": "complete", "stations": [], "unlocks": [],
                                    "inputs": [{"alternatives": [bucket], "count": 1, "kind": "item"}],
                                    "outputs": [{"item": FLUID + fid, "count": 1000, "chance": 1.0,
                                                 "kind": "fluid"}]}
        return recipes

    @cached_property
    def _outputs(self) -> tuple[dict, dict, dict]:
        """(producers, byproduct_of, yields). A recipe *produces* an item when it
        is the recipe's first output or yields >= 0.5 per craft on average;
        smaller chance outputs are byproducts and are not treated as a source."""
        producers, byproducts, yields = defaultdict(list), defaultdict(list), {}
        for r in self.recipes.values():
            per_item: dict[str, float] = {}
            for o in r.get("outputs", []):
                per_item[o["item"]] = per_item.get(o["item"], 0) + o.get("count", 1) * o.get("chance", 1.0)
            first = (r.get("outputs") or [{}])[0].get("item")
            for item, expected in per_item.items():
                yields[(r["id"], item)] = expected
                (producers if item == first or expected >= 0.5 else byproducts)[item].append(r["id"])
        return producers, byproducts, yields

    @property
    def producers(self) -> dict[str, list[str]]:
        return self._outputs[0]

    @property
    def byproduct_of(self) -> dict[str, list[str]]:
        return self._outputs[1]

    def yield_of(self, rid: str, item: str) -> float:
        """Average amount of `item` one craft of `rid` yields (count x chance)."""
        return self._outputs[2].get((rid, item), 0.0)

    @cached_property
    def station_users(self) -> dict[str, list[str]]:
        out = defaultdict(list)
        for r in self.recipes.values():
            for st in r.get("stations", []):
                out[st].append(r["id"])
        return out

    @cached_property
    def consumers(self) -> dict[str, list[str]]:
        out = defaultdict(set)
        for r in self.recipes.values():
            for g in r.get("inputs", []):
                for alt in g.get("alternatives", []):
                    out[alt].add(r["id"])
        return {k: sorted(v) for k, v in out.items()}

    @cached_property
    def cycle_items(self) -> set[str]:
        prog = self.graph.get("progression") or {}
        cycles = prog.get("cycles")
        if cycles is None:
            vr = self.load("quest_authoring/validation_report.json") or {}
            cycles = [d["cycle"] for d in vr.get("diagnostics", []) if d.get("code") == "RECIPE_DEPENDENCY_CYCLE"]
        return {i for c in cycles for i in c}

    @cached_property
    def tiers(self) -> dict[str, dict]:
        prog = self.graph.get("progression") or {}
        rows = prog.get("assignments") or self.graph.get("progression_tiers") or []
        return {a.get("item"): a for a in rows if isinstance(a, dict) and a.get("item")}

    # non-recipe sources
    @cached_property
    def loot_files(self) -> dict[str, Path]:
        out = {}
        base = self.ds / "loot_tables" / "by_path"
        if base.is_dir():
            for f in base.rglob("*.json"):
                t = jload(f) or {}
                if t.get("id"):
                    out[t["id"]] = f
        return out

    def loot_table(self, tid: str) -> dict:
        f = self.loot_files.get(tid)
        return (jload(f) or {}) if f else {}

    @cached_property
    def loot_sources(self) -> dict[str, list[dict]]:
        """item -> [{table, table_type, conditional, chance, count, conditions}].
        `chance` ~ probability the item appears at least once per roll set
        (weight share over the pool's average rolls), ignoring conditions."""
        out = defaultdict(list)
        for tid in self.loot_files:
            t = self.loot_table(tid)
            ttype = t.get("loot_table_type", "")
            for pool in summarize_loot(t, self)["pools"]:
                for e in _flatten_loot(pool["entries"]):
                    if e["kind"] not in ("item", "tag"):
                        continue
                    members = [e["name"]] if e["kind"] == "item" else self.tag_members("items", e["name"])
                    p_open = 1 - (1 - e["share"]) ** max(pool["rolls_avg"], 0)
                    restrictive = pool["restrictive"] or e["restrictive"]
                    for m in members:
                        out[m].append({"table": tid, "table_type": ttype, "conditional": restrictive,
                                       "chance": round(p_open, 4), "count": e["count"],
                                       "conditions": pool["conditions"] + e["conditions"]})
        return out

    @cached_property
    def loot_parents(self) -> dict[str, list[str]]:
        """table -> tables that roll it as a nested loot_table entry."""
        out = defaultdict(list)
        for tid in self.loot_files:
            for pool in summarize_loot(self.loot_table(tid), self)["pools"]:
                for e in _flatten_loot(pool["entries"]):
                    if e["kind"] == "table":
                        out[e["name"]].append(tid)
        return out

    @cached_property
    def trade_sources(self) -> dict[str, list[dict]]:
        out = defaultdict(list)
        base = self.ds / "villager_trades" / "by_profession"
        if not base.is_dir():
            return out
        for f in base.rglob("*.json"):
            d = jload(f) or {}
            for t in d.get("trades", []):
                res = (t.get("result") or {}).get("item")
                if res:
                    out[res].append({"profession": d.get("profession"), "level": d.get("level"),
                                     "cost": [f"{c['count']}x {c['item']}" for c in (t.get("cost_a"), t.get("cost_b"))
                                              if c and c.get("item") not in (None, "minecraft:air") and c.get("count")]})
        return out

    @cached_property
    def worldgen_blocks(self) -> set[str]:
        """Block ids referenced by configured features (ores, trees, rocks...)."""
        rx = re.compile(r'"Name":\s*"([a-z0-9_.-]+:[a-z0-9_./-]+)"')
        out = set()
        base = self.ds / "worldgen" / "configured_features"
        if base.is_dir():
            for f in base.rglob("*.json"):
                out.update(rx.findall(f.read_text(encoding="utf-8", errors="ignore")))
        return out

    def is_natural_block(self, block: str, dropped: str) -> bool:
        """Heuristic: is this block found in the world (so breaking it is a source)?"""
        if block in self.worldgen_blocks or block in VANILLA_SURFACE_BLOCKS:
            return True
        if (self.blocks.get(block) or {}).get("category") in NATURAL_BLOCK_CATEGORIES:
            return True  # crops, flowers, ores
        if block == dropped:
            return False  # a placed block dropping itself is not a source
        # e.g. Create's encased shafts drop a shaft, but are made in-world from one
        return not self.producers.get(block) and not self.producers.get(dropped)

    def is_assembled(self, item: str) -> bool:
        """True if some crafting/assembly-style recipe makes this item (so a block
        of it in the world was most likely placed, not generated)."""
        return any(ASSEMBLY_TYPES.search(self.recipes[r]["type"]) for r in self.producers.get(item, []))

    @cached_property
    def gatherable(self) -> set[str]:
        """Heuristic: items an unconditional block loot entry drops, where the
        block is world-generated or not itself crafted (i.e. obtainable by mining)."""
        out = set()
        for item, srcs in self.loot_sources.items():
            for src in srcs:
                if not src["table_type"].endswith("block") or src["conditional"]:
                    continue
                ns, path = (src["table"].split(":", 1) + [""])[:2] if ":" in src["table"] else ("minecraft", src["table"])
                block = f"{ns}:{path.removeprefix('blocks/')}"
                if self.is_natural_block(block, item):
                    out.add(item)
                    break
        out |= GATHERED_FLUIDS
        # In-world conversions that are not recipes: stripping a log/wood with an axe.
        for item in self.items:
            ns, _, path = item.partition(":")
            if path.startswith("stripped_") and f"{ns}:{path.removeprefix('stripped_')}" in out:
                out.add(item)
        return out

    def acquisition_loot(self, item: str) -> list[dict]:
        """Loot sources that are a way to *get* the item: drops of crafted/placed
        blocks (a block dropping itself, an encased shaft dropping its shaft)
        are excluded."""
        out = []
        for src in self.loot_sources.get(item, []):
            if src["table_type"].endswith("block"):
                ns, _, path = src["table"].partition(":")
                if not self.is_natural_block(f"{ns}:{path.removeprefix('blocks/')}", item):
                    continue
            out.append(src)
        return out

    def base_kind(self, item: str) -> str | None:
        if item in self.gatherable:
            return "gathered"
        if self.acquisition_loot(item):
            return "loot"
        if self.trade_sources.get(item):
            return "trade"
        return None

    @cached_property
    def costs(self) -> dict[str, tuple[float, str | None]]:
        """Cheapest way to obtain every item: {item: (cost, recipe id or None)}.

        AND/OR shortest path (Knuth's generalization of Dijkstra): a recipe's
        cost is its penalty + the max over input groups of the cheapest
        alternative, so cost ~ number of processing steps. Mined items cost 0;
        uncraftable loot/trade/mob-drop items 2; unknown-source items 2.5;
        craftable items that also appear in loot/trades are capped at
        LOOT_FALLBACK_COST. A recipe's stations (machines) are AND requirements
        like its inputs. Unreachable (purely cyclic) items are absent.
        """
        best: dict[str, tuple[float, str | None]] = {}
        for item in set(self.items) | set(self.producers) | set(self.consumers):
            if item in self.gatherable:
                best[item] = (0.0, None)
            elif not [r for r in self.producers.get(item, []) if item not in _inputs_flat(self.recipes[r])]:
                best[item] = (2.0 if self.base_kind(item) else 2.5, None)
            elif self.base_kind(item):
                # Craftable but also found as loot/trade: fall back to that only
                # when every recipe route is very deep or cyclic.
                best[item] = (LOOT_FALLBACK_COST, None)

        rgroups, uses = {}, defaultdict(list)
        for rid, r in self.recipes.items():
            groups = [g for g in requirement_groups(r) if g["alternatives"]]
            penalty = (1 + 0.05 * len(groups)
                       + (3 if not r.get("inputs") else 0)        # inputs not recorded
                       + (0.5 if uncertain(r) else 0)
                       + (0 if r["type"].startswith("minecraft:") else 0.2))
            rgroups[rid] = (len(groups), penalty)
            for gi, g in enumerate(groups):
                for alt in set(g["alternatives"]):
                    uses[alt].append((rid, gi))
        remaining = {rid: n for rid, (n, _) in rgroups.items()}
        gmax: dict[str, float] = defaultdict(float)
        done_groups: set = set()
        heap = [(c, i) for i, (c, _) in best.items()]
        heapq.heapify(heap)

        def offer(rid):
            r = self.recipes[rid]
            c = rgroups[rid][1] + gmax[rid]
            ins = _inputs_flat(r)
            for it in {o["item"] for o in r.get("outputs", [])}:
                if rid not in self.producers.get(it, ()):
                    continue  # chance byproduct
                if it not in ins and c < best.get(it, (INF, None))[0]:
                    best[it] = (c, rid)
                    heapq.heappush(heap, (c, it))

        for rid, (n, _) in rgroups.items():
            if n == 0:
                offer(rid)
        final: set = set()
        while heap:
            c, it = heapq.heappop(heap)
            if it in final or c > best[it][0]:
                continue
            final.add(it)
            for rid, gi in uses.get(it, ()):
                if (rid, gi) in done_groups:
                    continue
                done_groups.add((rid, gi))
                gmax[rid] = max(gmax[rid], c)
                remaining[rid] -= 1
                if remaining[rid] == 0:
                    offer(rid)
        return best

    def best_recipe(self, item: str) -> tuple[float, str | None]:
        return self.costs.get(item, (INF, None))

    def item_cost(self, item: str) -> float:
        return self.best_recipe(item)[0]

    # world / progression data
    def advancement(self, aid: str) -> dict:
        ns, _, path = aid.partition(":")
        return self.load(f"advancements/{ns}/{path}.json") or {}

    @cached_property
    def biome_spawns(self) -> dict[str, list[dict]]:
        """entity -> [{biome, category, weight, group}] from biome spawn tables."""
        out = defaultdict(list)
        for bid in self.biomes:
            info = self.entry_detail("biomes", self.biomes, bid)
            for cat, rows in (info.get("mob_spawns") or {}).items():
                if not isinstance(rows, list):
                    continue
                for r in rows:
                    if r.get("entity"):
                        out[r["entity"]].append({"biome": bid, "category": cat, "weight": r.get("weight"),
                                                 "group": f"{r.get('min_count')}-{r.get('max_count')}"})
        return out

    def structure_info(self, sid: str) -> dict:
        ns, _, path = sid.partition(":")
        return self.load(f"worldgen/structures/{ns}/{path}.json") or {}

    @cached_property
    def structure_spawns(self) -> dict[str, list[str]]:
        """entity -> structures whose spawn_overrides add it."""
        out = defaultdict(list)
        for sid in self.structures:
            raw = self.structure_info(sid).get("raw_data") or {}
            for cat in (raw.get("spawn_overrides") or {}).values():
                for sp in (cat or {}).get("spawns", []):
                    if sp.get("type"):
                        out[sp["type"]].append(sid)
        return out

    def structure_loot(self, sid: str) -> list[str]:
        """Heuristic: chest/archaeology loot tables that belong to a structure."""
        ns, _, path = sid.partition(":")
        keys = STRUCTURE_LOOT_ALIASES.get(sid) or [re.sub(r"_(plains|desert|savanna|snowy|taiga)$", "", path)]
        out = []
        for tid, e in self.loot_tables.items():
            if e.get("type") not in ("chests", "archaeology") or not tid.startswith(ns + ":"):
                continue
            tpath = tid.split(":", 1)[1]
            if any(tpath.startswith(f"chests/{k}") or tpath.startswith(f"archaeology/{k}") for k in keys):
                out.append(tid)
        return sorted(out)

    def sources(self, item: str) -> dict:
        return {"recipes": self.producers.get(item, []),
                "byproduct_of": self.byproduct_of.get(item, []),
                "loot": self.acquisition_loot(item),
                "trades": self.trade_sources.get(item, [])}

    def obtainable(self, item: str) -> bool:
        s = self.sources(item)
        return bool(s["recipes"] or s["loot"] or s["trades"] or item in self.gatherable)


# Conditions that don't meaningfully gate a drop for quest purposes.
BENIGN_LOOT_CONDITIONS = {"minecraft:survives_explosion",
                          "minecraft:block_state_property"}  # e.g. "crop is fully grown"


def _restrictive(conditions) -> bool:
    return any(c.get("condition") not in BENIGN_LOOT_CONDITIONS for c in conditions or [])


LOOT_CONDITION_LABELS = {
    "minecraft:killed_by_player": "player kill",
    "minecraft:match_tool": "specific tool (silk touch/shears)",
    "neoforge:can_item_perform_ability": "tool ability (e.g. shears)",
    "minecraft:table_bonus": "fortune-scaled chance",
    "minecraft:random_chance_with_enchanted_bonus": "looting-scaled chance",
    "minecraft:entity_properties": "entity state (e.g. on fire)",
    "minecraft:location_check": "location",
    "minecraft:damage_source_properties": "damage source",
    "minecraft:inverted": "not(...)",
    "minecraft:any_of": "any of(...)",
    "minecraft:weather_check": "weather",
}


def _num_range(v) -> tuple:
    """Number provider -> (min, max)."""
    if isinstance(v, (int, float)):
        return (v, v)
    if isinstance(v, dict):
        t = v.get("type", "")
        if "uniform" in t:
            return (_num_range(v.get("min"))[0], _num_range(v.get("max"))[1])
        if "binomial" in t:
            return (0, _num_range(v.get("n"))[1])
        if "constant" in t or "value" in v:
            return (v.get("value"),) * 2
    return (None, None)


def _range_text(r) -> str:
    lo, hi = r
    if lo is None:
        return "?"
    f = lambda x: str(int(x)) if float(x).is_integer() else f"{x:g}"
    return f(lo) if lo == hi else f"{f(lo)}-{f(hi)}"


def _conditions_text(conds) -> list[str]:
    out = []
    for c in conds or []:
        t = c.get("condition", "")
        if t in BENIGN_LOOT_CONDITIONS:
            continue
        if t == "minecraft:random_chance":
            out.append(f"{_range_text(_num_range(c.get('chance')))} chance")
        else:
            out.append(LOOT_CONDITION_LABELS.get(t, t))
    return out


def _count_text(functions) -> str:
    count, bonus = "1", []
    for fn in functions or []:
        f = fn.get("function", "")
        if f == "minecraft:set_count":
            count = _range_text(_num_range(fn.get("count")))
        elif f in ("minecraft:apply_bonus",):
            bonus.append("fortune")
        elif f in ("minecraft:enchanted_count_increase", "minecraft:looting_enchant"):
            bonus.append("looting")
    return count + (f" (+{'/'.join(bonus)})" if bonus else "")


def summarize_loot(table: dict, d: "Dump | None" = None) -> dict:
    """Loot table -> {pools: [{rolls, rolls_avg, conditions, restrictive, entries}]}.
    Entry: {kind: item|tag|table|empty|group, name, share, count, conditions,
    restrictive, children}. `share` = weight / pool total weight (per roll)."""
    pools = []
    for pool in table.get("pools", []):
        rr = _num_range(pool.get("rolls", 1))
        avg = ((rr[0] or 0) + (rr[1] or 0)) / 2 if rr[0] is not None else 1
        top = pool.get("entries", [])
        total = sum(e.get("weight", 1) for e in top) or 1

        def conv(e, share, inherited):
            t = e.get("type", "").split(":")[-1]
            kind = {"item": "item", "tag": "tag", "loot_table": "table", "empty": "empty"}.get(t, "group")
            name = e.get("name") or (e.get("value") if isinstance(e.get("value"), str) else None)
            restrictive = inherited or _restrictive(e.get("conditions"))
            return {"kind": kind, "name": name, "type": e.get("type"), "share": share,
                    "count": _count_text(e.get("functions")),
                    "conditions": _conditions_text(e.get("conditions")), "restrictive": restrictive,
                    "children": [conv(c, share, restrictive) for c in e.get("children", [])]}
        pools.append({"rolls": _range_text(rr), "rolls_avg": avg,
                      "conditions": _conditions_text(pool.get("conditions")),
                      "restrictive": _restrictive(pool.get("conditions")),
                      "entries": [conv(e, e.get("weight", 1) / total, False) for e in top]})
    return {"id": table.get("id"), "type": table.get("loot_table_type"), "pools": pools}


def _flatten_loot(entries):
    for e in entries:
        yield e
        yield from _flatten_loot(e["children"])


def _loot_lines(summary: dict, d: "Dump", indent: str = "  ") -> list[str]:
    lines = []
    for i, pool in enumerate(summary["pools"]):
        cond = f"  [{', '.join(pool['conditions'])}]" if pool["conditions"] else ""
        lines.append(f"{indent}pool {i + 1}: {pool['rolls']} roll(s){cond}")

        def show(e, depth):
            pad = indent + "  " * (depth + 1)
            cond = f"  [{', '.join(e['conditions'])}]" if e["conditions"] else ""
            share = f"{e['share']:.0%}/roll" if depth == 0 else "alt"
            if e["kind"] == "item":
                nm = d.display_name(e["name"]) or ""
                lines.append(f"{pad}{share:>9}  {e['count']}x {e['name']} {nm}{cond}".rstrip())
            elif e["kind"] == "tag":
                lines.append(f"{pad}{share:>9}  {e['count']}x #{e['name']}{cond}")
            elif e["kind"] == "table":
                lines.append(f"{pad}{share:>9}  -> loot table {e['name']}{cond}")
            elif e["kind"] == "empty":
                lines.append(f"{pad}{share:>9}  (nothing){cond}")
            else:
                lines.append(f"{pad}{share:>9}  {e['type']} (first matching of:){cond}")
            for c in e["children"]:
                show(c, depth + 1)
        for e in pool["entries"]:
            show(e, 0)
    return lines


def parse_loot_ref(v) -> str | None:
    """'ResourceKey[minecraft:loot_table / minecraft:entities/blaze]' or a plain id."""
    if not v:
        return None
    m = re.search(r"/\s*([a-z0-9_.-]+:[a-z0-9_./-]+)\]", v)
    return m.group(1) if m else v


# ---------------------------------------------------------------- helpers

def uncertain(recipe: dict) -> str | None:
    """Why a recipe's inputs can't be fully trusted, or None.

    recipe_graph schema 1 marked every shaped recipe with a blank grid slot
    'partial'; those blanks (empty group, no tag) are harmless and ignored.
    Schema 2 skips blanks, so 'partial' there is always meaningful."""
    if recipe.get("completeness") == "opaque":
        return "opaque"
    if not recipe.get("inputs"):
        return "inputs not recorded"
    if not recipe.get("outputs"):
        return "partial: no output"
    if any(not g.get("alternatives") and g.get("tag") for g in recipe["inputs"]):
        return "partial: empty tag"
    blanks = any(not g.get("alternatives") and not g.get("tag") for g in recipe["inputs"])
    if recipe.get("completeness") == "partial" and not blanks:
        return "partial"
    return None


def is_fluid(node: str) -> bool:
    return node.startswith(FLUID)


def fmt_amount(count, node: str) -> str:
    return f"{count} mB {node}" if is_fluid(node) else f"{count}x {node}"


def requirement_groups(recipe: dict) -> list[dict]:
    """Input groups plus one single-alternative group per required station."""
    return aggregate_inputs(recipe) + [{"tag": None, "alternatives": [st], "count": 1, "station": True}
                                       for st in recipe.get("stations", [])]


def aggregate_inputs(recipe: dict) -> list[dict]:
    """Collapse identical AND groups (shaped slots) into counted groups."""
    agg: dict[tuple, dict] = {}
    for g in recipe.get("inputs", []):
        alts = tuple(dict.fromkeys(g.get("alternatives", [])))  # dedupe, keep tag order
        # A fluid tag lists both source and flowing forms; the source is what moves.
        alts = tuple(a for a in alts if not (a.startswith(FLUID) and ":flowing_" in a
                                             and a.replace(":flowing_", ":", 1) in alts)) or alts
        if not alts and not g.get("tag"):
            continue  # blank shaped-grid slot
        key = (g.get("tag"), alts)
        if key not in agg:
            agg[key] = {"tag": g.get("tag"), "alternatives": list(alts), "count": 0}
        agg[key]["count"] += g.get("count", 1)
    return list(agg.values())


def fmt_group(g: dict, limit: int = 4) -> str:
    if g.get("tag"):
        body = f"#{g['tag']}"
    elif len(g["alternatives"]) == 1:
        body = g["alternatives"][0]
    else:
        alts = g["alternatives"]
        body = " | ".join(alts[:limit]) + (f" | …(+{len(alts) - limit})" if len(alts) > limit else "")
        body = f"({body})"
    if not g["alternatives"] and g.get("tag"):
        body += " [no members]"
    first = (g["alternatives"] or [g.get("tag") or ""])[0]
    return f"{g['count']} mB {body}" if is_fluid(first) or is_fluid(g.get("tag") or "") else f"{g['count']}x {body}"


def fmt_stations(r: dict) -> str:
    return f" @ {', '.join(r['stations'])}" if r.get("stations") else ""


def fmt_output(o: dict) -> str:
    ch = o.get("chance", 1.0)
    return fmt_amount(o["count"], o["item"]) + (f" ({ch:.0%})" if ch < 1 else "")


def fmt_recipe(d: Dump, rid: str) -> str:
    r = d.recipes[rid]
    outs = ", ".join(fmt_output(o) for o in r.get("outputs", []))
    ins = ", ".join(fmt_group(g) for g in aggregate_inputs(r)) or "(no inputs)"
    flag = f" [{uncertain(r)}]" if uncertain(r) else ""
    return f"{rid} <{r['type']}{fmt_stations(r)}>{flag}: {ins} -> {outs}"


def emit(args, data, text_fn):
    if args.json:
        json.dump(data, sys.stdout, indent=2, default=list)
        print()
    else:
        text_fn(data)


# ---------------------------------------------------------------- commands

def cmd_runs(args):
    runs = find_runs(args.root or DEFAULT_ROOTS)

    def text(rs):
        if not rs:
            print("no runs found")
        for r in rs:
            tags = [t for t, ok in (("complete", r["complete"]), ("quest_authoring", r["has_quest_authoring"])) if ok]
            print(f"{r['path']}  datasets={r['datasets']}  {' '.join(tags) or 'INCOMPLETE'}")
    emit(args, runs, text)


def cmd_summary(args):
    d = Dump(resolve_run(args))
    manifest = jload(d.run / "manifest.json") or {}
    modlist = jload(d.run / "modlist.json") or {}
    vr = d.load("quest_authoring/validation_report.json") or {}
    ns_items = Counter(e["namespace"] for e in d.items.values())
    ns_recipes = Counter(r["namespace"] for r in d.recipes.values())
    data = {
        "run": str(d.run),
        "pack_id": manifest.get("pack_id"), "run_id": manifest.get("run_id"),
        "mc_version": manifest.get("mc_version"), "mod_count": manifest.get("mod_count"),
        "mods": [f"{m['modid']} {m.get('version', '')}".strip() for m in modlist.get("mods", [])],
        "items_by_namespace": dict(ns_items.most_common()),
        "recipes_by_namespace": dict(ns_recipes.most_common()),
        "recipe_types": dict(Counter(r["type"] for r in d.recipes.values()).most_common()),
        "graph": vr.get("summary") or {"recipe_count": len(d.recipes)},
        "recipe_graph_schema": d.schema,
        "fluid_nodes": sorted({n for n in set(d.producers) | set(d.consumers) if is_fluid(n)}),
        "stations": dict(Counter({st: len(rs) for st, rs in d.station_users.items()}).most_common()),
        "tier_assignments": len(d.tiers),
        "bosses": [k for k, v in d.mobs.items() if v.get("category") == "boss"],
        "dimensions": sorted(d.dimensions),
        "structures_dumped": bool(d.structures),
        "quest_schema_version": (d.load("quest_authoring/quest.schema.json") or {})
        .get("properties", {}).get("schema_version", {}).get("maximum"),
    }

    def text(x):
        print(f"run {x['run']}  (pack {x['pack_id']}, MC {x['mc_version']}, {x['mod_count']} mods)")
        print("mods:", ", ".join(x["mods"]))
        print("items by namespace:", ", ".join(f"{k}={v}" for k, v in x["items_by_namespace"].items()))
        print("recipes by namespace:", ", ".join(f"{k}={v}" for k, v in x["recipes_by_namespace"].items()))
        print("recipe types:", ", ".join(f"{k}={v}" for k, v in x["recipe_types"].items()))
        print(f"graph diagnostics (recipe_graph schema {x['recipe_graph_schema']}):", json.dumps(x["graph"]))
        if x["recipe_graph_schema"] < 2:
            print("  old schema: no fluids, chances or stations; repeated slots unmerged. Re-dump with a current build.")
        print("stations (machines recipes need):",
              ", ".join(f"{k}={v}" for k, v in x["stations"].items()) or "-")
        print("fluids in recipes:", ", ".join(x["fluid_nodes"]) or "-")
        print("tier assignments:", x["tier_assignments"] or "none (configure [progression] in packmaster.toml)")
        print("bosses:", ", ".join(x["bosses"]) or "-")
        print("dimensions:", ", ".join(x["dimensions"]))
        if not x["structures_dumped"]:
            print("structures: not in this run (structure targets cannot be verified)")
    emit(args, data, text)


def cmd_find(args):
    d = Dump(resolve_run(args))
    pools = {"item": d.items, "block": d.blocks, "entity": d.entities, "fluid": d.fluids,
             "biome": d.biomes, "dimension": d.dimensions, "structure": d.structures,
             "advancement": d.advancements, "item_tag": d.item_tags, "entity_tag": d.entity_tags,
             "loot_table": d.loot_tables, "recipe": d.raw_recipes or d.recipes}
    kinds = [args.kind] if args.kind else list(pools)
    if args.regex:
        rx = re.compile(args.pattern, re.I)
        match = rx.search
    else:
        pat = args.pattern if any(c in args.pattern for c in "*?[") else f"*{args.pattern}*"
        match = lambda s: fnmatch.fnmatch(s.lower(), pat.lower())
    hits = []
    for k in kinds:
        for ident, e in pools[k].items():
            title = e.get("title") if k == "advancement" else None
            if match(ident) or (title and match(title)):
                hits.append({"kind": k, "id": ident, **({"title": title} if title else {})})
    if args.names:
        for h in hits:
            if h["kind"] == "item":
                h["name"] = d.display_name(h["id"])
    hits = hits[: args.limit]

    def text(hs):
        for h in hs:
            extra = h.get("name") or h.get("title") or ""
            print(f"{h['kind']:12} {h['id']}  {extra}".rstrip())
        if not hs:
            print("no matches")
    emit(args, hits, text)


def cmd_item(args):
    d = Dump(resolve_run(args))
    item = args.item
    detail = d.item_detail(item)
    if not detail and item not in d.items and item not in d.producers and item not in d.consumers:
        die(f"unknown item {item}; try `find {item.split(':')[-1]}` (fluids: fluid:<ns>:<id>)", 1)
    src = d.sources(item)
    bp_rows = []
    for rid in src["byproduct_of"]:
        bp_rows.append(f"{rid} <{d.recipes[rid]['type']}>: ~{d.yield_of(rid, item):.2f} per craft")
    data = {
        "id": item, "name": detail.get("display_name"),
        "category": (detail.get("packmaster_meta") or {}).get("category"),
        "rarity": detail.get("rarity"), "tags": detail.get("tags", []),
        "tier": d.tiers.get(item), "in_cycle": item in d.cycle_items,
        "produced_by": [fmt_recipe(d, r) for r in src["recipes"]],
        "loot": [f"{l['table']}  ~{l['chance']:.0%} per open/kill, {l['count']}"
                 + (f"  [{', '.join(l['conditions'])}]" if l["conditions"] else "")
                 + "".join(f"  (also via {p})" for p in d.loot_parents.get(l["table"], []))
                 for l in sorted(src["loot"], key=lambda l: -l["chance"])],
        "trades": [f"{t['profession']} L{t['level']} for {', '.join(t['cost'])}" for t in src["trades"]],
        "byproduct_of": bp_rows,
        "used_in": d.consumers.get(item, []),
        "station_for": d.station_users.get(item, []),
        "cost": None if d.item_cost(item) == INF else round(d.item_cost(item), 2),
    }
    data["obtainable"] = d.obtainable(item)

    def text(x):
        print(f"{x['id']}  \"{x['name']}\"  category={x['category']} rarity={x['rarity']}")
        if x["tier"]:
            print("tier:", json.dumps(x["tier"]))
        if x["in_cycle"]:
            print("note: part of a recipe dependency cycle")
        print(f"tags: {', '.join(x['tags']) or '-'}")
        print(f"cost ≈ {x['cost']} steps from gathered materials" if x["cost"] is not None
              else "cost: no recipe route (in-world conversion such as oxidation, or a recipe cycle)")
        for label, key in (("produced by", "produced_by"), ("loot", "loot"), ("trades", "trades"),
                           ("chance byproduct of", "byproduct_of")):
            rows = x[key]
            print(f"{label} ({len(rows)}):")
            for r in rows[: args.limit]:
                print(f"  {r}")
            if len(rows) > args.limit:
                print(f"  … +{len(rows) - args.limit} more")
        if not x["obtainable"]:
            print("  no recipe/loot/trade source: world-gen, mob behaviour, or creative-only — verify")
        used = x["used_in"]
        print(f"used in ({len(used)} recipes): {', '.join(used[: args.limit])}{' …' if len(used) > args.limit else ''}")
        st = x["station_for"]
        if st:
            types = Counter(d.recipes[r]["type"] for r in st)
            print(f"machine for {len(st)} recipes: " + ", ".join(f"{k}={v}" for k, v in types.most_common()))
    emit(args, data, text)


def cmd_chain(args):
    d = Dump(resolve_run(args))
    seen: dict[str, int] = {}
    leaves: Counter = Counter()
    lines: list[str] = []
    unknown: set[str] = set()
    stations: dict[str, set] = defaultdict(set)

    def walk(item, need, depth, path):
        indent = "  " * depth
        name = (d.display_name(item) or "") if not is_fluid(item) else ""
        amount = fmt_amount(need, item)
        if item in path:
            lines.append(f"{indent}{amount} {name} [cycle]")
            return
        cost, rid = d.best_recipe(item)
        if depth >= args.depth:
            rid = None
        if rid is None:
            how = d.base_kind(item) if cost != INF else "no recipe route: in-world conversion or recipe cycle"
            if depth >= args.depth and d.producers.get(item) and item not in d.gatherable:
                how = "depth limit"
            how = how or "no known source — world/mob/custom; verify"
            lines.append(f"{indent}{amount} {name} ({how})")
            leaves[item] += need
            return
        r = d.recipes[rid]
        alts = len(d.producers.get(item, [])) - 1
        for st in r.get("stations", []):
            stations[st].add(r["type"])
        lines.append(f"{indent}{amount} {name} <- {rid} <{r['type']}{fmt_stations(r)}>"
                     + (f" [{uncertain(r)}]" if uncertain(r) and r.get("inputs") else "")
                     + (f" (+{alts} other recipes)" if alts > 0 else ""))
        seen[item] = min(seen.get(item, depth), depth)
        if not r.get("inputs"):
            lines.append(f"{indent}  [inputs not recorded in recipe_graph — check the mod/JEI]")
            unknown.add(rid)
        per_craft = d.yield_of(rid, item) or 1
        crafts = math.ceil(need / per_craft - 1e-9)
        if per_craft != int(per_craft):
            lines.append(f"{indent}  ({crafts} crafts at ~{per_craft:.2f} per craft on average)")
        for g in aggregate_inputs(r):
            if not g["alternatives"]:
                lines.append(f"{indent}  {fmt_group({**g, 'count': g['count'] * crafts})} [no members]")
                continue
            choice = _prefer_alt(d, g["alternatives"])
            if len(g["alternatives"]) > 1:
                label = f"#{g['tag']}" if g.get("tag") else "alternatives"
                lines.append(f"{indent}  any of {label} ({len(g['alternatives'])} options), cheapest:")
            walk(choice, g["count"] * crafts, depth + 1, path | {item})

    walk(args.item, args.count, 0, frozenset())
    data = {"item": args.item, "tree": lines, "base_materials": dict(leaves.most_common()),
            "intermediates_by_depth": seen, "recipes_missing_inputs": sorted(unknown),
            "stations": {st: {"for": sorted(types), "cost": None if d.item_cost(st) == INF else round(d.item_cost(st), 2)}
                         for st, types in sorted(stations.items())}}

    def text(x):
        print("\n".join(x["tree"]))
        print("\nbase materials:", ", ".join(fmt_amount(v, k) for k, v in x["base_materials"].items()) or "-")
        if x["stations"]:
            print("machines needed (not expanded above; `chain` them separately):")
            for st, info in x["stations"].items():
                print(f"  {st}  for {', '.join(info['for'])}  (cost ≈ {info['cost']})")
        if x["recipes_missing_inputs"]:
            print("recipes with unrecorded inputs:", ", ".join(x["recipes_missing_inputs"]))
    emit(args, data, text)


def _inputs_flat(r):
    return {a for g in r.get("inputs", []) for a in g.get("alternatives", [])}


def _prefer_alt(d: Dump, alts: list[str]) -> str:
    # cheapest to make, then vanilla, then the dump's (tag) order
    return min(enumerate(alts), key=lambda ia: (round(d.item_cost(ia[1]), 3),
                                                not ia[1].startswith("minecraft:"), ia[0]))[1]


def cmd_mod(args):
    d = Dump(resolve_run(args))
    ns = args.namespace
    items = sorted(i for i in d.items if i.startswith(ns + ":"))
    if not items:
        die(f"no items in namespace {ns}", 1)
    recipes = [r for r in d.recipes.values() if r["namespace"] == ns]
    types = Counter(r["type"] for r in recipes)
    def real_uses(i):  # stonecutting variants inflate decorative blocks
        return [r for r in d.consumers.get(i, []) if "stonecutting" not in d.recipes[r]["type"]]
    hubs = sorted(items, key=lambda i: -len(real_uses(i)))[: args.limit]

    def foreign_only(i):
        for rid in d.producers.get(i, []):
            ins = _inputs_flat(d.recipes[rid])
            if ins and all(not a.startswith(ns + ":") for a in ins):
                return rid
        return None
    entry_points = []
    for i in items:
        rid = foreign_only(i)
        if rid:
            entry_points.append({"item": i, "via": rid})
        elif not d.producers.get(i) and (d.acquisition_loot(i) or d.trade_sources.get(i)):
            entry_points.append({"item": i, "via": "loot/trade"})

    deep = sorted(((round(d.item_cost(i), 1), i) for i in items if d.item_cost(i) != float("inf")),
                  reverse=True)[: args.limit]
    unobtainable = [i for i in items if not d.obtainable(i)]
    bosses = [k for k, v in d.mobs.items() if k.startswith(ns + ":") and v.get("category") == "boss"]
    mobs = [k for k in d.mobs if k.startswith(ns + ":")]
    advs = [k for k in d.advancements if k.startswith(ns + ":")]
    machines = sorted(((st, len(rs)) for st, rs in d.station_users.items() if st.startswith(ns + ":")),
                      key=lambda x: d.item_cost(x[0]))
    data = {
            "machines": [{"item": st, "recipes": n, "cost": round(d.item_cost(st), 2)} for st, n in machines],"namespace": ns, "item_count": len(items), "recipe_count": len(recipes),
            "recipe_types": dict(types.most_common()),
            "hubs": [{"item": h, "consumers": len(real_uses(h))} for h in hubs],
            "entry_points": sorted(entry_points, key=lambda e: d.item_cost(e["item"]))[: args.limit * 2],
            "deepest": [{"item": i, "depth": dp} for dp, i in deep],
            "no_known_source": unobtainable, "mobs": mobs, "bosses": bosses,
            "advancements": advs}

    def text(x):
        print(f"{ns}: {x['item_count']} items, {x['recipe_count']} recipes")
        print("recipe types:", ", ".join(f"{k}={v}" for k, v in x["recipe_types"].items()))
        print("machines (stations its recipes need), cheapest first:",
              ", ".join(f"{m['item']}({m['recipes']} recipes, cost {m['cost']})" for m in x["machines"]) or "-")
        print("hubs (most non-stonecutting consumers):", ", ".join(f"{h['item']}({h['consumers']})" for h in x["hubs"]))
        print("entry points (made only from other mods' items, or loot/trade), cheapest first:")
        for e in x["entry_points"]:
            print(f"  {e['item']}  via {e['via']}")
        print("deepest chains (cost ≈ steps):", ", ".join(f"{e['item']}({e['depth']})" for e in x["deepest"]))
        print(f"no recipe/loot/trade source ({len(x['no_known_source'])}):",
              ", ".join(x["no_known_source"][:40]) + (" …" if len(x["no_known_source"]) > 40 else ""))
        print("mobs:", ", ".join(x["mobs"]) or "-", "| bosses:", ", ".join(x["bosses"]) or "-")
        print(f"advancements ({len(x['advancements'])}):", ", ".join(x["advancements"][:30]))
    emit(args, data, text)


# ---------------------------------------------------------------- world & progression commands

def _is_recipe_adv(aid: str) -> bool:
    return aid.split(":", 1)[-1].startswith("recipes/")


def infer_criterion(d: Dump, adv_id: str, name: str) -> dict | None:
    """Criterion names often are ids (kill_all_mobs -> entity ids, adventuring_time
    -> biome ids, find_fortress -> 'fortress'). The dump has no trigger data, so
    this is a name match only."""
    ns = adv_id.split(":", 1)[0]
    cands = [name] if ":" in name else [f"{ns}:{name}", f"minecraft:{name}"]
    for c in cands:
        for kind, idx in (("entity", d.entities), ("biome", d.biomes), ("structure", d.structures),
                          ("dimension", d.dimensions), ("item", d.items), ("advancement", d.advancements)):
            if c in idx:
                return {"kind": kind, "id": c}
    return None


# trigger -> (objective type, action label for custom objectives)
TRIGGER_OBJECTIVES = {
    "minecraft:inventory_changed": ("acquire", None),
    "minecraft:filled_bucket": ("acquire", None),
    "minecraft:consume_item": ("consume", None),
    "minecraft:recipe_crafted": ("produce", None),
    "minecraft:player_killed_entity": ("defeat", None),
    "minecraft:killed_by_crossbow": ("defeat", None),
    "minecraft:location": ("visit", None),
    "minecraft:changed_dimension": ("visit", None),
    "minecraft:player_generates_container_loot": ("custom", "open_loot_container"),
    "minecraft:bred_animals": ("custom", "breed"),
    "minecraft:tame_animal": ("custom", "tame"),
    "minecraft:summoned_entity": ("custom", "summon"),
    "minecraft:player_interacted_with_entity": ("custom", "interact_with_entity"),
    "minecraft:placed_block": ("custom", "place_block"),
    "minecraft:enter_block": ("custom", "enter_block"),
    "minecraft:item_used_on_block": ("custom", "use_item_on_block"),
}


# Condition keys each mapping fully represents; any other key is an extra
# requirement (e.g. killing_blow "with its own fireball", a player predicate).
TRIGGER_USED_KEYS = {
    "minecraft:inventory_changed": {"items"},
    "minecraft:filled_bucket": {"item"},
    "minecraft:consume_item": {"item"},
    "minecraft:recipe_crafted": {"recipe_id"},
    "minecraft:player_killed_entity": {"entity"},
    "minecraft:killed_by_crossbow": {"victims"},
    "minecraft:location": {"player"},
    "minecraft:changed_dimension": {"to", "from"},
    "minecraft:player_generates_container_loot": {"loot_table"},
    "minecraft:bred_animals": {"child", "parent", "partner"},
    "minecraft:tame_animal": {"entity"},
    "minecraft:summoned_entity": {"entity"},
    "minecraft:player_interacted_with_entity": {"entity"},
    "minecraft:placed_block": {"location"},
    "minecraft:enter_block": {"block", "state"},
    "minecraft:item_used_on_block": {"location"},
}


def _find_keys(obj, keys: set, out: list):
    """Collect (key, value) pairs anywhere in a JSON tree."""
    if isinstance(obj, dict):
        for k, v in obj.items():
            if k in keys:
                out.append((k, v))
            _find_keys(v, keys, out)
    elif isinstance(obj, list):
        for v in obj:
            _find_keys(v, keys, out)
    return out


def _ids(v) -> list[str]:
    if isinstance(v, str):
        return [v]
    if isinstance(v, list):
        return [x for x in v if isinstance(x, str)]
    return []


def _min_count(c) -> int | None:
    if isinstance(c, int):
        return c
    if isinstance(c, dict) and isinstance(c.get("min"), int):
        return c["min"]
    return None


def _objective(otype, kind, ids, trigger, name, count=None, action=None) -> dict:
    ids = list(dict.fromkeys(ids))
    first = ids[0]
    if kind == "item" and first.startswith("#"):
        kind, first = "item_tag", first[1:]
    o = {"type": otype, "target": {"kind": kind, "id": first},
         "metadata": {"trigger": trigger, "source_criterion": name}}
    if count and count > 1:
        o["count"] = count
    if len(ids) > 1:
        o["metadata"]["any_of"] = ids
    if action:
        o["metadata"]["action"] = action
    return o


def criterion_objectives(d: Dump, adv_id: str, name: str, crit: dict) -> list[dict]:
    """Objectives equivalent to one advancement criterion, from its trigger and
    conditions. [] when it has no target-agnostic equivalent (then use
    `complete` on the advancement). Dumps without trigger data fall back to
    matching the criterion name against ids."""
    trigger = (crit or {}).get("trigger")
    if not trigger:
        t = infer_criterion(d, adv_id, name)
        if not t:
            return []
        return [{"type": suggest_objective(adv_id, t), "target": t,
                 "metadata": {"source_criterion": name, "inferred_from": "criterion name"}}]
    cond = crit.get("conditions") or {}
    otype, action = TRIGGER_OBJECTIVES.get(trigger, (None, None))
    if not otype:
        return []
    extra = sorted(set(cond) - TRIGGER_USED_KEYS.get(trigger, set()))
    objs = _criterion_objectives(d, trigger, otype, action, cond, name)
    for o in objs:
        if extra:
            o["metadata"]["extra_conditions"] = {k: cond[k] for k in extra}
    return objs


def _criterion_objectives(d, trigger, otype, action, cond, name) -> list[dict]:
    if trigger == "minecraft:inventory_changed":
        out = []
        for pred in cond.get("items") or []:
            ids = _ids(pred.get("items"))
            if ids:
                out.append(_objective("acquire", "item", ids, trigger, name, _min_count(pred.get("count"))))
        return out
    if trigger in ("minecraft:consume_item", "minecraft:filled_bucket"):
        ids = _ids((cond.get("item") or {}).get("items"))
        return [_objective(otype, "item", ids, trigger, name)] if ids else []
    if trigger == "minecraft:recipe_crafted":
        rid = cond.get("recipe_id")
        if not rid:
            return []
        outs = [o["item"] for o in (d.recipes.get(rid) or {}).get("outputs", [])][:1]
        o = _objective("produce", "item", outs, trigger, name) if outs else \
            _objective("produce", "recipe", [rid], trigger, name)
        o["metadata"]["recipe"] = rid
        return [o]
    if trigger == "minecraft:changed_dimension":
        return [_objective("visit", "dimension", [cond["to"]], trigger, name)] if cond.get("to") else []
    if trigger == "minecraft:location":
        for key, kind in (("structures", "structure"), ("biomes", "biome"), ("dimension", "dimension")):
            ids = [i for _, v in _find_keys(cond, {key}, []) for i in _ids(v)]
            if ids:
                return [_objective("visit", kind, ids, trigger, name)]
        return []
    if trigger == "minecraft:player_generates_container_loot":
        lt = cond.get("loot_table")
        return [_objective("custom", "loot_table", [lt], trigger, name, action=action)] if lt else []
    if trigger in ("minecraft:placed_block", "minecraft:enter_block", "minecraft:item_used_on_block"):
        ids = [i for _, v in _find_keys(cond, {"block", "blocks"}, []) for i in _ids(v) if i in d.blocks]
        return [_objective("custom", "block", ids, trigger, name, action=action)] if ids else []
    # entity triggers: kill, breed, tame, summon, interact
    ids = [v for _, v in _find_keys(cond, {"type"}, []) if isinstance(v, str) and v in d.entities]
    return [_objective(otype, "entity", ids, trigger, name, action=action)] if ids else []


def suggest_objective(adv_id: str, target: dict) -> str:
    path = adv_id.split(":", 1)[-1]
    k = target["kind"]
    if k == "entity":
        return "defeat" if re.search(r"kill|slay|hunt|monster|bullseye|shoot", path) else "custom"
    if k in ("biome", "structure", "dimension"):
        return "visit"
    if k == "item":
        return "consume" if re.search(r"eat|diet|drink", path) else "acquire"
    return "complete"


def requirements_mode(adv: dict) -> str:
    groups = adv.get("requirements") or []
    if len(groups) == 1 and len(groups[0]) > 1:
        return "any"
    if all(len(g) == 1 for g in groups):
        return "all"
    return "mixed"


def adv_details(d: Dump, include_recipes=False) -> dict[str, dict]:
    cache = d.__dict__.setdefault("_adv_details", {})
    for aid in d.advancements:
        if (include_recipes or not _is_recipe_adv(aid)) and aid not in cache:
            cache[aid] = d.advancement(aid)
    return {k: v for k, v in cache.items() if include_recipes or not _is_recipe_adv(k)}


def adv_refs(d: Dump, ident: str) -> list[str]:
    """Advancements with a criterion whose name resolves to `ident`."""
    idx = d.__dict__.get("_adv_refs")
    if idx is None:
        idx = defaultdict(set)
        for aid, adv in adv_details(d).items():
            for name, crit in (adv.get("criteria") or {}).items():
                for o in criterion_objectives(d, aid, name, crit):
                    for tid in o["metadata"].get("any_of") or [o["target"]["id"]]:
                        idx[tid.lstrip("#")].add(aid)
        d.__dict__["_adv_refs"] = idx
    return sorted(idx.get(ident, ()))


def cmd_loot(args):
    d = Dump(resolve_run(args))
    target = args.target
    if target in d.loot_files:
        summary = summarize_loot(d.loot_table(target), d)
        data = {**summary, "rolled_by": d.loot_parents.get(target, [])}

        def text(x):
            print(f"{x['id']}  ({x['type']})")
            print("\n".join(_loot_lines(x, d)))
            if x["rolled_by"]:
                print("also rolled by:", ", ".join(x["rolled_by"]))
        return emit(args, data, text)
    if target in d.items or target in d.loot_sources:
        rows = sorted(d.loot_sources.get(target, []), key=lambda l: -l["chance"])
        if args.type:
            rows = [r for r in rows if r["table_type"].endswith(args.type.rstrip("s"))]

        def text(rs):
            print(f"{target}: {len(rs)} loot sources (chance ~ at least one per open/kill/break, conditions ignored)")
            for r in rs[: args.limit]:
                cond = f"  [{', '.join(r['conditions'])}]" if r["conditions"] else ""
                print(f"  {r['chance']:>5.0%}  {r['count']:<12} {r['table']}{cond}")
        return emit(args, rows, text)
    pat = target if any(c in target for c in "*?[") else f"*{target}*"
    rows = [{"id": tid, "type": e.get("type"), "pools": e.get("pool_count")}
            for tid, e in sorted(d.loot_tables.items()) if fnmatch.fnmatch(tid, pat)
            and (not args.type or e.get("type") == args.type)]

    def text(rs):
        for r in rs[: args.limit]:
            print(f"{r['type']:<12} {r['id']}  ({r['pools']} pools)")
        if len(rs) > args.limit:
            print(f"… +{len(rs) - args.limit} more")
        if not rs:
            print("no matching loot tables or items")
    emit(args, rows, text)


def cmd_adv(args):
    d = Dump(resolve_run(args))
    target = args.target or ""
    if target in d.advancements and not args.draft:
        adv = d.advancement(target)
        disp = adv.get("display") or {}
        children = [a for a, v in adv_details(d, True).items() if v.get("parent") == target]
        crit = {n: {"trigger": c.get("trigger"), "conditions": c.get("conditions"),
                    "objectives": criterion_objectives(d, target, n, c)}
                for n, c in sorted((adv.get("criteria") or {}).items())}
        data = {"id": target, "title": disp.get("title"), "description": disp.get("description"),
                "frame": disp.get("frame"), "hidden": disp.get("hidden"),
                "icon": (disp.get("icon") or {}).get("item"), "parent": adv.get("parent"),
                "children": children, "requirements": requirements_mode(adv),
                "criteria": crit,
                "rewards": adv.get("rewards")}

        def text(x):
            print(f"{x['id']}  \"{x['title']}\" [{x['frame']}]{'  HIDDEN' if x['hidden'] else ''}")
            print(f"  {x['description']}")
            print(f"  parent: {x['parent'] or '-'}   children: {', '.join(x['children']) or '-'}   icon: {x['icon']}")
            print(f"  criteria ({len(x['criteria'])}, complete {x['requirements']}):")
            for n, c in list(x["criteria"].items())[: args.limit]:
                objs = ", ".join(f"{o['type']} {o['target']['kind']} {o['target']['id']}"
                                 + (f" x{o['count']}" if o.get("count") else "")
                                 + (f" ({o['metadata']['action']})" if o["metadata"].get("action") else "")
                + (f" +extra conditions: {', '.join(o['metadata']['extra_conditions'])}"
                   if o["metadata"].get("extra_conditions") else "")
                                 for o in c["objectives"])
                print(f"    {n}  <{c['trigger'] or 'no trigger: run predates the dump fix, dump again'}>  -> {objs or 'no equivalent; use complete'}")
                if args.conditions and c["conditions"]:
                    print(f"        conditions: {json.dumps(c['conditions'])}")
            if len(x["criteria"]) > args.limit:
                print(f"    … +{len(x['criteria']) - args.limit} more")
            if x["rewards"]:
                print("  rewards:", json.dumps(x["rewards"]))
        return emit(args, data, text)

    if target in d.advancements:
        pat = target
    elif any(c in target for c in "*?["):
        pat = target
    else:
        pat = f"{target}:*" if target and ":" not in target else f"{target}*"
    advs = {a: v for a, v in adv_details(d, args.all or target in d.advancements).items()
            if fnmatch.fnmatch(a, pat)}
    if not advs:
        die(f"no advancements match {pat!r} (recipe-unlock advancements are hidden without --all)", 1)
    children = defaultdict(list)
    for aid, adv in advs.items():
        children[adv.get("parent") if adv.get("parent") in advs else None].append(aid)

    def node(aid):
        adv, disp = advs[aid], advs[aid].get("display") or {}
        return {"id": aid, "title": disp.get("title"), "frame": disp.get("frame"),
                "hidden": bool(disp.get("hidden")), "criteria": adv.get("criteria_count", len(adv.get("criteria") or {})),
                "requirements": requirements_mode(adv), "parent": adv.get("parent"),
                "children": [node(c) for c in sorted(children.get(aid, []))]}
    roots = [node(a) for a in sorted(children[None])]

    if args.draft:
        ql = adv_draft(d, advs, args)
        out = json.dumps(ql, indent=2) + "\n"
        if args.draft == "-":
            sys.stdout.write(out)
        else:
            Path(args.draft).write_text(out, encoding="utf-8")
            print(f"wrote {len(ql['quests'])} draft quests to {args.draft}; run `validate` on it", file=sys.stderr)
        return

    def text(rs):
        def show(n, depth):
            flags = ("  HIDDEN" if n["hidden"] else "")
            print(f"{'  ' * depth}{n['title'] or n['id']} [{n['frame']}] {n['id']}  "
                  f"({n['criteria']} criteria, {n['requirements']}){flags}")
            for c in n["children"]:
                show(c, depth + 1)
        for r in rs:
            show(r, 0)
    emit(args, roots, text)


def adv_draft(d: Dump, advs: dict, args) -> dict:
    prefix = args.prefix
    quests = []
    for aid in sorted(advs, key=lambda a: (_adv_depth(advs, a), a)):
        adv, disp = advs[aid], advs[aid].get("display") or {}
        qid = f"{prefix}:{aid.replace(':', '/')}"
        crit = {n: criterion_objectives(d, aid, n, c) for n, c in (adv.get("criteria") or {}).items()}
        mode = requirements_mode(adv)
        total = sum(len(v) for v in crit.values())
        exact = all(not o["metadata"].get("extra_conditions") for objs in crit.values() for o in objs)
        concrete = (args.concrete and crit and all(crit.values()) and exact and mode in ("all", "any")
                    and total <= args.max_objectives)
        if concrete:
            objectives = []
            for n, objs in sorted(crit.items()):
                for i, o in enumerate(objs):
                    oid = re.sub(r"[^a-z0-9_]+", "_", n.split(":")[-1].lower()).strip("_") or "c"
                    objectives.append({"id": oid + (f"_{i + 1}" if len(objs) > 1 else ""), **o})
        else:
            objectives = [{"id": "advancement", "type": "complete",
                           "target": {"kind": "advancement", "id": aid}}]
        meta = {"source_advancement": aid, "frame": disp.get("frame")}
        if adv.get("parent") in advs:
            meta["prerequisites"] = [f"{prefix}:{adv['parent'].replace(':', '/')}"]
        if disp.get("hidden"):
            meta["hidden"] = True
        if not concrete and any(crit.values()):
            meta["criteria_hint"] = {n: [f"{o['type']} {o['target']['kind']} {o['target']['id']}" for o in objs]
                                     for n, objs in crit.items() if objs}
        q = {"schema_version": 1, "id": qid, "title": disp.get("title") or aid,
             "description": disp.get("description") or "", "objectives": objectives, "metadata": meta}
        if concrete and mode == "any":
            q["completion"] = "any"
        quests.append(q)
    return {"schema_version": 1, "id": f"{prefix}:advancements",
            "title": f"Draft from advancements ({args.target or 'all'})",
            "metadata": {"run": str(d.run), "generated_by": "pmq adv --draft"}, "quests": quests}


def _adv_depth(advs, aid, seen=None):
    seen = seen or set()
    p = advs[aid].get("parent")
    if p not in advs or p in seen:
        return 0
    return 1 + _adv_depth(advs, p, seen | {aid})


def cmd_mob(args):
    d = Dump(resolve_run(args))
    eid = args.entity
    if eid not in d.entities:
        die(f"unknown entity {eid}; try `find {eid.split(':')[-1]} --kind entity`", 1)
    ent = d.entry_detail("registries/entities", d.entities, eid)
    mob = d.entry_detail("mobs", d.mobs, eid)
    table = parse_loot_ref(mob.get("default_loot_table") or ent.get("default_loot_table"))
    spawns = sorted(d.biome_spawns.get(eid, []), key=lambda r: -(r["weight"] or 0))
    data = {"id": eid, "name": ent.get("display_name") or mob.get("display_name"),
            "category": (mob.get("packmaster_meta") or ent.get("packmaster_meta") or {}).get("category"),
            "mob_category": ent.get("mob_category"), "summonable": ent.get("is_summonable"),
            "spawn_egg": mob.get("spawn_egg"), "tags": ent.get("tags", []),
            "biome_spawns": spawns, "structure_spawns": d.structure_spawns.get(eid, []),
            "loot_table": table,
            "drops": summarize_loot(d.loot_table(table), d) if table in d.loot_files else None,
            "advancements": adv_refs(d, eid)}
    data["natural_spawn"] = bool(spawns or data["structure_spawns"])

    def text(x):
        print(f"{x['id']}  \"{x['name']}\"  {x['category']} ({x['mob_category']})"
              + ("  BOSS" if x["category"] == "boss" else ""))
        print(f"  spawn egg: {x['spawn_egg'] or '-'}   summonable: {x['summonable']}   tags: {', '.join(x['tags']) or '-'}")
        print(f"  spawns in {len(x['biome_spawns'])} biomes:", ", ".join(
            f"{r['biome']}({r['category']} w{r['weight']})" for r in x["biome_spawns"][: args.limit]) or "-")
        if x["structure_spawns"]:
            print("  structure spawns:", ", ".join(x["structure_spawns"]))
        if not x["natural_spawn"]:
            print("  no natural spawn in biome or structure data: summoned, spawner, raid, boss altar, or by code")
        print(f"  drops ({x['loot_table'] or 'no loot table'}):")
        lines = _loot_lines(x["drops"], d, "    ") if x["drops"] else []
        if lines:
            print("\n".join(lines))
        elif x["loot_table"]:
            print("    (table has no pools: drops come from code, e.g. boss or special entity)")
        if x["advancements"]:
            print("  advancements mentioning it:", ", ".join(x["advancements"]))
    emit(args, data, text)


def cmd_place(args):
    d = Dump(resolve_run(args))
    pid = args.place
    found = []
    if pid in d.dimensions:
        info = d.entry_detail("dimensions", d.dimensions, pid) or d.load(
            f"dimensions/{pid.split(':')[0]}/{pid.split(':')[1]}.json") or {}
        found.append({"kind": "dimension", "id": pid,
                      "properties": {k: v for k, v in info.items() if k not in ("packmaster_meta",)}})
    if pid in d.structures:
        raw = d.structure_info(pid).get("raw_data") or {}
        spawns = {cat: [f"{sp.get('type')} w{sp.get('weight')}" for sp in (v or {}).get("spawns", [])]
                  for cat, v in (raw.get("spawn_overrides") or {}).items()}
        found.append({"kind": "structure", "id": pid, "structure_type": raw.get("type"),
                      "biomes": raw.get("biomes"), "step": raw.get("step"), "spawn_overrides": spawns,
                      "loot_tables_guess": d.structure_loot(pid)})
    if pid in d.biomes:
        info = d.entry_detail("biomes", d.biomes, pid)
        found.append({"kind": "biome", "id": pid, "climate": info.get("climate"),
                      "mob_spawns": {cat: [f"{r.get('entity')} w{r.get('weight')}" for r in rows]
                                     for cat, rows in (info.get("mob_spawns") or {}).items() if isinstance(rows, list)}})
    if not found:
        die(f"{pid} is not a dimension, structure or biome in this dump; try `find`", 1)
    for f in found:
        f["advancements"] = adv_refs(d, pid)

    def text(fs):
        for f in fs:
            print(f"{f['kind']} {f['id']}")
            for k, v in f.items():
                if k in ("kind", "id") or v in (None, {}, []):
                    continue
                if isinstance(v, dict):
                    print(f"  {k}:")
                    for kk, vv in v.items():
                        print(f"    {kk}: {', '.join(vv) if isinstance(vv, list) else vv}")
                else:
                    print(f"  {k}: {', '.join(v) if isinstance(v, list) else v}")
            if f["kind"] == "structure" and f.get("loot_tables_guess"):
                print("  (loot tables matched by name; `loot <table>` for contents)")
    emit(args, found, text)


def cmd_trades(args):
    d = Dump(resolve_run(args))
    rows = []
    base = d.ds / "villager_trades" / "by_profession"
    for f in sorted(base.rglob("*.json")) if base.is_dir() else []:
        lvl = jload(f) or {}
        for t in lvl.get("trades", []):
            costs = [c for c in (t.get("cost_a"), t.get("cost_b"))
                     if c and c.get("item") not in (None, "minecraft:air") and c.get("count")]
            rows.append({"profession": lvl.get("profession"), "level": lvl.get("level"),
                         "cost": [f"{c['count']}x {c['item']}" for c in costs],
                         "cost_items": [c["item"] for c in costs],
                         "result": f"{t['result']['count']}x {t['result']['item']}" if t.get("result") else None,
                         "result_item": (t.get("result") or {}).get("item"),
                         "max_uses": t.get("max_uses"), "xp": t.get("xp"),
                         "listing": (t.get("listing_class") or "").rsplit("$", 1)[-1].rsplit(".", 1)[-1] or None,
                         "unresolved": t.get("resolve_error") if not t.get("result") else None})
    target = args.target
    if not target:
        summary = defaultdict(Counter)
        for r in rows:
            summary[r["profession"]][r["level"]] += 1
        data = {p: dict(sorted(c.items())) for p, c in sorted(summary.items())}

        def text(x):
            for p, lv in x.items():
                print(f"{p}: " + ", ".join(f"L{k}={v}" for k, v in lv.items()))
        return emit(args, data, text)
    prof = target if ":" in target else f"minecraft:{target}"
    if any(r["profession"] == prof for r in rows):
        sel = [r for r in rows if r["profession"] == prof]
        label = f"{prof} trades"
    else:
        sel = [r for r in rows if r["result_item"] == target or target in r["cost_items"]]
        label = f"trades involving {target}"

    def text(rs):
        print(f"{label} ({len(rs)}):")
        for r in rs:
            if r["result"] is None:
                print(f"  {r['profession']} L{r['level']}: [{r['listing'] or 'listing'}] randomized, "
                      f"needs a villager to resolve ({r['unresolved'] or 'no result dumped'})")
                continue
            print(f"  {r['profession']} L{r['level']}: {' + '.join(r['cost'])} -> {r['result']}  "
                  f"(max {r['max_uses']}, {r['xp']} xp)")
        if not rs:
            print("  none (note: randomized listings are dumped without items, so item searches miss them)")
    emit(args, sel, text)


# ---------------------------------------------------------------- validate

def load_questline(path: str):
    data = jload(Path(path))
    if data is None:
        die(f"cannot read {path}")
    if isinstance(data, list):
        return {"quests": data}
    if "quests" in data:
        return data
    return {"quests": [data]}


def resolve_target(d: Dump, kind: str, ident: str) -> bool | None:
    """True/False if checkable, None if this kind cannot be verified from the dump."""
    ident = ident.lstrip("#")
    table = {
        "item": lambda: ident in d.items,
        "item_tag": lambda: ident in d.item_tags,
        "entity": lambda: ident in d.entities,
        "entity_tag": lambda: ident in d.entity_tags,
        "dimension": lambda: ident in d.dimensions,
        "biome": lambda: ident in d.biomes,
        "structure": lambda: (ident in d.structures) if d.structures else None,
        "advancement": lambda: ident in d.advancements,
        "recipe": lambda: ident in d.recipes or ident in d.raw_recipes,
        "fluid": lambda: ident.removeprefix(FLUID) in d.fluids,
        "block": lambda: ident in d.blocks,
        "loot_table": lambda: ident in d.loot_tables or ident in d.loot_files,
        "location": lambda: (ident in d.dimensions or ident in d.biomes or ident in d.structures) or None,
    }
    fn = table.get(kind)
    return fn() if fn else None


def cmd_validate(args):
    d = Dump(resolve_run(args))
    ql = load_questline(args.file)
    quests = ql["quests"]
    errors, warnings = [], []
    E = lambda q, m: errors.append(f"{q}: {m}")
    W = lambda q, m: warnings.append(f"{q}: {m}")

    ids = Counter(q.get("id") for q in quests)
    for qid, n in ids.items():
        if n > 1:
            E(qid, f"duplicate quest id ({n}x)")
    known = set(ids)
    prereqs: dict[str, list[str]] = {}

    for qi, q in enumerate(quests):
        qid = q.get("id") or f"quests[{qi}]"
        for key in ("schema_version", "id", "objectives"):
            if key not in q:
                E(qid, f"missing required '{key}'")
        if q.get("schema_version") not in (None, 1):
            E(qid, f"schema_version {q.get('schema_version')} unsupported (expected 1)")
        extra = set(q) - QUEST_KEYS
        if extra:
            E(qid, f"keys not allowed by schema: {sorted(extra)} (move into metadata)")
        if q.get("completion", "all") not in ("all", "any"):
            E(qid, "completion must be 'all' or 'any'")
        if not q.get("title"):
            W(qid, "no title")
        meta = q.get("metadata") or {}
        pre = meta.get("prerequisites", [])
        prereqs[qid] = pre
        for p in pre:
            if p not in known:
                E(qid, f"prerequisite '{p}' is not a quest in this questline")

        objs = q.get("objectives") or []
        if not objs:
            E(qid, "no objectives")
        oids = Counter(o.get("id") for o in objs)
        for oid, n in oids.items():
            if n > 1:
                E(qid, f"duplicate objective id '{oid}'")
        for o in objs:
            where = f"objective '{o.get('id')}'"
            for key in ("id", "type", "target"):
                if key not in o:
                    E(qid, f"{where} missing '{key}'")
            if o.get("type") and o["type"] not in OBJECTIVE_TYPES:
                W(qid, f"{where} type '{o['type']}' is a downstream extension, not in objective_types.json")
            if "count" in o and (not isinstance(o["count"], int) or o["count"] < 1):
                E(qid, f"{where} count must be an integer >= 1")
            for dep in o.get("depends_on", []):
                if dep not in oids:
                    E(qid, f"{where} depends_on unknown objective '{dep}'")
            _check_target(d, qid, where, o.get("target"), E, W)
            t = o.get("target") or {}
            if o.get("type") in ITEM_OBJECTIVES and t.get("kind") == "item" and t.get("id") in d.items:
                if not d.obtainable(t["id"]):
                    W(qid, f"{where} {t['id']} has no recipe/loot/trade source in the dump "
                           "(world-gen or mob drop via code?) — verify it is obtainable")
                prods = d.producers.get(t["id"], [])
                if o["type"] == "produce" and not prods:
                    if d.byproduct_of.get(t["id"]):
                        W(qid, f"{where} {t['id']} is only a chance byproduct "
                               f"({', '.join(d.byproduct_of[t['id']][:3])}); use 'acquire' or expect grinding")
                    else:
                        W(qid, f"{where} 'produce' but no recipe produces {t['id']}; use 'acquire'")
                if prods and all(not d.recipes[r].get("inputs") for r in prods):
                    W(qid, f"{where} no recipe for {t['id']} has recorded inputs "
                           f"({', '.join(prods[:3])}); confirm ingredients in-game/JEI")
                elif prods and all(uncertain(d.recipes[r]) for r in prods):
                    W(qid, f"{where} every recipe for {t['id']} is partial/opaque; "
                           "check datasets/recipes/by_output before relying on its inputs")
            if o.get("type") in ITEM_OBJECTIVES and t.get("kind") == "fluid" and t.get("id"):
                node = FLUID + t["id"].removeprefix(FLUID)
                if node.removeprefix(FLUID) in d.fluids and node not in d.gatherable and not d.producers.get(node):
                    W(qid, f"{where} no recipe or bucket produces {node}; verify it is obtainable")
            if o.get("type") == "complete" and t.get("kind") == "advancement" and t.get("id") in d.advancements:
                adv = d.advancement(t["id"])
                trig = {c.get("trigger") for c in (adv.get("criteria") or {}).values()}
                if _is_recipe_adv(t["id"]) or trig == {"minecraft:recipe_unlocked"}:
                    W(qid, f"{where} {t['id']} is a recipe-unlock advancement (granted automatically)")
                if (adv.get("display") or {}).get("hidden"):
                    W(qid, f"{where} {t['id']} is hidden in the advancement screen; describe the goal in the quest")
                if not adv.get("display"):
                    W(qid, f"{where} {t['id']} has no display (technical/root advancement)")
            if o.get("type") == "defeat" and t.get("kind") == "entity" and t.get("id") in d.entities:
                eid = t["id"]
                mob_cat = (d.mobs.get(eid) or {}).get("category")
                if mob_cat != "boss" and not d.biome_spawns.get(eid) and not d.structure_spawns.get(eid):
                    W(qid, f"{where} {eid} has no natural biome/structure spawn in the dump "
                           "(spawner, raid, summon or modded spawning?); say where to find it")
            if o.get("type") == "defeat" and t.get("kind") not in (None, "entity", "entity_tag", "custom"):
                W(qid, f"{where} 'defeat' with target kind '{t.get('kind')}'")
        if _has_cycle({o.get("id"): o.get("depends_on", []) for o in objs}):
            E(qid, "objective depends_on contains a cycle")

        for ri, r in enumerate(q.get("rewards") or []):
            where = f"reward[{ri}]"
            if "type" not in r:
                E(qid, f"{where} missing 'type'")
            elif r["type"] not in REWARD_TYPES:
                W(qid, f"{where} type '{r['type']}' is a downstream extension")
            if "count" in r and (not isinstance(r["count"], int) or r["count"] < 1):
                E(qid, f"{where} count must be an integer >= 1")
            if r.get("type") in ("item", "unlock_recipe") and not r.get("target"):
                E(qid, f"{where} '{r['type']}' needs a target")
            if r.get("type") != "command":
                _check_target(d, qid, where, r.get("target"), E, W, required=False)
            t = r.get("target") or {}
            if r.get("type") == "item" and t.get("kind") == "item" and t.get("id") in d.items \
                    and not d.obtainable(t["id"]):
                W(qid, f"{where} rewards {t['id']}, which has no other source in the pack (intended?)")

    if _has_cycle(prereqs):
        errors.append("questline: quest prerequisites contain a cycle")

    # reachability: items required by a quest should be producible from things
    # earlier quests (prerequisite closure) asked for or rewarded, or base materials.
    order_warnings = _check_order(d, quests, prereqs)
    warnings.extend(order_warnings)

    result = {"run": str(d.run), "quests": len(quests), "errors": errors, "warnings": warnings,
              "ok": not errors}

    def text(x):
        print(f"validated {x['quests']} quests against {x['run']}")
        for e in x["errors"]:
            print(f"ERROR   {e}")
        for w in x["warnings"]:
            print(f"warning {w}")
        print("OK" if x["ok"] else f"{len(x['errors'])} error(s)", f"{len(x['warnings'])} warning(s)")
    emit(args, result, text)
    sys.exit(0 if result["ok"] else 1)


def _check_target(d, qid, where, target, E, W, required=True):
    if not target:
        if required:
            E(qid, f"{where} missing target")
        return
    kind, ident = target.get("kind"), target.get("id")
    if not kind or not ident:
        E(qid, f"{where} target needs 'kind' and 'id'")
        return
    ok = resolve_target(d, kind, ident)
    if ok is False:
        E(qid, f"{where} {kind} '{ident}' does not exist in this dump")
    elif ok is None and kind not in ("custom", "command", "number"):
        W(qid, f"{where} {kind} '{ident}' cannot be verified from the dump")


def _has_cycle(graph: dict) -> bool:
    state: dict = {}

    def visit(n):
        if state.get(n) == 1:
            return True
        if state.get(n) == 2:
            return False
        state[n] = 1
        if any(visit(m) for m in graph.get(n, []) if m in graph):
            return True
        state[n] = 2
        return False
    return any(visit(n) for n in list(graph))


def _check_order(d: Dump, quests, prereqs) -> list[str]:
    """Warn when a quest needs an item (or machine) that every recipe route
    depends on but only a later quest introduces, and when a `produce`
    objective needs a modded machine that neither the quest nor its
    prerequisites introduce."""
    by_id = {q.get("id"): q for q in quests}

    def items_of(q):
        out = set()
        for o in q.get("objectives") or []:
            t = o.get("target") or {}
            if t.get("kind") == "item" and o.get("type") in ITEM_OBJECTIVES:
                out.add(t["id"])
        for r in q.get("rewards") or []:
            t = r.get("target") or {}
            if r.get("type") == "item" and t.get("kind") == "item":
                out.add(t["id"])
        return out

    def closure(qid, seen=None):
        seen = seen if seen is not None else set()
        for p in prereqs.get(qid, []):
            if p not in seen:
                seen.add(p)
                closure(p, seen)
        return seen

    quest_items = {qid: items_of(q) for qid, q in by_id.items()}
    closures = {qid: closure(qid) for qid in by_id}
    warnings = []
    for qid, q in by_id.items():
        ancestors = closures[qid]
        descendants = [other for other, c in closures.items() if qid in c]
        earlier = set().union(quest_items[qid], *(quest_items[a] for a in ancestors if a in quest_items))
        later_only = set().union(*(quest_items[x] for x in descendants)) - earlier
        for o in q.get("objectives") or []:
            t = o.get("target") or {}
            if t.get("kind") != "item" or o.get("type") not in ("produce", "acquire"):
                continue
            needed = _required_items(d, t["id"], depth=3)
            blockers = sorted(needed & later_only)
            if blockers:
                warnings.append(f"{qid}: objective '{o.get('id')}' needs {', '.join(blockers[:5])} "
                                "(via every recipe), which only a later quest introduces — reorder")
            if o.get("type") != "produce":
                continue
            machines = sorted(m for m in _required_stations(d, t["id"], depth=3)
                              if not m.startswith("minecraft:") and m not in earlier and m not in blockers)
            if machines:
                warnings.append(f"{qid}: objective '{o.get('id')}': cheapest route needs machine(s) {', '.join(machines)}, "
                                "which neither this quest nor its prerequisites introduce — add a quest for them "
                                "or a prerequisite")
    return warnings


def _required_items(d: Dump, item: str, depth: int) -> set[str]:
    """Items and machines needed by *every* producer of `item` (intersection), up to depth."""
    if depth == 0 or item in d.gatherable:
        return set()
    prods = [r for r in d.producers.get(item, []) if item not in _inputs_flat(d.recipes[r])]
    if not prods:
        return set()
    req = None
    for rid in prods:
        this = set()
        for g in requirement_groups(d.recipes[rid]):
            if len(g["alternatives"]) == 1:
                a = g["alternatives"][0]
                this.add(a)
                this |= _required_items(d, a, depth - 1)
        req = this if req is None else req & this
    return req or set()


def _required_stations(d: Dump, item: str, depth: int) -> set[str]:
    """Machines on the cheapest route to `item` (what a player will actually build)."""
    out: set[str] = set()
    seen: set[str] = set()

    def walk(it, dep):
        if dep == 0 or it in seen:
            return
        seen.add(it)
        rid = d.best_recipe(it)[1]
        if not rid:
            return
        r = d.recipes[rid]
        out.update(r.get("stations", []))
        for g in aggregate_inputs(r):
            if g["alternatives"]:
                walk(_prefer_alt(d, g["alternatives"]), dep - 1)
    walk(item, depth)
    return out


# ---------------------------------------------------------------- main

def main():
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--run", help="run directory (packmaster_dumps/<pack>/<run>)")
    common.add_argument("--root", action="append", help="directory containing <pack_id>/<run_id> runs")
    common.add_argument("--json", action="store_true", help="machine-readable output")
    common.add_argument("--limit", type=int, default=25)

    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("runs", parents=[common], help="list dump runs").set_defaults(fn=cmd_runs)
    sub.add_parser("summary", parents=[common], help="pack overview").set_defaults(fn=cmd_summary)

    p = sub.add_parser("find", parents=[common], help="search ids (glob, or --regex)")
    p.add_argument("pattern")
    p.add_argument("--kind", choices=["item", "block", "entity", "fluid", "biome", "dimension", "structure",
                                      "advancement", "item_tag", "entity_tag", "loot_table", "recipe"])
    p.add_argument("--regex", action="store_true")
    p.add_argument("--names", action="store_true", help="include item display names (slower)")
    p.set_defaults(fn=cmd_find)

    p = sub.add_parser("item", parents=[common], help="sources and uses of one item")
    p.add_argument("item")
    p.set_defaults(fn=cmd_item)

    p = sub.add_parser("chain", parents=[common], help="production tree and base materials")
    p.add_argument("item")
    p.add_argument("--count", type=int, default=1)
    p.add_argument("--depth", type=int, default=8)
    p.set_defaults(fn=cmd_chain)

    p = sub.add_parser("mod", parents=[common], help="one namespace: hubs, entry points, depth")
    p.add_argument("namespace")
    p.set_defaults(fn=cmd_mod)

    p = sub.add_parser("loot", parents=[common], help="loot table contents, or where an item drops")
    p.add_argument("target", help="loot table id, item id, or glob over table ids")
    p.add_argument("--type", help="filter: blocks, chests, entities, archaeology, gameplay, other")
    p.set_defaults(fn=cmd_loot)

    p = sub.add_parser("adv", parents=[common], help="advancement trees; --draft turns one into a questline")
    p.add_argument("target", nargs="?", help="namespace, advancement id, or glob (default: all)")
    p.add_argument("--all", action="store_true", help="include recipe-unlock advancements")
    p.add_argument("--draft", metavar="FILE", help="write a draft questline ('-' for stdout)")
    p.add_argument("--prefix", default="draft", help="namespace for draft quest ids")
    p.add_argument("--concrete", action="store_true",
                   help="in drafts, replace `complete` with the criteria's own objectives when all map cleanly")
    p.add_argument("--max-objectives", type=int, default=8)
    p.add_argument("--conditions", action="store_true", help="print raw criterion conditions")
    p.set_defaults(fn=cmd_adv)

    p = sub.add_parser("mob", parents=[common], help="where an entity spawns, what it drops")
    p.add_argument("entity")
    p.set_defaults(fn=cmd_mob)

    p = sub.add_parser("place", parents=[common], help="dimension, structure or biome details")
    p.add_argument("place")
    p.set_defaults(fn=cmd_place)

    p = sub.add_parser("trades", parents=[common], help="villager trades: all, by profession, or by item")
    p.add_argument("target", nargs="?")
    p.set_defaults(fn=cmd_trades)

    p = sub.add_parser("validate", parents=[common], help="validate a questline JSON")
    p.add_argument("file")
    p.set_defaults(fn=cmd_validate)

    args = ap.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()
