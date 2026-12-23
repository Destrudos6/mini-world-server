// 跑酷导入测试用的小地图文件（脚本生成，可复现）：JSON 跑酷地图、Sponge v3/v2 .schem、
// 原版结构 .nbt、Litematica .litematic（两区域、负尺寸、位打包跨 long 边界）以及各种坏文件。
import zlib from "node:zlib";

const T = { byte: 1, short: 2, int: 3, long: 4, float: 5, double: 6, byteArray: 7, string: 8, list: 9, compound: 10, intArray: 11, longArray: 12 };
const B = (v) => ({ t: T.byte, v });
const SH = (v) => ({ t: T.short, v });
const I = (v) => ({ t: T.int, v });
const LG = (v) => ({ t: T.long, v });
const FL = (v) => ({ t: T.float, v });
const S = (v) => ({ t: T.string, v });
const BA = (v) => ({ t: T.byteArray, v });
const IA = (v) => ({ t: T.intArray, v });
const LA = (v) => ({ t: T.longArray, v });
const LI = (elem, v) => ({ t: T.list, elem, v });
const C = (v) => ({ t: T.compound, v });

function str(s) {
  const b = Buffer.from(s, "utf8");
  const len = Buffer.alloc(2);
  len.writeUInt16BE(b.length);
  return Buffer.concat([len, b]);
}

function payload(d) {
  switch (d.t) {
    case T.byte: return Buffer.from([d.v & 0xff]);
    case T.short: { const b = Buffer.alloc(2); b.writeInt16BE(d.v); return b; }
    case T.int: { const b = Buffer.alloc(4); b.writeInt32BE(d.v); return b; }
    case T.long: { const b = Buffer.alloc(8); b.writeBigInt64BE(BigInt(d.v)); return b; }
    case T.float: { const b = Buffer.alloc(4); b.writeFloatBE(d.v); return b; }
    case T.double: { const b = Buffer.alloc(8); b.writeDoubleBE(d.v); return b; }
    case T.byteArray: {
      const len = Buffer.alloc(4); len.writeInt32BE(d.v.length);
      return Buffer.concat([len, Buffer.from(d.v)]);
    }
    case T.string: return str(d.v);
    case T.list: {
      const head = Buffer.alloc(5);
      head.writeUInt8(d.elem, 0);
      head.writeInt32BE(d.v.length, 1);
      return Buffer.concat([head, ...d.v.map((x) => payload(x))]);
    }
    case T.compound: {
      const parts = [];
      for (const [k, v] of Object.entries(d.v)) parts.push(Buffer.from([v.t]), str(k), payload(v));
      parts.push(Buffer.from([0]));
      return Buffer.concat(parts);
    }
    case T.intArray: {
      const len = Buffer.alloc(4); len.writeInt32BE(d.v.length);
      return Buffer.concat([len, ...d.v.map((x) => { const b = Buffer.alloc(4); b.writeInt32BE(x); return b; })]);
    }
    case T.longArray: {
      const len = Buffer.alloc(4); len.writeInt32BE(d.v.length);
      return Buffer.concat([len, ...d.v.map((x) => { const b = Buffer.alloc(8); b.writeBigInt64BE(BigInt(x)); return b; })]);
    }
    default: throw new Error("bad nbt type " + d.t);
  }
}

function nbtRoot(obj) {
  return Buffer.concat([Buffer.from([T.compound]), str(""), payload(C(obj))]);
}

function varints(values) {
  const out = [];
  for (const v of values) {
    let n = v;
    while (n >= 0x80) { out.push((n & 0x7f) | 0x80); n >>>= 7; }
    out.push(n);
  }
  return out;
}

/** grid[y][z][x] = block 字符串；palette { block: id }；返回 Sponge v3 .schem（gzip） */
function spongeV3(W, H, L, palette, grid) {
  const data = [];
  for (let y = 0; y < H; y++) for (let z = 0; z < L; z++) for (let x = 0; x < W; x++) {
    const b = (grid[y] && grid[y][z] && grid[y][z][x]) || "minecraft:air";
    if (!(b in palette)) throw new Error("palette 缺少 " + b);
    data.push(palette[b]);
  }
  const pal = {};
  for (const [name, id] of Object.entries(palette)) pal[name] = I(id);
  const sch = C({
    Version: I(3),
    DataVersion: I(4000),
    Width: SH(W), Height: SH(H), Length: SH(L),
    Blocks: C({
      Palette: C(pal),
      Data: BA(varints(data)),
      BlockEntities: LI(T.compound, []),
    }),
  });
  return zlib.gzipSync(nbtRoot({ Schematic: sch }));
}

