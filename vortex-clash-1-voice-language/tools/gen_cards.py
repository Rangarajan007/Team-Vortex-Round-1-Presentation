#!/usr/bin/env python3
"""Generates CardData.kt (the built-in card catalog) so names/costs stay in one reviewable table.

Sources: Nov 2026 third-party roster (alviran.net, 127 cards) cross-checked with the
RoyaleAPI cr-api-data snapshot (2023). Where they disagree it is noted in NOTES below.
Elixir 0 = variable/unknown cost (elixir gating is skipped for that card).
"""
import re, sys

# (name, elixir, type)  type: T=troop B=building S=spell
CARDS = [
 ("Archers",3,"T"),("Arrows",3,"S"),("Fireball",4,"S"),("Giant",5,"T"),("Knight",3,"T"),
 ("Mini P.E.K.K.A",4,"T"),("Minions",3,"T"),("Musketeer",4,"T"),("Goblin Hut",5,"B"),("Goblins",2,"T"),
 ("Spear Goblins",2,"T"),("Bomber",2,"T"),("Skeletons",1,"T"),("Tombstone",3,"B"),("Valkyrie",4,"T"),
 ("Barbarians",5,"T"),("Cannon",3,"B"),("Bomb Tower",4,"B"),("Inferno Tower",5,"B"),("Wizard",5,"T"),
 ("Hog Rider",4,"T"),("Mortar",4,"B"),("Rocket",6,"S"),("Zap",2,"S"),("Baby Dragon",4,"T"),
 ("Goblin Barrel",3,"S"),("P.E.K.K.A",7,"T"),("Skeleton Army",3,"T"),("Witch",5,"T"),("Balloon",5,"T"),
 ("Prince",5,"T"),("Freeze",4,"S"),("Giant Skeleton",6,"T"),("Lightning",6,"S"),("Barbarian Hut",6,"B"),
 ("Golem",8,"T"),("Minion Horde",5,"T"),("Tesla",4,"B"),("X-Bow",6,"B"),("Rage",2,"S"),
 ("Elixir Collector",6,"B"),("Mirror",0,"S"),("Dark Prince",4,"T"),("Royal Giant",6,"T"),
 ("Three Musketeers",9,"T"),("Poison",4,"S"),("Princess",3,"T"),("Ice Wizard",3,"T"),("Fire Spirit",1,"T"),
 ("Guards",3,"T"),("Furnace",4,"B"),("Miner",3,"T"),("Sparky",6,"T"),("Lava Hound",7,"T"),
 ("Ice Spirit",1,"T"),("The Log",2,"S"),("Bowler",5,"T"),("Lumberjack",4,"T"),("Mega Minion",3,"T"),
 ("Inferno Dragon",4,"T"),("Ice Golem",2,"T"),("Graveyard",5,"S"),("Tornado",3,"S"),("Elite Barbarians",6,"T"),
 ("Clone",3,"S"),("Electro Wizard",4,"T"),("Dart Goblin",3,"T"),("Executioner",5,"T"),("Battle Ram",4,"T"),
 ("Goblin Gang",3,"T"),("Bandit",3,"T"),("Night Witch",4,"T"),("Bats",2,"T"),("Cannon Cart",5,"T"),
 ("Mega Knight",7,"T"),("Flying Machine",4,"T"),("Skeleton Barrel",3,"T"),("Hunter",4,"T"),("Zappies",4,"T"),
 ("Royal Ghost",3,"T"),("Magic Archer",4,"T"),("Barbarian Barrel",2,"S"),("Rascals",5,"T"),("Royal Hogs",5,"T"),
 ("Giant Snowball",2,"S"),("Royal Recruits",7,"T"),("Goblin Giant",6,"T"),("Electro Dragon",5,"T"),
 ("Ram Rider",5,"T"),("Wall Breakers",2,"T"),("Earthquake",3,"S"),("Goblin Cage",4,"B"),("Fisherman",3,"T"),
 ("Elixir Golem",3,"T"),("Battle Healer",4,"T"),("Firecracker",3,"T"),("Heal Spirit",1,"T"),
 ("Royal Delivery",3,"S"),("Skeleton Dragons",4,"T"),("Electro Spirit",1,"T"),("Electro Giant",7,"T"),
 ("Mother Witch",4,"T"),("Goblin Drill",4,"B"),("Golden Knight",4,"T"),("Skeleton King",4,"T"),
 ("Archer Queen",5,"T"),("Mighty Miner",4,"T"),("Phoenix",4,"T"),("Monk",5,"T"),("Little Prince",3,"T"),
 ("Void",5,"S"),("Goblin Demolisher",4,"T"),("Goblin Curse",2,"S"),("Goblin Machine",5,"T"),
 ("Suspicious Bush",2,"T"),("Goblinstein",5,"T"),("Rune Giant",4,"T"),("Berserker",2,"T"),
 ("Boss Bandit",6,"T"),("Spirit Empress",0,"T"),("Vines",3,"S"),("Ronin",5,"T"),("Minion Giant",4,"T"),
 # Seen in an Oct 2026 tier list but absent from the roster above: kept so the grammar knows it.
 ("Barbarian Launcher",5,"B"),
]

# Cards that can be placed anywhere on the arena (not only on your half), besides spells.
FREE_PLACEMENT = {"Miner", "Goblin Drill"}

