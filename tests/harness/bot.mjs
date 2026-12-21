// 机器人玩家（mineflayer，离线账号）。测试服装了 ViaVersion/ViaBackwards，机器人用 BOT_VERSION（默认 26.1）协议进 26.3 服。
import mineflayer from "mineflayer";
import nbt from "prismarine-nbt";
import { sleep, plain } from "./util.mjs";

const VERSION = process.env.BOT_VERSION || "26.1";
const NOISE = /❤.*魔法值|^\s*\d+\/\d+❤/;

export class Bot {
  constructor(ctx, name) {
    this.ctx = ctx;
    this.name = name;
    this.msgs = []; // {t, kind: chat|bar|title, text, json}
    this.packs = []; // 收到的资源包请求 {url, hash, uuid}
    this.kicked = null;
    this.ended = false;
  }

  /** 进服；expectKick=true 时返回被踢原因 */
  async join({ acceptPack = false, expectKick = false, timeout = 45000 } = {}) {
    const b = mineflayer.createBot({
      host: "127.0.0.1", port: this.ctx.port, username: this.name, version: VERSION, auth: "offline",
      hideErrors: true, checkTimeoutInterval: 120000,
    });
    this.bot = b;
    const push = (kind, text, json) => {
      const m = { t: Date.now(), kind, text: plain(text), json };
      this.msgs.push(m);
      if (NOISE.test(m.text)) return; // AuraSkills 血量/魔法值动作栏，每秒好几条，不记进过程日志
      this.ctx.trace(`${this.name} ${kind === "chat" ? "聊天" : kind === "bar" ? "动作栏" : "标题"}：${m.text}`);
    };
    b.on("message", (jsonMsg, position) => {
      const text = jsonMsg.toString();
      if (!text.trim()) return;
      push(position === "game_info" ? "bar" : "chat", text, jsonMsg);
    });
    b.on("actionBar", (jsonMsg) => { const t = jsonMsg.toString(); if (t.trim()) push("bar", t, jsonMsg); });
    // 26.x 插件用 Player#sendActionBar 发的动作栏走 action_bar 包，mineflayer 不转成 actionBar 事件，这里直接接
    b._client.on("action_bar", (data) => {
      try {
        const t = textOf(data?.text ?? data);
        if (t.trim()) push("bar", t, data);
      } catch (e) { this.ctx.trace(`${this.name} 解析动作栏失败：${e.message}`); }
    });
    b.on("title", (text) => push("title", textOf(text), null));
    // 资源包：直接处理原始数据包（mineflayer 自带的 denyResourcePack 在新协议下会多发一个坏包，把连接弄坏）
    b._client.on("add_resource_pack", (d) => {
      this.packs.push({ url: d.url, hash: d.hash, uuid: d.uuid, forced: d.forced, prompt: d.promptMessage, t: Date.now() });
      this.ctx.trace(`${this.name} 收到资源包请求：${d.url} sha1=${d.hash} 必须=${d.forced}`);
      const send = (result) => b._client.write("resource_pack_receive", { uuid: d.uuid, result });
      if (acceptPack) { send(3); setTimeout(() => send(0), 300); } // 3 = 已接受，0 = 加载成功
      else send(1); // 1 = 拒绝
    });
    b.on("windowOpen", (w) => this.ctx.trace(`${this.name} 打开界面：${plain(textOf(w.title))}`));
    b.on("kicked", (reason) => { this.kicked = plain(typeof reason === "string" ? reason : JSON.stringify(reason)); this.ctx.trace(`${this.name} 被踢：${this.kicked}`); });
    b.on("end", () => { this.ended = true; });
    b.on("error", (e) => this.ctx.trace(`${this.name} 出错：${e.message}`));

    const r = await Promise.race([
      new Promise((res) => b.once("spawn", () => res("spawn"))),
      new Promise((res) => b.once("kicked", () => res("kicked"))),
      new Promise((res) => b.once("end", () => res("end"))),
      sleep(timeout).then(() => "timeout"),
    ]);
    if (expectKick) {
      if (r === "spawn") throw new Error(`${this.name} 本该进不来，却进服了`);
      await sleep(300);
      return this.kicked || r;
    }
    if (r !== "spawn") throw new Error(`${this.name} 进服失败：${r} ${this.kicked || ""}`);
    await sleep(1500);
    return this;
  }

  async quit() {
    if (this.bot && !this.ended) {
      this.bot.quit();
      for (let i = 0; i < 20 && !this.ended; i++) await sleep(100);
    }
  }

  mark() { return this.msgs.length; }

  /** 等一条消息（聊天、动作栏、标题都算），只看 since 之后的 */
  async waitMsg(re, timeout = 10000, since = 0) {
    const t0 = Date.now();
    while (Date.now() - t0 < timeout) {
      for (let i = since; i < this.msgs.length; i++) if (re.test(this.msgs[i].text)) return this.msgs[i];
      if (this.ended) break;
      await sleep(100);
    }
    const recent = this.msgs.slice(since).slice(-8).map((m) => "  · " + m.text).join("\n") || "  （没有收到任何消息）";
    throw new Error(`${this.name} 等了 ${timeout / 1000} 秒没收到 ${re}。最近收到：\n${recent}`);
  }

  /** 发命令（不带 /），返回发之前的消息位置，方便 waitMsg */
  cmd(c) {
    const m = this.mark();
    this.ctx.trace(`${this.name} 输入：/${c}`);
    this.bot.chat("/" + c);
    return m;
  }

  /** 发命令并等回复 */
  async ask(c, re, timeout = 10000) {
    const m = this.cmd(c);
    return this.waitMsg(re, timeout, m);
  }