function spongeV2(W, H, L, palette, grid) {
  const data = [];
  for (let y = 0; y < H; y++) for (let z = 0; z < L; z++) for (let x = 0; x < W; x++) {
    const b = (grid[y] && grid[y][z] && grid[y][z][x]) || "minecraft:air";
    data.push(palette[b]);
  }
  const pal = {};
  for (const [name, id] of Object.entries(palette)) pal[name] = I(id);
  return zlib.gzipSync(nbtRoot({
    Version: I(2),
    DataVersion: I(2975),
    Width: SH(W), Height: SH(H), Length: SH(L),
    Palette: C(pal),
    BlockData: BA(varints(data)),
    BlockEntities: LI(T.compound, []),
  }));
}

function emptyGrid(W, H, L) {
  const g = [];
  for (let y = 0; y < H; y++) {
    const layer = [];
    for (let z = 0; z < L; z++) layer.push(new Array(W).fill("minecraft:air"));
    g.push(layer);
  }
  return g;
}

/** 立方体地图：用于 121×1×1 超大测试 */
function bigSponge(sx) {
  const g = emptyGrid(sx, 1, 1);
  for (let x = 0; x < sx; x++) g[0][0][x] = "minecraft:stone";
  return spongeV3(sx, 1, 1, { "minecraft:air": 0, "minecraft:stone": 1 }, g);
}

function structureNbt() {
  const palette = [
    C({ Name: S("minecraft:air") }),
    C({ Name: S("minecraft:stone") }),
    C({ Name: S("minecraft:oak_stairs"), Properties: C({ facing: S("west"), half: S("top") }) }),
    C({ Name: S("minecraft:chest") }),
    C({ Name: S("minecraft:spawner") }),
    C({ Name: S("minecraft:oak_planks") }),
  ];
  const blocks = [];
  const add = (x, y, z, state, nbt) => {
    const o = { pos: LI(T.int, [I(x), I(y), I(z)]), state: I(state) };
    if (nbt) o.nbt = nbt;
    blocks.push(C(o));
  };
  for (const z of [0, 1]) for (const x of [0, 1, 2, 3, 4, 5]) add(x, 0, z, 1);
  add(0, 1, 0, 3, C({ Items: LI(T.compound, [C({ Slot: B(0), id: S("minecraft:diamond"), count: B(1) })]) }));
  add(1, 1, 0, 2);
  add(2, 1, 0, 4);
  add(1, 1, 1, 5);
  return zlib.gzipSync(nbtRoot({
    DataVersion: I(4000),
    size: LI(T.int, [I(6), I(2), I(2)]),
    palette: LI(T.compound, palette),
    blocks: LI(T.compound, blocks),
    entities: LI(T.compound, []),
  }));
}

function paletteCompound(entries) {
  const out = {};
  for (const [name, props] of entries) {
    const o = { Name: S(name) };
    if (props) o.Properties = C(Object.fromEntries(Object.entries(props).map(([k, v]) => [k, S(v)])));
    out[name] = C(o);
  }
  return Object.values(out);
}

function packBits(values, bits) {
  const nLongs = Math.ceil((values.length * bits) / 64);
  const arr = new Array(nLongs).fill(0n);
  const mask = (1n << 64n) - 1n;
  for (let i = 0; i < values.length; i++) {
    const v = BigInt(values[i]);
    const off = i * bits;
    const li = Math.floor(off / 64), bit = off % 64;
    arr[li] |= (v << BigInt(bit)) & mask;
    if (bit + bits > 64) arr[li + 1] |= v >> BigInt(64 - bit);
  }
  return arr.map((x) => BigInt.asIntN(64, x));
}