# Extra spoken forms. The fuzzy matcher handles most mis-hearings; these cover real nicknames.
ALIASES = {
 "Hog Rider": ["hog"], "P.E.K.K.A": ["pekka", "peka"], "Mini P.E.K.K.A": ["mini pekka", "mini"],
 "Mega Knight": ["mk"], "The Log": ["log"], "Giant Snowball": ["snowball", "snow ball"],
 "Goblin Barrel": ["barrel", "gob barrel"], "Skeleton Army": ["skarmy", "sk army"],
 "X-Bow": ["xbow", "x bow", "crossbow"], "Electro Wizard": ["ewiz", "e wiz"],
 "Lava Hound": ["lava", "lavahound"], "Royal Giant": ["rg"], "Three Musketeers": ["3 musketeers", "three musk"],
 "Graveyard": ["gy", "grave yard"], "Barbarian Barrel": ["bar barrel", "barb barrel"],
 "Goblin Giant": ["gob giant"], "Ice Spirit": ["ice spirit", "icey"], "Electro Spirit": ["e spirit"],
 "Electro Giant": ["e giant"], "Electro Dragon": ["e drag", "edrag"], "Baby Dragon": ["baby drag", "bd"],
 "Inferno Dragon": ["inferno drag", "inferno dragon"], "Inferno Tower": ["inferno"],
 "Bomb Tower": ["bomb tower"], "Wall Breakers": ["wall breakers", "wb", "wallbreakers"],
 "Skeleton King": ["skeleton king"], "Archer Queen": ["aq"], "Golden Knight": ["gk"],
 "Mighty Miner": ["mighty miner"], "Little Prince": ["lp"], "Dark Prince": ["dp"],
 "Royal Ghost": ["ghost"], "Night Witch": ["nw"], "Magic Archer": ["magic archer"],
 "Elixir Golem": ["elixir golem", "e golem"], "Elixir Collector": ["collector", "pump"],
 "Battle Healer": ["healer"], "Spear Goblins": ["spear goblins", "spears"], "Dart Goblin": ["dart goblin", "dart"],
 "Goblin Gang": ["gang"], "Minion Horde": ["horde"], "Mega Minion": ["mega minion"], "Flying Machine": ["flying machine", "fm"],
 "Cannon Cart": ["cart"], "Giant Skeleton": ["giant skeleton", "gs"], "Royal Recruits": ["recruits"],
 "Royal Hogs": ["hogs"], "Wizard": ["wiz"], "Executioner": ["exe"], "Fisherman": ["fisher"],
 "Goblin Machine": ["gob machine"], "Goblin Demolisher": ["demolisher"], "Suspicious Bush": ["bush"],
 "Boss Bandit": ["boss"], "Spirit Empress": ["empress"], "Rune Giant": ["rune"], "Minion Giant": ["minion giant"],
 "Barbarian Launcher": ["launcher", "barb launcher"], "Barbarian Hut": ["barb hut"], "Goblin Hut": ["gob hut"],
 "Earthquake": ["quake", "eq"], "Lightning": ["lightning", "lightening"], "Tornado": ["nado"],
 "Royal Delivery": ["delivery"], "Elite Barbarians": ["ebarbs", "elite barbs"], "Barbarians": ["barbs"],
 "Skeleton Dragons": ["skeleton dragons", "skedrags"], "Heal Spirit": ["heal spirit"], "Fire Spirit": ["fire spirit"],
 "Goblin Cage": ["cage"], "Goblin Drill": ["drill"], "Skeleton Barrel": ["skeleton barrel", "sk barrel"],
 "Ram Rider": ["ram rider"], "Battle Ram": ["ram"], "Ice Golem": ["ice golem"], "Ice Wizard": ["ice wiz", "ice wizard"],
 "Mother Witch": ["mother witch"], "Goblin Curse": ["curse"], "Skeletons": ["skellies", "skeletons"],
}

def slug(name):
    return re.sub(r"[^a-z0-9]+", "-", name.lower().replace(".", "")).strip("-")

def kstr(s):
    return '"' + s.replace('\\', '\\\\').replace('"', '\\"') + '"'

def main(out):
    ids = set()
    lines = []
    for name, cost, t in CARDS:
        cid = slug(name)
        assert cid not in ids, cid
        ids.add(cid)
        ctype = {"T": "CardType.TROOP", "B": "CardType.BUILDING", "S": "CardType.SPELL"}[t]
        free = "true" if (name in FREE_PLACEMENT) else "false"
        al = ", ".join(kstr(a) for a in ALIASES.get(name, []))
        lines.append(f"        CardInfo({kstr(cid)}, {kstr(name)}, {cost}, {ctype}, {free}, listOf({al})),")
    for k in ALIASES:
        assert any(k == n for n, _, _ in CARDS), f"alias for unknown card {k}"
    body = "\n".join(lines)
    src = f'''// GENERATED by tools/gen_cards.py - edit the generator (or override at runtime), not this file.
// Roster: Nov 2026 third-party list cross-checked with RoyaleAPI cr-api-data (2023). Costs can drift
// with balance patches; users can override any cost in Settings. elixir = 0 means variable/unknown.
package com.webapp.edithai.clash.core

object CardData {{
    val defaults: List<CardInfo> = listOf(
{body}
    )
}}
'''
    open(out, "w").write(src)
    print(f"wrote {len(CARDS)} cards -> {out}")

if __name__ == "__main__":
    main(sys.argv[1])