  // ---------- 箱子界面 ----------
  async waitWindow(titleRe, timeout = 8000) {
    const t0 = Date.now();
    while (Date.now() - t0 < timeout) {
      const w = this.bot.currentWindow;
      // 界面的格子内容比「打开界面」晚一个包到，等有东西了再返回
      if (w && (!titleRe || titleRe.test(plain(textOf(w.title)))) && (w.slots.slice(0, w.inventoryStart ?? w.slots.length).some(Boolean) || Date.now() - t0 > 2500)) {
        // 服务器有时紧接着又开一次同名界面（窗口号变了），点旧窗口的格子会被忽略：等一下确认窗口没换
        await sleep(400);
        if (this.bot.currentWindow === w) return w;
        continue;
      }
      await sleep(100);
    }
    const w = this.bot.currentWindow;
    throw new Error(`${this.name} 等了 ${timeout / 1000} 秒没打开界面 ${titleRe || ""}（当前：${w ? plain(textOf(w.title)) : "没有界面"}）`);
  }

  /** 界面里每格的名字（自定义名优先） */
  slots(w = this.bot.currentWindow) {
    const out = [];
    if (!w) return out;
    const n = w.inventoryStart ?? w.slots.length;
    for (let i = 0; i < n; i++) {
      const it = w.slots[i];
      if (!it) continue;
      out.push({ slot: i, name: itemName(it), item: it.name, lore: itemLore(it) });
    }
    return out;
  }

  findSlot(nameRe, w = this.bot.currentWindow) {
    return this.slots(w).find((s) => nameRe.test(s.name));
  }

  async click(slotOrRe, { button = 0, mode = 0, title } = {}) {
    const w = this.bot.currentWindow;
    if (!w) throw new Error(`${this.name} 想点按钮，但没有打开的界面`);
    let slot = slotOrRe;
    if (slotOrRe instanceof RegExp) {
      const s = this.findSlot(slotOrRe, w);
      if (!s) throw new Error(`界面「${plain(textOf(w.title))}」里找不到按钮 ${slotOrRe}。有：${this.slots(w).map((x) => `${x.slot}:${x.name}`).join("、")}`);
      slot = s.slot;
    }
    this.ctx.trace(`${this.name} 点「${plain(textOf(w.title))}」第 ${slot} 格（${itemName(w.slots[slot]) || "空"}）${title ? "" : ""}`);
    await this.bot.clickWindow(slot, button, mode);
    await sleep(400);
  }

  closeWindow() {
    if (this.bot.currentWindow) this.bot.closeWindow(this.bot.currentWindow);
  }

  // ---------- 背包 ----------
  inventory() {
    return this.bot.inventory.items().map((it) => ({ name: itemName(it), item: it.name, count: it.count, slot: it.slot }));
  }
  has(re) {
    return this.inventory().find((i) => re.test(i.name) || re.test(i.item));
  }
  async waitItem(re, timeout = 10000) {
    const t0 = Date.now();
    while (Date.now() - t0 < timeout) {
      const it = this.has(re);
      if (it) return it;
      await sleep(200);
    }
    throw new Error(`${this.name} 等了 ${timeout / 1000} 秒背包里没有 ${re}。背包：${this.inventory().map((i) => i.name + "×" + i.count).join("、") || "空"}`);
  }
  async hold(re) {
    const it = this.bot.inventory.items().find((i) => re.test(itemName(i)) || re.test(i.name));
    if (!it) throw new Error(`${this.name} 背包里没有 ${re}`);
    await this.bot.equip(it, "hand");
    await sleep(300);
    return it;
  }

  get pos() { return this.bot.entity.position; }
  get mode() { return this.bot.game.gameMode; }

  /** 屏幕右侧记分板（mineflayer 解析的当前 sidebar）：{title, lines}，没有就是 null */
  sidebar() {
    const sb = this.bot.scoreboard?.sidebar;
    if (!sb) return null;
    return {
      title: plain(sb.title?.toString?.() ?? ""),
      lines: sb.items.map((i) => plain(i.displayName?.toString?.() ?? i.name)),
    };
  }

  /** 当前屏幕上的 BossBar 标题（纯文字） */
  bossBarTitles() {
    return (this.bot.bossBars || []).map((b) => {
      const t = b.title;
      if (typeof t === "string") return plain(t);
      try {
        if (t && typeof t.toString === "function" && (t.json || typeof t.toJSON === "function")) return plain(t.toString());
      } catch {}
      return plain(textOf(t));
    });
  }
}

export function itemName(it) {
  if (!it) return "";
  try {
    if (it.customName) return plain(textOf(it.customName));
  } catch {}
  return it.displayName || it.name;
}
export function itemLore(it) {
  try {
    return (it.customLore || []).map((x) => plain(textOf(x))).join(" / ");
  } catch { return ""; }
}
/** 物品名字/说明可能是 JSON 字符串、NBT（26.x 是 NBT 复合标签）或聊天组件，统一转成纯文字 */
function textOf(v) {
  if (v == null) return "";
  if (typeof v === "string") {
    try { return flatten(JSON.parse(v)); } catch { return v; }
  }
  if (v.type && v.value !== undefined) return flatten(nbt.simplify(v));
  return flatten(v);
}
function flatten(j) {
  if (j == null) return "";
  // 一半是 NBT 的组件：{text:{type:"string",value:"…"}, color:{…}}
  if (typeof j === "object" && !Array.isArray(j) && Object.values(j).some((x) => x && typeof x === "object" && "type" in x && "value" in x))
    j = nbt.simplify({ type: "compound", value: j });
  if (typeof j === "string" || typeof j === "number") return String(j);
  if (Array.isArray(j)) return j.map(flatten).join("");
  let s = j.text ?? j[""] ?? "";
  if (j.extra) s += flatten(j.extra);
  return s;
}