function litematic() {
  // 区域 A：3×2×2，地板石头、楼梯（带状态）、水、TNT
  const palA = paletteCompound([
    ["minecraft:air", null],
    ["minecraft:stone", null],
    ["minecraft:oak_stairs", { facing: "east", half: "bottom" }],
    ["minecraft:water", null],
    ["minecraft:tnt", null],
  ]);
  const valsA = new Array(12).fill(0);
  const idxA = (x, y, z) => y * (3 * 2) + z * 3 + x;
  for (let z = 0; z < 2; z++) for (let x = 0; x < 3; x++) valsA[idxA(x, 0, z)] = 1;
  valsA[idxA(1, 1, 0)] = 2;
  valsA[idxA(0, 1, 0)] = 3; // 水 -> 清除
  valsA[idxA(2, 1, 0)] = 4; // TNT -> 清除
  const regionA = C({
    Position: C({ x: I(0), y: I(0), z: I(0) }),
    Size: C({ x: I(3), y: I(2), z: I(2) }),
    BlockStatePalette: LI(T.compound, palA),
    BlockStates: LA(packBits(valsA, 3)),
    Entities: LI(T.compound, []),
    TileEntities: LI(T.compound, []),
  });

  // 区域 B：位置 x=10、尺寸 x=-4（负尺寸，实际范围 x=7..10），4×2×3
  // 金块放在容器序号 21（位偏移 63，3 位跨 long 边界）；序号 22（偏移 66）放橡木板
  const palB = paletteCompound([
    ["minecraft:air", null],
    ["minecraft:stone", null],
    ["minecraft:gold_block", null],
    ["minecraft:oak_planks", null],
    ["minecraft:tnt", null],
    ["minecraft:water", null],
  ]);
  const valsB = new Array(24).fill(0);
  const idxB = (x, y, z) => y * (4 * 3) + z * 4 + x;
  for (let z = 0; z < 3; z++) for (let x = 0; x < 4; x++) valsB[idxB(x, 0, z)] = 1;
  valsB[21] = 2; // x=1,y=1,z=2 -> 局部 (8,1,2)
  valsB[22] = 3; // x=2,y=1,z=2 -> 局部 (9,1,2)
  const regionB = C({
    Position: C({ x: I(10), y: I(0), z: I(0) }),
    Size: C({ x: I(-4), y: I(2), z: I(3) }),
    BlockStatePalette: LI(T.compound, palB),
    BlockStates: LA(packBits(valsB, 3)),
    Entities: LI(T.compound, []),
    TileEntities: LI(T.compound, []),
  });

  return zlib.gzipSync(nbtRoot({
    MinecraftDataVersion: I(4000),
    Version: I(6),
    Metadata: C({ Name: S("multi"), EnclosingSize: C({ x: I(11), y: I(2), z: I(3) }) }),
    Regions: C({ A: regionA, B: regionB }),
  }));
}

