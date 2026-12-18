#!/usr/bin/env python3
"""
自动补全商店：按合成配方从「原材料价」推算其他物品价格，追加到 shop.txt 末尾。
  python3 scripts/gen_shop.py <数据目录>
数据目录里要有：items.json（客户端 assets/minecraft/items 的物品 ID 列表）、zh_cn.json、
data/minecraft/recipe/*.json、data/minecraft/tags/item/*.json、data/minecraft/enchantment/*.json（来自服务端 jar）。
shop.txt 里手写的部分（标记行以上）保持不动，标记行以下每次重新生成。
"""
import glob
import json
import math
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MARK = "# ---- 以下由 scripts/gen_shop.py 自动生成，别手改（要改价格就挪到上面手写区） ----"

# 原材料单价（金币/个）。参考：专注 25 分钟 = 10 金币 ≈ 一组原木。
BASE = {
    # 地表 / 自然方块
    "dirt": 0.05, "coarse_dirt": 0.06, "rooted_dirt": 0.1, "podzol": 0.15, "mycelium": 0.3, "grass_block": 0.25, "mud": 0.08,
    "sand": 0.06, "red_sand": 0.08, "gravel": 0.06, "clay_ball": 0.05, "snowball": 0.02, "ice": 0.15, "packed_ice": 1.2,
    "cobblestone": 0.08, "stone": 0.11, "cobbled_deepslate": 0.09, "deepslate": 0.11, "andesite": 0.09, "diorite": 0.09,
    "granite": 0.09, "tuff": 0.12, "calcite": 0.35, "dripstone_block": 0.3, "pointed_dripstone": 0.12, "moss_block": 0.3,
    "pale_moss_block": 0.35, "sculk": 0.8, "sculk_vein": 0.3, "sculk_sensor": 6, "sculk_catalyst": 10, "sculk_shrieker": 12,
    "obsidian": 1.5, "crying_obsidian": 3, "magma_block": 0.6, "netherrack": 0.04, "soul_sand": 0.15, "soul_soil": 0.15,
    "basalt": 0.12, "blackstone": 0.1, "glowstone_dust": 0.3, "end_stone": 0.2, "purpur_block": 0.8, "terracotta": 0.25,
    "mud_bricks": 0.2, "amethyst_shard": 0.6, "amethyst_block": 2.4, "small_amethyst_bud": 1, "medium_amethyst_bud": 1.5,
    "large_amethyst_bud": 2, "amethyst_cluster": 3, "prismarine_shard": 0.5, "prismarine_crystals": 0.6, "sponge": 8, "wet_sponge": 8,
    "honeycomb": 0.6, "honey_bottle": 0.8, "sea_lantern": 4, "glow_lichen": 0.1, "cobweb": 0.6, "suspicious_sand": 1,
    "suspicious_gravel": 1, "warped_wart_block": 0.4, "nether_wart_block": 0.4, "shroomlight": 1, "crimson_nylium": 0.2,
    "warped_nylium": 0.2, "resin_clump": 0.4, "copper_ore": 0.3, "chorus_fruit": 0.3, "chorus_flower": 2,
    "end_rod": 2, "sniffer_egg": 30, "turtle_egg": 6, "frogspawn": 2, "ochre_froglight": 3, "verdant_froglight": 3,
    "pearlescent_froglight": 3, "bee_nest": 8, "beehive": 6, "decorated_pot": 2, "lodestone": 40,
    # 木头（原木 1 个）
    **{f"{w}_log": 0.16 for w in ["oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak"]},
    "crimson_stem": 0.18, "warped_stem": 0.18, "bamboo_block": 0.25, "bamboo": 0.03, "mangrove_roots": 0.15,
    # 矿物
    "coal": 0.4, "charcoal": 0.3, "raw_iron": 0.7, "iron_ingot": 0.8, "iron_nugget": 0.09, "raw_copper": 0.25, "copper_ingot": 0.3,
    "raw_gold": 1.2, "gold_ingot": 1.3, "gold_nugget": 0.15, "redstone": 0.2, "lapis_lazuli": 0.4, "diamond": 8, "emerald": 3,
    "quartz": 0.3, "flint": 0.15, "echo_shard": 15,
    # 植物 / 农作物
    "wheat": 0.08, "wheat_seeds": 0.03, "beetroot": 0.08, "beetroot_seeds": 0.03, "carrot": 0.08, "potato": 0.08,
    "poisonous_potato": 0.05, "melon_slice": 0.04, "pumpkin": 0.3, "sugar_cane": 0.05, "cactus": 0.08, "kelp": 0.03,
    "sweet_berries": 0.06, "glow_berries": 0.1, "cocoa_beans": 0.1, "nether_wart": 0.15, "apple": 0.3, "brown_mushroom": 0.08,
    "red_mushroom": 0.08, "crimson_fungus": 0.15, "warped_fungus": 0.15, "crimson_roots": 0.05, "warped_roots": 0.05,
    "nether_sprouts": 0.05, "weeping_vines": 0.06, "twisting_vines": 0.06, "vine": 0.04, "lily_pad": 0.1, "seagrass": 0.03,
    "sea_pickle": 0.15, "short_grass": 0.02, "tall_grass": 0.03, "fern": 0.02, "large_fern": 0.03, "dead_bush": 0.03,
    "hanging_roots": 0.04, "spore_blossom": 2, "big_dripleaf": 0.3, "small_dripleaf": 0.3, "azalea": 0.3, "flowering_azalea": 0.4,
    "pitcher_pod": 2, "torchflower_seeds": 2, "pitcher_plant": 2.5, "torchflower": 2.5, "chorus_plant": 0.3, "moss_carpet": 0.2,
    "pink_petals": 0.05, "wildflowers": 0.05, "leaf_litter": 0.03, "bush": 0.03, "firefly_bush": 0.3, "cactus_flower": 0.3,
    "short_dry_grass": 0.02, "tall_dry_grass": 0.03, "pale_hanging_moss": 0.1, "open_eyeblossom": 0.3, "closed_eyeblossom": 0.3,
    "egg": 0.05, "brown_egg": 0.05, "blue_egg": 0.05, "milk_bucket": 1.6,
    **{f: 0.05 for f in ["dandelion", "poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip", "orange_tulip", "white_tulip",
                         "pink_tulip", "oxeye_daisy", "cornflower", "lily_of_the_valley", "sunflower", "lilac", "rose_bush", "peony",
                         "wither_rose", "golden_dandelion"]},
    **{f"{w}_sapling": 0.1 for w in ["oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "cherry", "pale_oak"]},
    "mangrove_propagule": 0.1,
    **{f"{w}_leaves": 0.03 for w in ["oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak", "azalea", "flowering_azalea"]},
    # 生物掉落
    "bone": 0.1, "string": 0.08, "gunpowder": 0.25, "spider_eye": 0.12, "rotten_flesh": 0.03, "ender_pearl": 1.5, "blaze_rod": 1.5,
    "ghast_tear": 4, "slime_ball": 0.5, "leather": 0.4, "feather": 0.08, "rabbit_hide": 0.15, "rabbit_foot": 1.5, "ink_sac": 0.15,
    "glow_ink_sac": 0.4, "phantom_membrane": 1.2, "shulker_shell": 25, "nautilus_shell": 6, "turtle_scute": 3, "armadillo_scute": 1,
    "breeze_rod": 3, "magma_cream": 0.8, "beef": 0.25, "porkchop": 0.25, "chicken": 0.2, "mutton": 0.2, "rabbit": 0.25, "cod": 0.15,
    "salmon": 0.18, "tropical_fish": 0.3, "pufferfish": 0.4, "white_wool": 0.2, "goat_horn": 10, "saddle": 6, "name_tag": 6,
    "music_disc_13": 15, "experience_bottle": 1.5, "wither_skeleton_skull": 25, "skeleton_skull": 10, "zombie_head": 10,
    "creeper_head": 10, "piglin_head": 10, "disc_fragment_5": 5, "blaze_powder": 0.8, "trial_key": 8, "ominous_trial_key": 20,
    "ominous_bottle": 8, "totem_of_undying": 200, "scute": 3, "rabbit_stew": 1.5, "bowl": 0.05, "sugar": 0.05,
    "cod_bucket": 1.2, "salmon_bucket": 1.2, "tropical_fish_bucket": 1.4, "pufferfish_bucket": 1.4, "axolotl_bucket": 6,
    "tadpole_bucket": 2, "powder_snow_bucket": 1.2, "water_bucket": 1, "lava_bucket": 1.5,
    "armor_stand": 0.6, "painting": 0.3, "item_frame": 0.6,
    # 战利品 / 结构
    "heart_of_the_sea": 0, "coast_armor_trim_smithing_template": 30, "netherite_upgrade_smithing_template": 0,
    "flow_banner_pattern": 15, "guster_banner_pattern": 15, "globe_banner_pattern": 15, "piglin_banner_pattern": 15,
    "skull_banner_pattern": 15, "creeper_banner_pattern": 10, "mojang_banner_pattern": 15, "flower_banner_pattern": 8,
    "bordure_indented_banner_pattern": 10, "field_masoned_banner_pattern": 10,
    "golden_apple": 12, "enchanted_book": 0, "glistering_melon_slice": 1.4, "golden_carrot": 1.3,
}
# 有些自然方块的「家族」：附带变体（比如 _wood、stripped_）按配方自动推，不用写
for m in ["music_disc_cat", "music_disc_blocks", "music_disc_chirp", "music_disc_far", "music_disc_mall", "music_disc_mellohi",
          "music_disc_stal", "music_disc_strad", "music_disc_ward", "music_disc_11", "music_disc_wait", "music_disc_otherside",
          "music_disc_pigstep", "music_disc_relic", "music_disc_creator", "music_disc_creator_music_box", "music_disc_precipice",
          "music_disc_tears", "music_disc_lava_chicken"]:
    BASE[m] = 30
for t in ["sentry", "dune", "wild", "ward", "eye", "vex", "tide", "snout", "rib", "spire", "wayfinder", "shaper", "silence",
          "raiser", "host", "flow", "bolt"]:
    BASE[f"{t}_armor_trim_smithing_template"] = 30
for s in ["angler", "archer", "arms_up", "blade", "brewer", "burn", "danger", "explorer", "flow", "friend", "guster", "heart",
          "heartbreak", "howl", "miner", "mourner", "plenty", "prize", "scrape", "sheaf", "shelter", "skull", "snort"]:
    BASE[f"{s}_pottery_sherd"] = 6
for c in ["white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue",
          "brown", "green", "red", "black"]:
    BASE.setdefault(f"{c}_wool", 0.22)

for c in ["white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue",
          "brown", "green", "red", "black"]:
    BASE.setdefault(f"{c}_concrete", 0.15)
for w in ["oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak"]:
    BASE[f"stripped_{w}_log"] = 0.17
    BASE[f"stripped_{w}_wood"] = 0.23
BASE.update({"stripped_crimson_stem": 0.19, "stripped_warped_stem": 0.19, "stripped_crimson_hyphae": 0.25, "stripped_warped_hyphae": 0.25,
             "stripped_bamboo_block": 0.26, "brown_mushroom_block": 0.1, "red_mushroom_block": 0.1, "mushroom_stem": 0.1,
             "carved_pumpkin": 0.35, "gilded_blackstone": 2, "chainmail_helmet": 6, "chainmail_chestplate": 10,
             "chainmail_leggings": 8, "chainmail_boots": 5, "iron_horse_armor": 8, "golden_horse_armor": 12, "diamond_horse_armor": 30,
             # 精准采集的矿石：比掉落物贵一点
             "coal_ore": 0.8, "iron_ore": 1.2, "copper_ore": 0.5, "gold_ore": 2, "redstone_ore": 1.2, "lapis_ore": 1.5, "diamond_ore": 14,
             "emerald_ore": 6, "nether_gold_ore": 0.8, "nether_quartz_ore": 0.6, "deepslate_coal_ore": 0.9, "deepslate_iron_ore": 1.3,
             "deepslate_copper_ore": 0.6, "deepslate_gold_ore": 2.1, "deepslate_redstone_ore": 1.3, "deepslate_lapis_ore": 1.6,
             "deepslate_diamond_ore": 15, "deepslate_emerald_ore": 7})
for c in ["tube", "brain", "bubble", "fire", "horn"]:
    BASE.update({f"{c}_coral": 0.4, f"{c}_coral_block": 0.5, f"{c}_coral_fan": 0.3,
                 f"dead_{c}_coral": 0.15, f"dead_{c}_coral_block": 0.2, f"dead_{c}_coral_fan": 0.12})

# 不卖：特殊、Boss、创造模式专用、拿不到的
EXCLUDE = re.compile(r"(_spawn_egg$|^command_block|command_block_minecart$|^structure_|^jigsaw$|^barrier$|^light$|^debug_stick$|"
                     r"^bedrock$|^end_portal_frame$|^reinforced_deepslate$|^spawner$|^trial_spawner$|^vault$|^knowledge_book$|"
                     r"^dragon_egg$|^dragon_head$|^dragon_breath$|^elytra$|^nether_star$|^beacon$|^enchanted_golden_apple$|"
                     r"^heavy_core$|^mace$|^trident$|^heart_of_the_sea$|^conduit$|netherite|^ancient_debris$|^petrified_oak_slab$|"
                     r"^player_head$|^written_book$|^filled_map$|^potion$|^splash_potion$|^lingering_potion$|^tipped_arrow$|"
                     r"^suspicious_stew$|^budding_amethyst$|^infested_|^farmland$|^dirt_path$|^test_|^air$|^bundle$|_bundle$|"
                     r"^firework_star$|^firework_rocket$|^enchanted_book$|^ominous_|^trial_key$|^frogspawn$|^chorus_plant$|"
                     r"^tadpole_bucket$|^axolotl_bucket$|^sculk_shrieker$|^written_book|^map$|^recovery_compass$|^end_crystal$|"
                     r"^shulker_box$|_shulker_box$|^shulker_shell$|^lodestone$|^wither_skeleton_skull$|^totem_of_undying$|"
                     r"^sniffer_egg$|^echo_shard$|^disc_fragment_5$|^music_disc_|^creaking_heart$|^spawner|^bedrock|^suspicious_)")

NOSTACK = re.compile(r"(_sword|_pickaxe|_axe|_shovel|_hoe|_helmet|_chestplate|_leggings|_boots|^bow$|^crossbow$|^shield$|_boat$|_raft$|"
                     r"minecart$|^saddle$|_horse_armor$|^totem|_bucket$|^fishing_rod$|^carrot_on_a_stick$|^warped_fungus_on_a_stick$|"
                     r"^flint_and_steel$|^shears$|_bed$|^cake$|^brush$|^spyglass$|^goat_horn$|_banner_pattern$|_stew$|^beetroot_soup$|"
                     r"_harness$|^wolf_armor$|^turtle_helmet$|_smithing_template$|^name_tag$)")
STACK16 = re.compile(r"(^bucket$|_sign$|_hanging_sign$|^egg$|^brown_egg$|^blue_egg$|^ender_pearl$|^snowball$|_banner$|^honey_bottle$|"
                     r"^armor_stand$|^written_book$|^writable_book$|^wind_charge$)")

CAT_OF = {"building": "建材", "redstone": "红石", "equipment": "装备", "food": "食物农牧", "misc": "其他", "blocks": "建材"}


def main():
    d = sys.argv[1]
    items = json.load(open(os.path.join(d, "items.json")))
    lang = json.load(open(os.path.join(d, "zh_cn.json"), encoding="utf-8"))
    name = lambda i: lang.get(f"item.minecraft.{i}") or lang.get(f"block.minecraft.{i}") or i

    tags = {}
    for f in glob.glob(os.path.join(d, "data/minecraft/tags/item/**/*.json"), recursive=True):
        rel = os.path.relpath(f, os.path.join(d, "data/minecraft/tags/item"))[:-5]
        tags["minecraft:" + rel] = json.load(open(f))["values"]

    def expand(ing, seen=None):
        if isinstance(ing, dict):
            ing = ing.get("item") or ing.get("tag") and "#" + ing["tag"] or ""
        if isinstance(ing, list):
            out = []
            for x in ing:
                out += expand(x, seen)
            return out
        if ing.startswith("#"):
            seen = seen or set()
            if ing in seen:
                return []
            seen.add(ing)
            out = []
            for v in tags.get(ing[1:], []):
                v = v["id"] if isinstance(v, dict) else v
                if v.startswith("#"):
                    out += expand(v, seen)
                else:
                    out.append(v)
            return out
        return [ing]

    recipes = {}  # result -> list of (ingredients list-of-alternatives, count, category, type)
    for f in glob.glob(os.path.join(d, "data/minecraft/recipe/*.json")):
        r = json.load(open(f))
        t = r["type"].split(":")[1]
        res = r.get("result")
        if not isinstance(res, dict) or "id" not in res:
            continue
        out = res["id"].split(":")[1]
        cnt = res.get("count", 1)
        if t == "crafting_shaped":
            keys = r["key"]
            ings = []
            for row in r["pattern"]:
                for ch in row:
                    if ch != " ":
                        ings.append(expand(keys[ch]))
        elif t == "crafting_shapeless":
            ings = [expand(x) for x in r["ingredients"]]
        elif t in ("smelting", "blasting", "smoking", "campfire_cooking"):
            ings = [expand(r["ingredient"]), ["minecraft:__fuel"]]
        elif t == "stonecutting":
            ings = [expand(r["ingredient"])]
        elif t == "smithing_transform":
            ings = [expand(r["template"]), expand(r["base"]), expand(r["addition"])]
        elif t == "crafting_transmute":
            ings = [expand(r["input"]), expand(r["material"])]
        else:
            continue
        recipes.setdefault(out, []).append((ings, cnt, r.get("category", "misc"), t))

    price = {k: v for k, v in BASE.items()}
    price["__fuel"] = 0.05
    cat = {}
    for _ in range(30):  # 反复推，直到稳定
        changed = False
        for out, rs in recipes.items():
            for ings, cnt, c, t in rs:
                total = 0
                ok = True
                for alts in ings:
                    vals = [price.get(a.split(":")[1]) for a in alts]
                    vals = [v for v in vals if v]
                    if not vals:
                        ok = False
                        break
                    total += min(vals)
                if not ok:
                    continue
                v = total / cnt * (1.0 if t == "stonecutting" else 1.08)
                if out in BASE:
                    continue
                if out not in price or v < price[out] - 1e-9:
                    price[out] = v
                    cat[out] = c
                    changed = True
        if not changed:
            break

    # 氧化 / 涂蜡的铜：和原版同价
    for i in items:
        if i not in price:
            b = re.sub(r"^(waxed_)?(exposed_|weathered_|oxidized_)?", "", i)
            if b != i and b in price:
                price[i] = price[b] * 1.1
            elif b != i and ("copper_" + b) in price:
                price[i] = price["copper_" + b] * 1.1

    # 手写区里已有的不重复
    lines = open(os.path.join(ROOT, "shop.txt"), encoding="utf-8").read().split("\n")
    if MARK in lines:
        lines = lines[:lines.index(MARK)]
    have = {l.split("|")[1] for l in lines if l.strip() and not l.startswith("#") and "|" in l}

    def category(i):
        if re.search(r"(dye$)", i):
            return "染料"
        if re.search(r"(_ore$|_ingot$|^raw_|_nugget$|^coal$|^charcoal$|^diamond$|^emerald$|^lapis_lazuli$|^quartz$|^amethyst_shard$|"
                     r"^(iron|gold|copper|diamond|emerald|lapis|redstone|coal|raw_iron|raw_gold|raw_copper|amethyst)_block$)", i):
            return "矿物"
        if re.search(r"(_sword|_pickaxe|_axe$|_shovel|_hoe$|_helmet|_chestplate|_leggings|_boots|^bow$|^crossbow$|^shield$|^arrow$|"
                     r"^spectral_arrow$|_horse_armor$|^wolf_armor$|_smithing_template$)", i):
            return "装备"
        if re.search(r"(_sapling$|_seeds$|^wheat$|^carrot$|^potato$|^beetroot$|^apple$|^bread$|^cooked_|^beef$|^porkchop$|^chicken$|"
                     r"^mutton$|^rabbit|^cod$|^salmon$|_stew$|^cake$|^cookie$|^pumpkin_pie$|^melon|^sugar|^egg$|_egg$|^milk|^honey|"
                     r"^sweet_berries$|^glow_berries$|^cocoa|^golden_carrot$|^golden_apple$|^bone_meal$|^dried_kelp|^baked_potato$|"
                     r"^beetroot_soup$|^hay_block$|^pumpkin$|^carved_pumpkin$|^nether_wart$|^kelp$|^cactus$|^sugar_cane$|^bamboo$|"
                     r"_mushroom$|^tropical_fish$|^pufferfish$|^leather$|^feather$|_wool$|^string$)", i):
            return "食物农牧"
        if re.search(r"(_pottery_sherd$|_banner_pattern$|_banner$|_carpet$|_candle$|^candle$|^flower_pot$|^painting$|^item_frame$|"
                     r"^glow_item_frame$|_head$|_skull$|^lantern$|^soul_lantern$|_glass_pane$|_stained_glass$|^decorated_pot$|"
                     r"^armor_stand$|_bed$|^bell$|_froglight$|^end_rod$|^sea_lantern$|^shroomlight$|_petals$|^lily_pad$|"
                     r"^dandelion$|^poppy$|_tulip$|^allium$|^azure_bluet$|^blue_orchid$|^oxeye_daisy$|^cornflower$|"
                     r"^lily_of_the_valley$|^sunflower$|^lilac$|^rose_bush$|^peony$|_coral|_leaves$|^vine$|^glow_lichen$|"
                     r"_terracotta$|_concrete$|_concrete_powder$|_glazed_terracotta$|_sign$|_hanging_sign$|_shelf$)", i):
            return "装饰"
        if re.search(r"(^netherrack$|^soul_|^basalt|blackstone|^crimson_|^warped_|^nether_|^quartz|^glowstone|^magma|^end_stone|"
                     r"^purpur|^chorus|^ender_|^blaze_|^ghast_|^shulker|^obsidian$|^crying_obsidian$|^respawn_anchor$|^shroomlight$)", i):
            return "下界末地"
        if re.search(r"(grass|fern$|bush$|_roots$|vines$|^seagrass$|wildflowers|leaf_litter|^pale_hanging_moss$|^mangrove_propagule$|"
                     r"_rose$|dandelion|_mushroom_block$|^mushroom_stem$|^pointed_dripstone$|^copper_torch$|^torch$)", i):
            return "装饰"
        if re.search(r"(_slab$|_stairs$|_wall$|_fence$|_fence_gate$|_planks$|bricks?$|tiles?$|^polished_|^chiseled_|^cut_|_log$|_wood$|"
                     r"_stem$|_hyphae$|_mosaic|sandstone|^mud|dirt$|^snow$|^snow_block$|_door$|_trapdoor$|^ladder$|^scaffolding$|_bars$|"
                     r"^glass|_copper$|_block$|deepslate|tuff|^stone|cobble|andesite|diorite|granite|_pillar$|^smooth_|prismarine|"
                     r"_grate$|^chain$|_chain$|^calcite$|^dripstone_block$|^clay$|^gravel$|^sand$|^red_sand$|^moss_block$|^ice$|^packed_ice$|"
                     r"^blue_ice$|^obsidian$|^terracotta$)", i):
            return "建材"
        c = cat.get(i)
        return CAT_OF.get(c, "其他")

    out = []
    skipped = []
    for i in items:
        if i in have or EXCLUDE.search(i):
            continue
        v = price.get(i)
        if not v:
            skipped.append(i)
            continue
        if NOSTACK.search(i):
            amount = 1
        else:
            cap = 16 if STACK16.search(i) else 64
            amount = cap if v <= 0.2 else min(cap, 16) if v <= 1 else 4 if v <= 6 else 1
        p = max(1, round(v * amount))
        unit = v
        lv = 25 if unit >= 60 else 15 if unit >= 20 else 8 if unit >= 6 else 0
        out.append((category(i), i, amount, p, lv))

    # 附魔书：全部附魔、每个等级（诅咒不卖）
    W = {10: 6, 5: 10, 2: 18, 1: 30}
    books = []
    for f in sorted(glob.glob(os.path.join(d, "data/minecraft/enchantment/*.json"))):
        e = os.path.basename(f)[:-5]
        if "curse" in e:
            continue
        j = json.load(open(f))
        for lvl in range(1, j["max_level"] + 1):
            base = W.get(j["weight"], 18)
            p = round(base * lvl ** 1.6)
            if e == "mending":
                p = 150
            lv = 25 if p >= 200 else 15 if p >= 100 else 5 if p >= 40 else 0
            books.append(("附魔书", f"book:{e}:{lvl}", 1, p, lv, f"附魔书·{lang.get('enchantment.minecraft.' + e, e)} {roman(lvl)}"))

    order = ["建材", "矿物", "食物农牧", "装饰", "红石", "装备", "下界末地", "染料", "其他"]
    out.sort(key=lambda x: (order.index(x[0]) if x[0] in order else 99, x[3] / x[2]))
    text = [MARK]
    for c, i, a, p, lv in out:
        text.append(f"{c}|{i}|{a}|{p}" + (f"|{lv}" if lv else ""))
    for c, i, a, p, lv, n in books:
        text.append(f"{c}|{i}|{a}|{p}|{lv}|{n}")
    open(os.path.join(ROOT, "shop.txt"), "w", encoding="utf-8").write("\n".join(lines).rstrip("\n") + "\n\n" + "\n".join(text) + "\n")
    print(f"生成 {len(out)} 件物品 + {len(books)} 本附魔书；没算出价格跳过 {len(skipped)} 件")
    print("跳过：", " ".join(skipped))


def roman(n):
    return ["", "I", "II", "III", "IV", "V"][n] if n <= 5 else str(n)


if __name__ == "__main__":
    main()