export function makeFixtures(base) {
  // JSON 跑酷地图：id 与内置 classic_steps 冲突（应自动改名 classic_steps_2）
  const mapJson = {
    id: "classic_steps",
    name: "JSON 原名字",
    difficulty: "高手",
    tags: ["测试", "导入"],
    description: "链接导入测试图",
    size: [6, 2, 1],
    palette: {
      S: "minecraft:stone",
      T: "minecraft:oak_stairs[facing=east,half=bottom]",
      X: "minecraft:tnt",
    },
    layers: [["SSSSTS"], ["...X.."]],
    start: [0, 1, 0],
    checkpoints: [[2, 1, 0]],
    finish: [5, 1, 0],
    spawn_yaw: -90,
    time_limit: 0,
  };

  // Sponge v3：5×3×3，边缘空一圈（裁剪后 4×3×3），含楼梯/梯子/脚手架/危险方块/水
  const g = emptyGrid(5, 3, 3);
  for (let z = 0; z < 3; z++) for (let x = 0; x <= 3; x++) g[0][z][x] = "minecraft:stone";
  g[1][0][0] = "minecraft:water";
  g[1][0][1] = "minecraft:oak_stairs[facing=east,half=bottom]";
  g[1][0][2] = "minecraft:ladder[facing=north]";
  g[1][0][3] = "minecraft:stone"; // 梯子东边有实心方块：显式 facing=north 不能被自动修正覆盖
  g[1][1][1] = "minecraft:tnt";
  g[1][1][2] = "minecraft:command_block";
  g[1][1][3] = "minecraft:structure_void";
  g[2][2][0] = "minecraft:scaffolding[bottom=true]";
  const course = spongeV3(5, 3, 3, {
    "minecraft:air": 0,
    "minecraft:stone": 1,
    "minecraft:oak_stairs[facing=east,half=bottom]": 2,
    "minecraft:ladder[facing=north]": 3,
    "minecraft:water": 4,
    "minecraft:tnt": 5,
    "minecraft:command_block": 6,
    "minecraft:structure_void": 7,
    "minecraft:scaffolding[bottom=true]": 8,
  }, g);

  // 未知方块：拒绝整个文件
  const gBad = emptyGrid(1, 1, 1);
  gBad[0][0][0] = "minecraft:not_a_real_block";
  const unknown = spongeV3(1, 1, 1, { "minecraft:air": 0, "minecraft:not_a_real_block": 1 }, gBad);

  // Sponge v2：2×2×1
  const g2 = emptyGrid(2, 2, 1);
  g2[0][0][0] = "minecraft:stone";
  g2[0][0][1] = "minecraft:stone";
  g2[1][0][0] = "minecraft:oak_planks";
  const legacyV2 = spongeV2(2, 2, 1, { "minecraft:air": 0, "minecraft:stone": 1, "minecraft:oak_planks": 2 }, g2);

  // 旧版 MCEdit .schematic（应提示不支持）
  const oldSchem = zlib.gzipSync(nbtRoot({
    Materials: S("Alpha"),
    Width: SH(1), Height: SH(1), Length: SH(1),
    Blocks: BA([1]), Data: BA([0]),
  }));

  const fixedRetry = Buffer.from(JSON.stringify({
    id: "fixed_retry",
    name: "修好的图",
    difficulty: "进阶",
    tags: ["测试", "导入"],
    description: "重试成功后导入",
    size: [3, 2, 1],
    palette: { S: "minecraft:stone", P: "minecraft:oak_planks" },
    layers: [["SSP"], ["..."]],
    start: [0, 1, 0],
    checkpoints: [],
    finish: [2, 1, 0],
    spawn_yaw: 0,
    time_limit: 75,
  }));

  // 单层平图（裁剪后 6×1×1，转换时应自动补一层顶部空气 → 6×2×1）
  const gFlat = emptyGrid(6, 1, 1);
  for (let x = 0; x < 6; x++) gFlat[0][0][x] = "minecraft:stone";
  const flat = spongeV3(6, 1, 1, { "minecraft:air": 0, "minecraft:stone": 1 }, gFlat);

  // 高度正好 200 层（达到 MAX_SY）：顶部没法再留空气，应明确报错
  const gTall = emptyGrid(1, 200, 1);
  for (let y = 0; y < 200; y++) gTall[y][0][0] = "minecraft:stone";
  const tall = spongeV3(1, 200, 1, { "minecraft:air": 0, "minecraft:stone": 1 }, gTall);

  // 畸形 varint：6 个字节都带续位，第 6 字节前必须拒绝（不能左移溢出静默错块）
  const badVarint = zlib.gzipSync(nbtRoot({
    Schematic: C({
      Version: I(3),
      DataVersion: I(4000),
      Width: SH(1), Height: SH(1), Length: SH(1),
      Blocks: C({
        Palette: C({ "minecraft:air": I(0), "minecraft:stone": I(1) }),
        Data: BA([0x80, 0x80, 0x80, 0x80, 0x80, 0x00]),
        BlockEntities: LI(T.compound, []),
      }),
    }),
  }));

  // 合法 JSON 但字段类型不对（time_limit 是字符串）→ 应报「JSON 字段格式不对」
  const badField = Buffer.from(JSON.stringify({
    id: "bad_field",
    name: "坏字段",
    difficulty: "进阶",
    size: [3, 2, 1],
    palette: { S: "minecraft:stone" },
    layers: [["SSS"], ["..."]],
    start: [0, 1, 0],
    checkpoints: [],
    finish: [2, 1, 0],
    time_limit: "abc",
  }));

  // Litematica 极端负尺寸（Integer.MIN_VALUE）：必须中文报错，不能 NegativeArraySizeException/AIOOBE
  const badLite = zlib.gzipSync(nbtRoot({
    MinecraftDataVersion: I(4000),
    Version: I(6),
    Metadata: C({ Name: S("bad_lite") }),
    Regions: C({
      Bad: C({
        Position: C({ x: I(0), y: I(0), z: I(0) }),
        Size: C({ x: I(-2147483648), y: I(1), z: I(1) }),
        BlockStatePalette: LI(T.compound, paletteCompound([["minecraft:air", null], ["minecraft:stone", null]])),
        BlockStates: LA([0n]),
      }),
    }),
  }));

  // 路径 -> Buffer（/bad.json 可被测试替换成有效地图，用来测试失败后重试成功）
  const files = {
    "/map.json": Buffer.from(JSON.stringify(mapJson)),
    "/course.schem": course,
    "/structure.nbt": structureNbt(),
    "/multi.litematic": litematic(),
    "/legacy_v2.schem": legacyV2,
    "/bad.json": Buffer.from("{ 这不是合法的 JSON "),
    "/unknown.schem": unknown,
    "/big.schem": bigSponge(121),
    "/page.html": Buffer.from("<!DOCTYPE html><html><body>not a map</body></html>"),
    "/old.schem": oldSchem,
    "/archive.zip": Buffer.from([0x50, 0x4b, 0x03, 0x04, 0x00, 0x00, 0x00, 0x00]),
    "/flat.schem": flat,
    "/tall.schem": tall,
    "/bad_varint.schem": badVarint,
    "/bad_field.json": badField,
    "/bad_litematic.litematic": badLite,
  };
  return { files, fixedRetry, base };
}

/** 和 Java 端一致的草稿 id：imp_ + sha256(url) 前 8 个十六进制字符 */
export function draftIdForUrl(url, sha256hex) {
  return "imp_" + sha256hex(url).slice(0, 8);
}
