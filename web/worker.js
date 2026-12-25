// 迷你世界 · 专注 —— Cloudflare Worker
// 网页（番茄钟、境界、金币、商城、排行榜）+ 给服务器桥接插件用的接口
// 数据放在一个 Durable Object（SQLite）里，强一致，不会重复扣钱
import { DurableObject } from "cloudflare:workers";

const DATA = /*__DATA__*/ { ranks: [], shop: [], names: {}, repo: "" };
const HTML = /*__HTML__*/ "";
const SHOP_BY_KEY = new Map(DATA.shop.map((s) => [s.key, s]));

const TZ = 8 * 3600 * 1000; // 北京时间
const COIN_PER_MIN = 0.4; // 25 分钟 = 10 金币
const BASE_DAILY_LIMIT = 20; // 每天可下单次数
const SESSION_DAYS = 180;
const SCALE = DATA.test ? 2000 : 1; // 测试环境：专注时长放大，方便测升级
const EVENT_KEEP_MS = 7 * 86400000; // 已确认的事件留 7 天再清理
const RID_KEEP_MS = 7 * 86400000; // 幂等请求编号（earned_rid / charged_rid / granted_rid）留 7 天再清理
const MAINTAIN_EVERY_MS = 3600000; // 清理最多每小时跑一次
const AUTH_WINDOW_MS = 60000;
const AUTH_MAX_PER_WINDOW = 30; // 每个 IP 每分钟最多登录 + 注册尝试次数
const REG_OPEN_MS = 300000; // 首次建库或重置密钥后允许自动注册的窗口（插件重试间隔 60 秒，留 5 分钟）
const REG_BAD_MAX = 5; // 同一 IP 注册连续失败次数上限，超了锁 REG_BAD_MS
const REG_BAD_MS = 300000;
const SYNC_FLUSH_MS = 60000; // 插件同步状态（last_sync）最多每 60 秒或在线名单变化时写库一次

const day = (t = Date.now()) => new Date(t + TZ).toISOString().slice(0, 10);
// 一个番茄钟算几个「番茄」：25/45/60/90 分钟 = 1/2/3/4 个；其它时长按 45/60/90 分钟分四档
const tomatoesFor = (minutes) => (minutes >= 90 ? 4 : minutes >= 60 ? 3 : minutes >= 45 ? 2 : 1);
// 连续专注加成：达到 3/7/30 天分别 ×1.1/×1.2/×1.3
const STREAK_TIERS = [[3, 1.1], [7, 1.2], [30, 1.3]];
function streakMult(streak) {
  let m = 1;
  for (const [d, x] of STREAK_TIERS) if (Number(streak) >= d) m = x;
  return m;
}
function nextStreakTier(streak) {
  const s = Math.max(0, Number(streak) || 0);
  const t = STREAK_TIERS.find(([d]) => s < d);
  return t ? { days: t[0], need: t[0] - s, mult: t[1] } : null;
}
// 只有今天/昨天（以及提前几秒结算跨到明天）有专注，连续天数才算数；断签显示 0
function effectiveStreak(p, now = Date.now()) {
  const s = Number(p?.streak) || 0;
  if (!(s > 0)) return 0;
  const ld = p.last_day;
  if (ld !== day(now) && ld !== day(now - 86400000) && ld !== day(now + 86400000)) return 0;
  return s;
}
// 是否算「有奖励/内容」的等级：故意不算每级都有的金币；空档等级（Lv5/29/37）顺延
function rankHasReward(r) {
  if (!r || typeof r !== "object") return false;
  if (typeof r.reward === "string" && r.reward.trim() !== "") return true;
  if (Array.isArray(r.perms) && r.perms.some((p) => typeof p === "string" && p.trim() !== "" && !p.trim().startsWith("-"))) return true;
  if (Array.isArray(r.items) && r.items.length > 0) return true;
  for (const k of ["claim", "fly_claim", "fly_global", "limit_add"]) if (Number(r[k]) > 0) return true;
  if (typeof r.discount === "number" && Number.isFinite(r.discount)) return true;
  return r.limit_double === true;
}
function nextUnlockRank(level) {
  const cur = Number(level) || 0;
  for (const r of DATA.ranks) {
    if (Number(r.level) > cur && rankHasReward(r)) return { level: r.level, name: r.name, hours: r.hours, reward: typeof r.reward === "string" ? r.reward : "" };
  }
  return null;
}
// 专注标签：只接受字符串；去掉 Minecraft 色码/控制与双向格式字符，空白压成一个空格，按 Unicode 码点截断（不拆 emoji）
function cleanFocusLabel(v, max = 30) {
  if (typeof v !== "string") return "";
  let s = v
    .replace(/§x(?:§[0-9a-f]){6}|§x[0-9a-f]{6}/gi, "")
    .replace(/§[0-9a-fk-or]/gi, "")
    .replace(/§/g, "")
    .replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]/gu, " ")
    .replace(/\s+/gu, " ")
    .trim();
  const cps = [...s];
  if (cps.length > max) s = cps.slice(0, Math.max(0, max)).join("");
  return s;
}
function historyLabel(v) {
  return cleanFocusLabel(v, 30) || "未填";
}
const json = (o, status = 200, headers = {}) =>
  new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json; charset=utf-8", ...headers } });
const rand = (n = 24) => {
  const b = crypto.getRandomValues(new Uint8Array(n));
  return [...b].map((x) => "abcdefghijkmnpqrstuvwxyz23456789"[x % 32]).join("");
};
// 网页密码：PBKDF2-SHA256（Workers 上限 10 万次）
async function pwHash(pw, saltHex) {
  const salt = saltHex || rand(16);
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(pw), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt: new TextEncoder().encode(salt), iterations: 100000 }, key, 256);
  return `pbkdf2$100000$${salt}$${[...new Uint8Array(bits)].map((b) => b.toString(16).padStart(2, "0")).join("")}`;
}
async function pwCheck(pw, stored) {
  if (!stored) return false;
  const salt = stored.split("$")[2];
  const h = await pwHash(pw, salt);
  if (h.length !== stored.length) return false;
  let d = 0;
  for (let i = 0; i < h.length; i++) d |= h.charCodeAt(i) ^ stored.charCodeAt(i);
  return d === 0;
}
function pwProblem(pw) {
  if (typeof pw !== "string" || pw.length < 6) return "密码至少 6 位";
  if (pw.length > 64) return "密码太长";
  return null;
}
// 幂等请求编号：插件重试时带同一个 rid；没传（旧插件）不启用去重
function parseRid(v) {
  if (v === undefined || v === null || v === "") return { rid: null };
  if (typeof v !== "string" || !/^[A-Za-z0-9_-]{1,64}$/.test(v)) return { error: "请求编号不对" };
  return { rid: v };
}

async function sha256(s) {
  const h = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(h)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

// ---------- 境界计算 ----------
function levelFor(hours) {
  let lv = 0;
  for (const r of DATA.ranks) if (hours >= r.hours) lv = r.level;
  return lv;
}
function perks(level) {
  let discount = 1, limit = BASE_DAILY_LIMIT, double = false;
  for (const r of DATA.ranks) {
    if (r.level > level) break;
    if (r.discount) discount = r.discount;
    limit += r.limit_add || 0;
    if (r.limit_double) double = true;
  }
  return { discount, limit: double ? limit * 2 : limit };
}

export class Hub extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this._inTx = false;
    this._packMeta = undefined;
    this._packZip = null;
    this._packZipSha = null;
    this.authHits = new Map();
    this.regBad = new Map();
    this._lastSync = null;
    this._lastSyncFlush = 0;
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS players(uuid TEXT PRIMARY KEY, name TEXT, created INTEGER, focus_sec INTEGER DEFAULT 0,
        coins INTEGER DEFAULT 0, level INTEGER DEFAULT 0, streak INTEGER DEFAULT 0, last_day TEXT DEFAULT '',
        fly_claim INTEGER DEFAULT 0, fly_global INTEGER DEFAULT 0, title TEXT DEFAULT '');
      CREATE TABLE IF NOT EXISTS sessions(token TEXT PRIMARY KEY, uuid TEXT, expires INTEGER);
      CREATE TABLE IF NOT EXISTS codes(code TEXT PRIMARY KEY, uuid TEXT, expires INTEGER);
      CREATE TABLE IF NOT EXISTS focus(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, start INTEGER, minutes INTEGER,
        status TEXT, finished INTEGER, coins INTEGER DEFAULT 0, label TEXT DEFAULT '');
      CREATE TABLE IF NOT EXISTS daily(uuid TEXT, day TEXT, focus_sec INTEGER DEFAULT 0, orders INTEGER DEFAULT 0, sessions INTEGER DEFAULT 0,
        PRIMARY KEY(uuid, day));
      CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, type TEXT, data TEXT, created INTEGER, acked INTEGER DEFAULT 0);
      CREATE TABLE IF NOT EXISTS ledger(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, delta INTEGER, reason TEXT, created INTEGER);
      CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v TEXT);
    `);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS pw_pending(token TEXT PRIMARY KEY, uuid TEXT, pw TEXT, expires INTEGER);
      CREATE TABLE IF NOT EXISTS login_fail(name TEXT PRIMARY KEY, count INTEGER, until INTEGER);
      CREATE TABLE IF NOT EXISTS earned_rid(rid TEXT PRIMARY KEY, uuid TEXT, kind TEXT, granted INTEGER, created INTEGER);
      CREATE TABLE IF NOT EXISTS charged_rid(rid TEXT PRIMARY KEY, uuid TEXT, amount INTEGER, created INTEGER);
      CREATE TABLE IF NOT EXISTS granted_rid(rid TEXT PRIMARY KEY, uuid TEXT NOT NULL, amount INTEGER NOT NULL, created INTEGER NOT NULL,
        kind TEXT DEFAULT 'coins', extra TEXT DEFAULT '');
      CREATE TABLE IF NOT EXISTS bought_rid(rid TEXT PRIMARY KEY, uuid TEXT NOT NULL, item TEXT NOT NULL, qty INTEGER NOT NULL, result TEXT NOT NULL, created INTEGER NOT NULL);`);
    this.packTables();
    try { this.sql.exec("ALTER TABLE daily ADD COLUMN mob INTEGER DEFAULT 0"); } catch (e) {}
    try { this.sql.exec("ALTER TABLE daily ADD COLUMN boss INTEGER DEFAULT 0"); } catch (e) {}
    for (const c of ["admin INTEGER DEFAULT 0", "claim_given INTEGER DEFAULT 0", "pw TEXT DEFAULT ''"]) {
      try { this.sql.exec("ALTER TABLE players ADD COLUMN " + c); } catch (e) {}
    }
    for (const c of ["kind TEXT DEFAULT 'coins'", "extra TEXT DEFAULT ''"]) {
      try { this.sql.exec("ALTER TABLE granted_rid ADD COLUMN " + c); } catch (e) {}
    }
    this.sql.exec(`
      CREATE INDEX IF NOT EXISTS idx_events_unacked ON events(id) WHERE acked = 0;
      CREATE INDEX IF NOT EXISTS idx_events_acked ON events(created) WHERE acked = 1;
      CREATE INDEX IF NOT EXISTS idx_focus_running ON focus(uuid) WHERE status = 'running';
      CREATE INDEX IF NOT EXISTS idx_focus_uuid_done ON focus(uuid, status, finished);
      CREATE INDEX IF NOT EXISTS idx_focus_done_at ON focus(uuid, status, COALESCE(finished, start) DESC, id DESC);
      CREATE INDEX IF NOT EXISTS idx_sessions_uuid ON sessions(uuid);
      CREATE INDEX IF NOT EXISTS idx_sessions_expires ON sessions(expires);
      CREATE INDEX IF NOT EXISTS idx_pw_pending_uuid ON pw_pending(uuid);
      CREATE INDEX IF NOT EXISTS idx_pw_pending_expires ON pw_pending(expires);
      CREATE INDEX IF NOT EXISTS idx_login_fail_until ON login_fail(until);
      CREATE INDEX IF NOT EXISTS idx_ledger_uuid ON ledger(uuid, id);
      CREATE INDEX IF NOT EXISTS idx_daily_day ON daily(day, uuid, focus_sec);
      CREATE INDEX IF NOT EXISTS idx_earned_rid_created ON earned_rid(created);
      CREATE INDEX IF NOT EXISTS idx_charged_rid_created ON charged_rid(created);
      CREATE INDEX IF NOT EXISTS idx_granted_rid_created ON granted_rid(created);
      CREATE INDEX IF NOT EXISTS idx_bought_rid_created ON bought_rid(created);
    `);
    // 新库第一次部署（或旧库还没注册过服务器）时打开自动注册窗口；重置密钥时也会重新打开
    if (!this.one("SELECT v FROM meta WHERE k = 'server_key'") && !this.one("SELECT v FROM meta WHERE k = 'reg_open_until'")) {
      this.run("INSERT OR REPLACE INTO meta VALUES('reg_open_until', ?)", String(Date.now() + REG_OPEN_MS));
    }
    this.maintain();
  }

  // 把多步写包进一个 SQLite 事务；回调里只能做同步的数据库操作，不能 await 网络/异步
  tx(fn) {
    if (this._inTx) return fn();
    this._inTx = true;
    try { return this.ctx.storage.transactionSync(fn); }
    finally { this._inTx = false; }
  }

  // 清理过期数据（最多每小时一次）：已确认事件、过期幂等编号、过期的登录失败/会话/注册确认
  maintain() {
    const now = Date.now();
    if (this._maintainedAt && now - this._maintainedAt < MAINTAIN_EVERY_MS) return;
    const m = this.one("SELECT v FROM meta WHERE k = 'maintained'");
    if (m) this._maintainedAt = Number(m.v) || 0;
    if (this._maintainedAt && now - this._maintainedAt < MAINTAIN_EVERY_MS) return;
    this.tx(() => {
      this.run("DELETE FROM events WHERE acked = 1 AND created < ?", now - EVENT_KEEP_MS);
      this.run("DELETE FROM earned_rid WHERE created < ?", now - RID_KEEP_MS);
      this.run("DELETE FROM charged_rid WHERE created < ?", now - RID_KEEP_MS);
      this.run("DELETE FROM granted_rid WHERE created < ?", now - RID_KEEP_MS);
      this.run("DELETE FROM bought_rid WHERE created < ?", now - RID_KEEP_MS);
      this.run("DELETE FROM login_fail WHERE until > 0 AND until <= ?", now);
      this.run("DELETE FROM sessions WHERE expires < ?", now);
      this.run("DELETE FROM pw_pending WHERE expires < ?", now);
      this.run("INSERT OR REPLACE INTO meta VALUES('maintained', ?)", String(now));
      this._maintainedAt = now;
    });
  }

  // 批量确认事件：去重、过滤非法 id，用 json_each 一条 UPDATE 代替逐条 UPDATE（sync 每 5 秒都会带一批）
  ackEvents(rawIds) {
    const ids = [...new Set(Array.isArray(rawIds) ? rawIds.filter((id) => Number.isSafeInteger(id) && id > 0) : [])];
    if (ids.length) this.tx(() => {
      for (let i = 0; i < ids.length; i += 500) {
        this.run("UPDATE events SET acked = 1 WHERE acked != 1 AND id IN (SELECT value FROM json_each(?))", JSON.stringify(ids.slice(i, i + 500)));
      }
    });
    return ids.length;
  }

  // 每个 IP 每分钟最多 30 次登录/注册尝试（内存计数，DO 重启后清零，够挡脚本刷）
  authLimited(ip) {
    if (!ip) return false;
    const now = Date.now();
    let e = this.authHits.get(ip);
    if (!e || now - e.t >= AUTH_WINDOW_MS) {
      e = { t: now, n: 0 };
      this.authHits.set(ip, e);
      if (this.authHits.size > 1000) {
        for (const [k, v] of this.authHits) if (now - v.t >= AUTH_WINDOW_MS) this.authHits.delete(k);
      }
    }
    return ++e.n > AUTH_MAX_PER_WINDOW;
  }

  // 服务器注册失败计数：同一 IP 连续失败 REG_BAD_MAX 次锁 REG_BAD_MS（内存，DO 重启后清零）
  regBlocked(ip) {
    if (!ip) return false;
    const b = this.regBad.get(ip);
    if (!b) return false;
    if (b.until > Date.now()) return true;
    if (b.until) this.regBad.delete(ip); // 锁定到期后重新计数
    return false;
  }
  regFailed(ip) {
    if (!ip) return;
    const now = Date.now();
    const b = this.regBad.get(ip);
    const n = (b && !b.until ? b.n : 0) + 1;
    this.regBad.set(ip, n >= REG_BAD_MAX ? { n, until: now + REG_BAD_MS } : { n, until: 0 });
    if (this.regBad.size > 1000) for (const [k, v] of this.regBad) if (v.until && v.until <= now) this.regBad.delete(k);
  }

  // 最近一次插件同步状态：优先用内存里的（每 5 秒更新），DO 重启后从 meta 恢复
  lastSyncState() {
    if (!this._lastSync) {
      const m = this.one("SELECT v FROM meta WHERE k = 'last_sync'");
      if (m) { try { this._lastSync = JSON.parse(m.v); } catch (e) {} }
    }
    return this._lastSync;
  }

  // 把玩家改到指定等级。rewards=true 时往上走会发升级奖励（金币、物品、领地格、飞行券）
  moveLevel(uuid, target, rewards) {
    this.tx(() => {
      const p = this.one("SELECT * FROM players WHERE uuid = ?", uuid);
      target = Math.max(0, Math.min(DATA.ranks.length - 1, target));
      if (target > p.level && rewards) {
        this.run("UPDATE players SET focus_sec = max(focus_sec, ?) WHERE uuid = ?", DATA.ranks[target].hours * 3600, uuid);
        this.checkLevel(uuid);
        return;
      }
      if (target < p.level) {
        // 退回这些等级发过的领地格
        let refund = 0;
        for (let lv = target + 1; lv <= p.level; lv++) refund += DATA.ranks[lv].claim || 0;
        refund = Math.min(refund, p.claim_given || 0);
        if (refund > 0) {
          this.run("UPDATE players SET claim_given = claim_given - ? WHERE uuid = ?", refund, uuid);
          this.event(uuid, "claim", { amount: -refund });
        }
      }
      if (target !== p.level) {
        this.run("UPDATE players SET level = ? WHERE uuid = ?", target, uuid);
        this.event(uuid, "setlevel", { level: target, group: DATA.ranks[target].group, name: DATA.ranks[target].name });
      }
    });
  }

  // ---------- 管理员（服务器 OP 和 admins.txt 里的人） ----------
  // admins.txt 名单由插件同步到 meta 'admins'；还没同步过（旧插件）才退回构建时打包的 DATA.admins
  admins() {
    // 名单只在 /api/server/sync 里写（写入处同步刷新 _adminsRaw）；实例内缓存，省掉 profile 每次查 meta
    if (this._adminsVal !== undefined) return this._adminsVal;
    const row = this.one("SELECT v FROM meta WHERE k = 'admins'");
    const raw = row ? row.v : null;
    this._adminsRaw = raw;
    if (raw !== null) {
      try { const a = JSON.parse(raw); if (Array.isArray(a)) { this._adminsVal = a; return a; } } catch (e) {}
    }
    this._adminsVal = DATA.admins || [];
    return this._adminsVal;
  }
  isWebAdmin(name) {
    return this.admins().includes((name || "").toLowerCase());
  }
  findPlayer(who) {
    return this.one("SELECT * FROM players WHERE uuid = ? OR lower(name) = lower(?)", who || "", who || "");
  }
  admin(by, b) {
    if (b.action === "list") {
      return { players: this.all("SELECT uuid, name, coins, level, round(focus_sec / 3600.0, 2) AS hours, fly_claim, fly_global, admin FROM players ORDER BY focus_sec DESC LIMIT 200") };
    }
    return this.tx(() => {
      const t = this.findPlayer(b.target);
      if (!t) return { error: "找不到这个玩家（要先进过一次服务器）" };
      const who = by ? `管理员 ${by}` : "管理员";
      const mode = b.mode === "set" ? "set" : "add";
      const n = Number(b.amount);
      const needNum = !["reset", "orders"].includes(b.action);
      if (needNum && (!Number.isFinite(n) || Math.abs(n) > 1e9)) return { error: "数量不对" };
      const note = (what) => this.run("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)", t.uuid, 0, `${who}：${what}`, Date.now());
      const rewards = !!b.rewards;
      switch (b.action) {
        case "coins": {
          const target = Math.max(0, Math.round(mode === "set" ? n : t.coins + n));
          if (target !== t.coins) this.coins(t.uuid, target - t.coins, `${who}调整金币`);
          break;
        }
        case "hours": {
          const sec = Math.max(0, Math.round((mode === "set" ? n : t.focus_sec / 3600 + n) * 3600));
          this.run("UPDATE players SET focus_sec = ? WHERE uuid = ?", sec, t.uuid);
          note(`专注时长改为 ${(sec / 3600).toFixed(2)} 小时`);
          this.moveLevel(t.uuid, levelFor(sec / 3600), rewards);
          break;
        }
        case "level": {
          const lv = Math.max(0, Math.min(DATA.ranks.length - 1, Math.round(mode === "set" ? n : t.level + n)));
          // 专注时长跟着等级走：设成该等级的门槛
          this.run("UPDATE players SET focus_sec = ? WHERE uuid = ?", DATA.ranks[lv].hours * 3600, t.uuid);
          note(`等级改为 Lv.${lv}${rewards && lv > t.level ? "（发奖励）" : ""}`);
          this.moveLevel(t.uuid, lv, rewards);
          break;
        }
        case "fly_claim":
        case "fly_global": {
          const target = Math.max(0, Math.round(mode === "set" ? n : t[b.action] + n));
          this.run(`UPDATE players SET ${b.action} = ? WHERE uuid = ?`, target, t.uuid);
          note(`${b.action === "fly_claim" ? "领地" : "全图"}飞行券改为 ${target} 张`);
          break;
        }
        case "orders":
          this.run("UPDATE daily SET orders = 0 WHERE uuid = ? AND day = ?", t.uuid, day());
          note("清零今日下单次数");
          break;
        case "reset":
          this.moveLevel(t.uuid, 0, false);
          if (t.coins) this.coins(t.uuid, -t.coins, `${who}重置`);
          this.run("UPDATE players SET focus_sec = 0, streak = 0, last_day = '', fly_claim = 0, fly_global = 0 WHERE uuid = ?", t.uuid);
          this.run("UPDATE focus SET status = 'cancelled' WHERE uuid = ? AND status = 'running'", t.uuid);
          this.run("DELETE FROM daily WHERE uuid = ?", t.uuid);
          if (t.title) this.setTitle(t.uuid, "", true);
          note("重置全部数据");
          break;
        default:
          return { error: "未知操作" };
      }
      const p = this.profile(t.uuid);
      return { ok: true, player: { name: p.name, coins: p.coins, hours: p.hours, level: p.level, rank: p.rank.name, fly_claim: p.fly_claim, fly_global: p.fly_global } };
    });
  }

  one(q, ...a) { const r = this.sql.exec(q, ...a).toArray(); return r[0] || null; }
  all(q, ...a) { return this.sql.exec(q, ...a).toArray(); }
  run(q, ...a) { this.sql.exec(q, ...a); }

  // ---------- 资源包 ----------
  packTables() {
    this.sql.exec(`CREATE TABLE IF NOT EXISTS pack (id INTEGER PRIMARY KEY, sha TEXT, data BLOB);
      CREATE TABLE IF NOT EXISTS pack_chunk (sha TEXT, n INTEGER, data BLOB, PRIMARY KEY(sha, n));
      CREATE TABLE IF NOT EXISTS pack_meta (id INTEGER PRIMARY KEY, sha TEXT, size INTEGER, updated INTEGER);`);
  }
  packMeta() {
    if (this._packMeta !== undefined) return this._packMeta;
    const m = this.one("SELECT sha, size FROM pack_meta WHERE id = 1");
    if (m) return (this._packMeta = m);
    // 还没传过新版：用旧表里那一整包（旧的兼容数据）
    const old = this.one("SELECT sha, length(data) AS size FROM pack WHERE id = 1");
    if (!old) return (this._packMeta = null);
    this.tx(() => {
      this.run("INSERT INTO pack_chunk SELECT sha, 0, data FROM pack WHERE id = 1");
      this.run("INSERT OR REPLACE INTO pack_meta VALUES (1, ?, ?, ?)", old.sha, old.size, Date.now());
    });
    return (this._packMeta = old);
  }

  event(uuid, type, data) {
    this.run("INSERT INTO events(uuid,type,data,created) VALUES(?,?,?,?)", uuid, type, JSON.stringify(data), Date.now());
  }
  coins(uuid, delta, reason) {
    this.run("UPDATE players SET coins = coins + ? WHERE uuid = ?", delta, uuid);
    this.run("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)", uuid, delta, reason, Date.now());
  }
  /** 确保玩家行存在；返回完整玩家行，供同一轮 sync 复用，省掉后面再查一次 */
  ensurePlayer(uuid, name) {
    let p = this.one("SELECT * FROM players WHERE uuid = ?", uuid);
    if (p) {
      if (name && p.name !== name) {
        this.run("UPDATE players SET name = ? WHERE uuid = ?", name, uuid);
        p.name = name;
      }
      return p;
    }
    // 换了正版/离线模式后同一个名字的 UUID 会变：把旧记录（等级、金币、专注、待发货）搬到新 UUID
    const old = name ? this.one("SELECT uuid FROM players WHERE lower(name) = lower(?) AND uuid != ?", name, uuid) : null;
    if (old) {
      this.tx(() => {
        for (const t of ["players", "sessions", "codes", "focus", "daily", "events", "ledger", "pw_pending", "earned_rid", "charged_rid", "granted_rid", "bought_rid"])
          this.run(`UPDATE ${t} SET uuid = ? WHERE uuid = ?`, uuid, old.uuid);
        this.run("UPDATE players SET name = ? WHERE uuid = ?", name, uuid);
      });
      return this.one("SELECT * FROM players WHERE uuid = ?", uuid);
    }
    this.run("INSERT INTO players(uuid,name,created) VALUES(?,?,?)", uuid, name, Date.now());
    return this.one("SELECT * FROM players WHERE uuid = ?", uuid);
  }

  profile(uuid, withClaim, p, pre) {
    p = p || this.one("SELECT * FROM players WHERE uuid = ?", uuid);
    if (!p) return null;
    const hours = p.focus_sec / 3600;
    const cur = DATA.ranks[p.level] || DATA.ranks[0];
    const next = DATA.ranks[p.level + 1] || null;
    const today = pre !== undefined
      ? (pre.today || { focus_sec: 0, orders: 0, sessions: 0 })
      : (this.one("SELECT * FROM daily WHERE uuid = ? AND day = ?", uuid, day()) || { focus_sec: 0, orders: 0, sessions: 0 });
    const running = pre !== undefined
      ? (pre.running || null)
      : this.one("SELECT id,start,minutes,label FROM focus WHERE uuid = ? AND status = 'running'", uuid);
    const pk = perks(p.level);
    const streakDays = effectiveStreak(p);
    const out = {
      uuid: p.uuid, name: p.name, coins: p.coins, hours: +hours.toFixed(2), level: p.level,
      rank: cur, next, streak: p.streak, streak_days: streakDays, streak_mult: streakMult(streakDays),
      streak_next: nextStreakTier(streakDays), next_unlock: nextUnlockRank(p.level),
      fly_claim: p.fly_claim, fly_global: p.fly_global, title: p.title,
      today: { minutes: Math.floor(today.focus_sec / 60), orders: today.orders, sessions: today.sessions },
      discount: pk.discount, limit: pk.limit, running, admin: !!p.admin || this.isWebAdmin(p.name),
    };
    if (withClaim) out.claim_given = p.claim_given || 0;
    return out;
  }

  // ---------- 番茄钟 ----------
  focusStart(uuid, minutes, label) {
    minutes = DATA.test ? +minutes : Math.round(+minutes);
    if (!(minutes >= (DATA.test ? 0.05 : 5) && minutes <= 120)) return { error: "时长要在 5 到 120 分钟之间" };
    if (this.one("SELECT id FROM focus WHERE uuid = ? AND status = 'running'", uuid)) return { error: "已经有一个番茄在进行中" };
    this.run("INSERT INTO focus(uuid,start,minutes,status,label) VALUES(?,?,?,?,?)", uuid, Date.now(), minutes, "running", cleanFocusLabel(label, 30));
    return { ok: true };
  }
  focusCancel(uuid) {
    this.run("UPDATE focus SET status = 'cancelled', finished = ? WHERE uuid = ? AND status = 'running'", Date.now(), uuid);
    return { ok: true };
  }
  focusFinish(uuid) {
    return this.tx(() => {
      const f = this.one("SELECT * FROM focus WHERE uuid = ? AND status = 'running'", uuid);
      if (!f) return { error: "没有进行中的番茄" };
      const now = Date.now();
      const scheduled = f.start + f.minutes * 60000; // 正常按结束那一刻算日期（关掉页面第二天才打开也不会算错天）
      // 客户端时钟可能比服务器快：把还差多久告诉网页，让它等一会儿再提交，而不是一直报错
      if (!DATA.test && now < scheduled - 5000) return { error: "还没到时间", wait: scheduled - now };
      // 测试版（JH_TEST=1）允许提前结算，方便自动测试 25/45/60/90 分钟档位；结束时间按实际结算时刻算
      const endAt = DATA.test ? Math.min(scheduled, now) : scheduled;
      const p = this.one("SELECT * FROM players WHERE uuid = ?", uuid);
      const d = day(endAt);
      const today = this.one("SELECT * FROM daily WHERE uuid = ? AND day = ?", uuid, d);
      const firstToday = !today || today.sessions === 0; // sessions 就是今日番茄数，>0 表示今天已经专注过
      const tomatoes = tomatoesFor(f.minutes);
      const totalToday = (today?.sessions || 0) + tomatoes;

      // 连续打卡：昨天有专注就 +1，断了从 1 开始
      let streak = p.streak;
      if (p.last_day !== d) streak = p.last_day === day(endAt - 86400000) ? streak + 1 : 1;
      const mult = streakMult(streak);
      let gain = Math.round(f.minutes * COIN_PER_MIN * mult);
      if (firstToday) gain *= 2;
      const notes = [];
      if (firstToday) notes.push("今日首个双倍");
      if (mult > 1) notes.push(`连续 ${streak} 天金币 +${Math.round((mult - 1) * 100)}%`);

      this.run("UPDATE focus SET status = 'done', finished = ?, coins = ? WHERE id = ?", now, gain, f.id);
      this.run(`INSERT INTO daily(uuid,day,focus_sec,sessions) VALUES(?,?,?,?)
        ON CONFLICT(uuid,day) DO UPDATE SET focus_sec = focus_sec + excluded.focus_sec, sessions = sessions + excluded.sessions`, uuid, d, Math.round(f.minutes * 60 * SCALE), tomatoes);
      this.run("UPDATE players SET focus_sec = focus_sec + ?, streak = ?, last_day = ? WHERE uuid = ?", Math.round(f.minutes * 60 * SCALE), streak, d, uuid);
      this.coins(uuid, gain, `专注 ${f.minutes} 分钟` + (notes.length ? `（${notes.join("、")}）` : ""));
      this.event(uuid, "focus", { minutes: f.minutes, coins: gain, tomatoes, today_tomatoes: totalToday, day: d, name: p?.name || "", first_today: firstToday, streak, streak_bonus: mult });
      const ups = this.checkLevel(uuid);
      return { ok: true, coins: gain, firstToday, first_today: firstToday, streak, streak_bonus: mult, levelups: ups, tomatoes, today_tomatoes: totalToday, day: d };
    });
  }
  checkLevel(uuid, p) {
    return this.tx(() => {
      p = p || this.one("SELECT * FROM players WHERE uuid = ?", uuid);
      if (!p) return [];
      const target = levelFor(p.focus_sec / 3600);
      const ups = [];
      for (let lv = p.level + 1; lv <= target; lv++) {
        const r = DATA.ranks[lv];
        this.coins(uuid, r.coins, `晋升 ${r.name}`);
        this.run("UPDATE players SET fly_claim = fly_claim + ?, fly_global = fly_global + ?, claim_given = claim_given + ? WHERE uuid = ?", r.fly_claim || 0, r.fly_global || 0, r.claim || 0, uuid);
        this.event(uuid, "levelup", { level: lv, group: r.group, name: r.name, realm: r.realm, color: r.color, coins: r.coins, claim: r.claim || 0, items: r.items || [], reward: r.reward });
        ups.push({ level: lv, name: r.name, reward: r.reward, coins: r.coins });
      }
      if (target > p.level) this.run("UPDATE players SET level = ? WHERE uuid = ?", target, uuid);
      return ups;
    });
  }

  // ---------- 商店 ----------
  // rid 可选：同一请求编号重放返回第一次的结果，不重复扣费；换参数/换玩家用同一编号返回冲突（status 409）
  buy(uuid, itemKey, count, rid) {
    count = Math.max(1, Math.min(64, Math.floor(+count || 1)));
    const it = SHOP_BY_KEY.get(itemKey);
    return this.tx(() => {
      if (rid) {
        const prev = this.one("SELECT uuid, item, qty, result FROM bought_rid WHERE rid = ?", rid);
        if (prev) {
          if (prev.uuid !== uuid || prev.item !== itemKey || prev.qty !== count) return { error: "请求编号已被占用", status: 409 };
          try { return JSON.parse(prev.result); } catch (e) { return { error: "购买记录损坏" }; }
        }
      }
      if (!it) return { error: "没有这件商品" };
      const p = this.one("SELECT * FROM players WHERE uuid = ?", uuid);
      if (!p) return { error: "没有这个玩家" };
      if (p.level < it.min_level) return { error: `需要 Lv.${it.min_level}` };
      const pk = perks(p.level);
      const d = day();
      const today = this.one("SELECT orders FROM daily WHERE uuid = ? AND day = ?", uuid, d);
      if ((today?.orders || 0) >= pk.limit) return { error: `今天已经买了 ${pk.limit} 次，明天再来` };
      const price = Math.max(1, Math.round(it.price * pk.discount)) * count;
      if (p.coins < price) return { error: `金币不够，需要 ${price}` };
      this.coins(uuid, -price, `购买 ${it.name}×${it.amount * count}`);
      this.run(`INSERT INTO daily(uuid,day,orders) VALUES(?,?,1)
        ON CONFLICT(uuid,day) DO UPDATE SET orders = orders + 1`, uuid, d);
      if (it.id === "ticket:fly_claim") this.run("UPDATE players SET fly_claim = fly_claim + ? WHERE uuid = ?", count, uuid);
      else if (it.id === "ticket:fly_global") this.run("UPDATE players SET fly_global = fly_global + ? WHERE uuid = ?", count, uuid);
      else this.event(uuid, "give", { item: it.key.startsWith("book:") ? it.key : it.id, amount: it.amount * count, name: it.name });
      const res = { ok: true, price, coins: p.coins - price };
      if (rid) this.run("INSERT INTO bought_rid(rid, uuid, item, qty, result, created) VALUES(?,?,?,?,?,?)", rid, uuid, itemKey, count, JSON.stringify(res), Date.now());
      return res;
    });
  }

  // /api/server/grant 的 rid 去重：查旧记录（旧数据默认按 coins 算）；返回 null=新请求、conflict=参数不一致、duplicate=重复
  grantRid(rid, uuid, kind, amount, extra) {
    if (!rid) return null;
    const prev = this.one("SELECT uuid, amount, kind, extra FROM granted_rid WHERE rid = ?", rid);
    if (!prev) return null;
    if (prev.uuid !== uuid || prev.amount !== amount || (prev.kind || "coins") !== kind || (prev.extra || "") !== extra) return { conflict: true };
    return { duplicate: true };
  }
  saveGrantRid(rid, uuid, kind, amount, extra) {
    this.run("INSERT INTO granted_rid(rid, uuid, amount, created, kind, extra) VALUES(?,?,?,?,?,?)", rid, uuid, amount, Date.now(), kind, extra);
  }
  useTicket(uuid, kind) {
    const col = kind === "global" ? "fly_global" : "fly_claim";
    return this.tx(() => {
      const p = this.one("SELECT * FROM players WHERE uuid = ?", uuid);
      if (!p || p[col] < 1) return { error: "没有这种飞行券" };
      this.run(`UPDATE players SET ${col} = ${col} - 1 WHERE uuid = ?`, uuid);
      this.event(uuid, "fly", { kind: kind === "global" ? "global" : "claim", hours: 1 });
      return { ok: true };
    });
  }
  setTitle(uuid, text, force) {
    return this.tx(() => {
      const p = this.one("SELECT level FROM players WHERE uuid = ?", uuid);
      const need = DATA.ranks.find((r) => r.reward.includes("自定义称号"));
      if (!force && (!need || !p || p.level < need.level)) return { error: "等级不够" };
      // 只留文字：去掉颜色符号、引号、反斜杠等，免得被拼进服务器命令
      text = String(text || "").replace(/[^\p{L}\p{N} _\-·]/gu, "").trim().slice(0, 8);
      this.run("UPDATE players SET title = ? WHERE uuid = ?", text, uuid);
      this.event(uuid, "title", { text });
      return { ok: true };
    });
  }

  board() {
    const since = day(Date.now() - 6 * 86400000);
    const week = this.all(`SELECT p.name, p.level, SUM(d.focus_sec) s FROM daily d JOIN players p ON p.uuid = d.uuid
      WHERE d.day >= ? GROUP BY d.uuid ORDER BY s DESC LIMIT 20`, since)
      .map((r) => ({ name: r.name, level: r.level, minutes: Math.floor(r.s / 60) }));
    const today = this.all(`SELECT p.name, p.level, d.focus_sec s FROM daily d JOIN players p ON p.uuid = d.uuid
      WHERE d.day = ? AND d.focus_sec > 0 ORDER BY s DESC LIMIT 20`, day())
      .map((r) => ({ name: r.name, level: r.level, minutes: Math.floor(r.s / 60) }));
    // 只显示还没到结束时间的会话：关掉页面/离线后过期的 running 行不再永远显示「正在专注」（结算照旧由 focusFinish 处理）
    const focusing = this.all(`SELECT p.name, p.level, f.start, f.minutes FROM focus f JOIN players p ON p.uuid = f.uuid
      WHERE f.status = 'running' AND f.start + f.minutes * 60000 > ?`, Date.now())
      .map((r) => ({ name: r.name, level: r.level, ends: r.start + r.minutes * 60000 }));
    const total = this.one("SELECT SUM(focus_sec) s FROM players")?.s || 0;
    return { week, today, focusing, total_hours: +(total / 3600).toFixed(1) };
  }

  // ---------- 请求入口 ----------
  async fetch(req) {
    const url = new URL(req.url);
    const path = url.pathname;
    const isZip = (req.headers.get("content-type") || "").includes("application/zip");
    const body = req.method === "POST" && !isZip ? await req.json().catch(() => ({})) : {};

    // 服务器资源包（暮色首领模型 + 道具外观，江湖插件开服时合成上传），玩家进服时下载
    // 分块存（每块 1 MB，Durable Object 单个值有大小上限），整包最多 20 MB
    if (path === "/pack.zip" || path === "/pack.sha1") {
      const meta = this.packMeta();
      if (!meta) return new Response("no pack", { status: 404 });
      if (path === "/pack.sha1") return new Response(meta.sha, { headers: { "content-type": "text/plain", "cache-control": "no-cache" } });
      let out = this._packZip;
      if (!out || this._packZipSha !== meta.sha) { // 同一个包只从数据库读一次，整包缓存在内存里
        const parts = this.all("SELECT data FROM pack_chunk WHERE sha = ? ORDER BY n", meta.sha);
        out = new Uint8Array(meta.size);
        let off = 0;
        for (const r of parts) { const b = new Uint8Array(r.data); out.set(b, off); off += b.length; }
        if (off !== meta.size) return new Response("pack broken", { status: 500 });
        this._packZip = out;
        this._packZipSha = meta.sha;
      }
      // 地址带 ?v=哈希 时内容永远不变，可以长缓存
      const cc = url.searchParams.get("v") === meta.sha ? "public, max-age=31536000, immutable" : "public, max-age=60";
      const etag = `"${meta.sha}"`;
      const inm = req.headers.get("if-none-match") || "";
      if (inm.split(",").some((v) => v.trim() === etag || v.trim() === `W/${etag}`))
        return new Response(null, { status: 304, headers: { "cache-control": cc, etag } });
      return new Response(out, { headers: { "content-type": "application/zip", "content-length": String(meta.size), "cache-control": cc, etag } });
    }

    // 服务器接口
    if (path.startsWith("/api/server/")) {
      const key = req.headers.get("x-server-key") || "";
      const saved = this.one("SELECT v FROM meta WHERE k = 'server_key'");
      if (path === "/api/server/register") {
        const ip = req.headers.get("cf-connecting-ip") || "unknown";
        if (this.authLimited(ip)) return json({ error: "操作太频繁，过一分钟再试" }, 429);
        if (this.regBlocked(ip)) return json({ error: "注册失败次数太多，请过几分钟再试" }, 429);
        if (saved) {
          this.regFailed(ip);
          return json({ error: "已经注册过服务器（网页管理页可以「重置服务器密钥」）" }, 403);
        }
        if (key.length < 32) {
          this.regFailed(ip);
          return json({ error: "密钥太短" }, 400);
        }
        // 只有新库/重置密钥后的短窗口内接受自动注册；窗口内仍可能被抢注（残余风险），靠 IP 限流和失败锁定缓解
        const open = this.one("SELECT v FROM meta WHERE k = 'reg_open_until'");
        if (!open || Date.now() > Number(open.v)) {
          this.regFailed(ip);
          return json({ error: "不在注册时间内：要新服务器第一次启动或管理员点「重置服务器密钥」后 5 分钟内才能注册" }, 403);
        }
        const hash = await sha256(key);
        // await 期间可能有并发注册：事务里再查一次，先到的写入，后到的明确拒绝
        const reg = this.tx(() => {
          if (this.one("SELECT v FROM meta WHERE k = 'server_key'")) return "taken";
          const cur = this.one("SELECT v FROM meta WHERE k = 'reg_open_until'");
          if (!cur || Date.now() > Number(cur.v)) return "closed";
          this.run("INSERT INTO meta VALUES('server_key', ?)", hash);
          this.run("DELETE FROM meta WHERE k = 'reg_open_until'");
          return "ok";
        });
        if (reg !== "ok") {
          this.regFailed(ip);
          return json({ error: reg === "taken" ? "已经注册过服务器（网页管理页可以「重置服务器密钥」）" : "不在注册时间内：要新服务器第一次启动或管理员点「重置服务器密钥」后 5 分钟内才能注册" }, 403);
        }
        this.regBad.delete(ip);
        return json({ ok: true });
      }
      if (!saved || saved.v !== (await sha256(key))) return json({ error: "服务器密钥不对" }, 403);

      if (path === "/api/server/ack") { // 插件处理完事件后立即确认，不用等下一轮 sync；同 id 重复确认幂等
        return json({ ok: true, acked: this.ackEvents(body.acks) });
      }

      if (path === "/api/server/pack") {
        const data = new Uint8Array(await req.arrayBuffer());
        if (data.length < 100 || data.length > PACK_MAX) return json({ error: `资源包大小不对（${data.length} 字节，最多 ${PACK_MAX}）` }, 400);
        const sha = [...new Uint8Array(await crypto.subtle.digest("SHA-1", data))].map((b) => b.toString(16).padStart(2, "0")).join("");
        this.tx(() => {
          this.run("DELETE FROM pack_chunk");
          for (let i = 0, n = 0; i < data.length; i += PACK_CHUNK, n++) this.run("INSERT INTO pack_chunk VALUES (?, ?, ?)", sha, n, data.slice(i, i + PACK_CHUNK));
          this.run("INSERT OR REPLACE INTO pack_meta VALUES (1, ?, ?, ?)", sha, data.length, Date.now());
          this.run("DELETE FROM pack"); // 旧版整包一行的表，换成分块后清掉
        });
        this._packMeta = { sha, size: data.length };
        this._packZip = null;
        this._packZipSha = null;
        return json({ ok: true, sha, size: data.length });
      }
      if (path === "/api/server/sync") {
        return this.tx(() => {
          const onlineList = body.online || [];
          const onlineRows = new Map();
          for (const o of onlineList) onlineRows.set(o.uuid, this.ensurePlayer(o.uuid, o.name));
          // 每 5 秒同步时先更新内存里的 last_sync；在线名单/OP 状态变了或满 60 秒才写库，减少空闲写入
          const nowSync = Date.now();
          const syncSt = { t: nowSync, online: onlineList.map((o) => o.name + (o.op ? "*" : "")), ops: (body.ops || []).length, v: body.ops ? 2 : 1 };
          const prevSync = this.lastSyncState();
          const syncChanged = !prevSync || prevSync.ops !== syncSt.ops || prevSync.v !== syncSt.v || JSON.stringify(prevSync.online || []) !== JSON.stringify(syncSt.online);
          if (syncChanged || nowSync - this._lastSyncFlush >= SYNC_FLUSH_MS) {
            this.run("INSERT OR REPLACE INTO meta VALUES('last_sync', ?)", JSON.stringify(syncSt));
            this._lastSyncFlush = nowSync;
          }
          this._lastSync = syncSt;
          // OP 列表（不在线也算）和管理模式（o.op）取并集：是其中之一的网页管理员
          // admin 列只在这里改：目标集合没变就不重复全表 UPDATE，DO 实例刚启动（_lastOpsSig 为空）会先对齐一次
          let opsSig;
          if (Array.isArray(body.ops)) {
            const admins = new Set(body.ops);
            for (const o of onlineList) if (o.op) admins.add(o.uuid);
            opsSig = JSON.stringify(["set", [...admins].map(String).sort()]);
            if (opsSig !== this._lastOpsSig) {
              const ids = JSON.stringify([...admins]);
              this.run("UPDATE players SET admin = 1 WHERE COALESCE(admin, 0) != 1 AND uuid IN (SELECT value FROM json_each(?))", ids);
              this.run("UPDATE players SET admin = 0 WHERE COALESCE(admin, 0) != 0 AND uuid NOT IN (SELECT value FROM json_each(?))", ids);
              this._lastOpsSig = opsSig;
            }
          } else {
            const pairs = onlineList.filter((o) => o.op !== undefined).map((o) => [o.uuid, o.op ? 1 : 0]);
            opsSig = JSON.stringify(["each", pairs]);
            if (opsSig !== this._lastOpsSig) {
              for (const [u, want] of pairs) {
                this.run("UPDATE players SET admin = ? WHERE uuid = ? AND COALESCE(admin, 0) != ?", want, u, want);
              }
              this._lastOpsSig = opsSig;
            }
          }
          // admins.txt 名单：插件每轮同步都带（改名单重启服务器后几秒生效）；空数组也覆盖（名单可以清空）；没变不写
          if (Array.isArray(body.admins)) {
            const clean = [];
            for (const raw of body.admins) {
              if (typeof raw !== "string") continue;
              const n = raw.trim().toLowerCase();
              if (/^[a-z0-9_]{2,16}$/.test(n) && !clean.includes(n)) clean.push(n);
              if (clean.length >= 200) break;
            }
            const v = JSON.stringify(clean);
            if (v !== this._adminsRaw) {
              const cur = this.one("SELECT v FROM meta WHERE k = 'admins'");
              if (!cur || cur.v !== v) this.run("INSERT OR REPLACE INTO meta VALUES('admins', ?)", v);
              this._adminsRaw = v;
              this._adminsVal = clean;
            }
          }
          this.ackEvents(body.acks);
          const online = new Set(onlineList.map((o) => o.uuid));
          const onlineIds = JSON.stringify([...online]);
          // 在线玩家的今日统计、进行中番茄批量预取（各 1 条 SQL），避免 profile 每人各查一遍
          const todayMap = new Map(), runningMap = new Map();
          if (online.size) {
            for (const r of this.all("SELECT * FROM daily WHERE day = ? AND uuid IN (SELECT value FROM json_each(?))", day(), onlineIds)) todayMap.set(r.uuid, r);
            for (const r of this.all("SELECT uuid,id,start,minutes,label FROM focus WHERE status = 'running' AND uuid IN (SELECT value FROM json_each(?)) ORDER BY id", onlineIds)) {
              if (!runningMap.has(r.uuid)) runningMap.set(r.uuid, r);
            }
          }
          const players = {};
          for (const u of online) {
            // 给每个在线玩家补齐等级（比如改了门槛）；复用 sync 开头 ensurePlayer 查到的玩家行，不再多查一遍
            let row = onlineRows.get(u) || this.one("SELECT * FROM players WHERE uuid = ?", u);
            if (!row) continue;
            if (this.checkLevel(u, row).length) row = null; // 升级改过数据，profile 重新读
            const pr = this.profile(u, true, row, { today: todayMap.get(u) || null, running: runningMap.get(u) || null });
            if (pr) players[u] = { coins: pr.coins, level: pr.level, hours: pr.hours, today: pr.today.minutes, today_tomatoes: pr.today.sessions, streak: pr.streak,
              streak_days: pr.streak_days, streak_mult: pr.streak_mult, streak_next: pr.streak_next, next_unlock: pr.next_unlock,
              fly_claim: pr.fly_claim, fly_global: pr.fly_global, running: pr.running ? pr.running.start + pr.running.minutes * 60000 : 0, running_total: pr.running ? pr.running.minutes * 60000 : 0,
              running_label: pr.running ? cleanFocusLabel(pr.running.label, 30) : "",
              next: pr.next ? { name: pr.next.name, hours: pr.next.hours } : null, discount: pr.discount, limit: pr.limit, orders: pr.today.orders,
              claim_given: pr.claim_given || 0 };
          }
          // 在线玩家的事件全发（在线优先）；离线玩家只发插件能离线处理并确认的 focus/setlevel/claim/title。
          // 离线的 give/levelup/fly 插件不会确认，离线的 pwconfirm 插件会直接丢掉，都留在库里等玩家上线再发
          const events = this.all(`SELECT id, uuid, type, data FROM events WHERE acked = 0
            AND (uuid IN (SELECT value FROM json_each(?)) OR type IN ('focus', 'setlevel', 'claim', 'title'))
            ORDER BY (uuid IN (SELECT value FROM json_each(?))) DESC, id LIMIT 100`, onlineIds, onlineIds)
            .map((e) => ({ id: e.id, uuid: e.uuid, type: e.type, data: JSON.parse(e.data) }));
          this.maintain();
          return json({ events, players, now: Date.now(), day: day() });
        });
      }
      if (path === "/api/server/admin") return json(this.admin(body.by, body));
      const uuid = body.uuid;
      if (!uuid) return json({ error: "缺少玩家" }, 400);
      this.ensurePlayer(uuid, body.name);
      if (path === "/api/server/revive") { // 每日复活：被锁的玩家登录时立刻核对今日番茄数（不用等 5 秒一轮的同步）
        const d = day();
        const row = this.one("SELECT sessions FROM daily WHERE uuid = ? AND day = ?", uuid, d);
        return json({ ok: true, day: d, today_tomatoes: row?.sessions || 0 });
      }
      if (path === "/api/server/setpw") { // 游戏里的对话框直接设网页密码
        const bad = pwProblem(body.password);
        if (bad) return json({ error: bad });
        const hash = await pwHash(body.password);
        this.tx(() => {
          this.run("UPDATE players SET pw = ? WHERE uuid = ?", hash, uuid);
          this.run("DELETE FROM sessions WHERE uuid = ?", uuid);
        });
        return json({ ok: true });
      }
      if (path === "/api/server/pwconfirm") { // 玩家在游戏里点了「确认网页注册」
        return this.tx(() => {
          this.run("DELETE FROM pw_pending WHERE expires < ?", Date.now());
          const pd = this.one("SELECT * FROM pw_pending WHERE token = ? AND uuid = ?", String(body.token || ""), uuid);
          if (!pd) return json({ error: "确认已过期，请回网页重新注册" });
          this.run("UPDATE players SET pw = ? WHERE uuid = ?", pd.pw, uuid);
          this.run("DELETE FROM pw_pending WHERE uuid = ?", uuid);
          this.run("DELETE FROM sessions WHERE uuid = ?", uuid);
          return json({ ok: true });
        });
      }
      if (path === "/api/server/buy") {
        const rid = parseRid(body.rid);
        if (rid.error) return json({ error: rid.error }, 400);
        const res = this.buy(uuid, body.item, body.count, rid.rid);
        if (res.status) { const { status, ...out } = res; return json(out, status); }
        return json(res);
      }
      if (path === "/api/server/earn") { // 打怪掉金币，每天有上限；带 rid 时同一请求重试不重复加币
        const amount = Math.floor(Number(body.amount));
        if (!(amount > 0 && amount <= 5000)) return json({ error: "金额不对" }, 400);
        const rid = parseRid(body.rid);
        if (rid.error) return json({ error: rid.error }, 400);
        const boss = body.kind === "boss";
        const kind = boss ? "boss" : "mob";
        const cap = boss ? BOSS_DAILY_CAP : MOB_DAILY_CAP;
        return this.tx(() => {
          const p = this.one("SELECT coins FROM players WHERE uuid = ?", uuid);
          if (!p) return json({ error: "没有这个玩家" }, 404);
          const d = day();
          if (rid.rid) {
            const prev = this.one("SELECT uuid, kind, granted FROM earned_rid WHERE rid = ?", rid.rid);
            if (prev) {
              if (prev.uuid !== uuid || prev.kind !== kind) return json({ error: "请求编号已被占用" }, 409);
              const row = this.one("SELECT mob, boss FROM daily WHERE uuid = ? AND day = ?", uuid, d);
              return json({ ok: true, granted: prev.granted, today: (row && row[kind]) || 0, cap, coins: p.coins });
            }
          }
          this.run("INSERT OR IGNORE INTO daily(uuid, day) VALUES(?, ?)", uuid, d);
          const row = this.one("SELECT mob, boss FROM daily WHERE uuid = ? AND day = ?", uuid, d) || {};
          const got = row[kind] || 0;
          const granted = Math.max(0, Math.min(amount, cap - got));
          if (granted > 0) {
            this.run(`UPDATE daily SET ${kind} = ${kind} + ? WHERE uuid = ? AND day = ?`, granted, uuid, d);
            this.coins(uuid, granted, boss ? "击败 Boss" : "打怪");
          }
          if (rid.rid) this.run("INSERT INTO earned_rid(rid, uuid, kind, granted, created) VALUES(?,?,?,?,?)", rid.rid, uuid, kind, granted, Date.now());
          return json({ ok: true, granted, today: got + granted, cap, coins: p.coins + granted });
        });
      }
      if (path === "/api/server/charge") {
        // 游戏里用修理、吃饱、回血等功能扣金币；带 rid 时同一请求重试不重复扣
        const amount = Math.floor(Number(body.amount));
        const reason = String(body.reason || "使用功能").replace(/[^\p{L}\p{N} ×·（）()]/gu, "").slice(0, 30);
        if (!(amount > 0 && amount <= 100000)) return json({ error: "金额不对" }, 400);
        const rid = parseRid(body.rid);
        if (rid.error) return json({ error: rid.error }, 400);
        return this.tx(() => {
          const p = this.one("SELECT coins FROM players WHERE uuid = ?", uuid);
          if (!p) return json({ error: "没有这个玩家" }, 404);
          if (rid.rid) {
            const prev = this.one("SELECT uuid, amount FROM charged_rid WHERE rid = ?", rid.rid);
            if (prev) {
              if (prev.uuid !== uuid || prev.amount !== amount) return json({ error: "请求编号已被占用" }, 409);
              return json({ ok: true, coins: p.coins });
            }
          }
          if (p.coins < amount) return json({ error: `金币不够，需要 ${amount}，你有 ${p.coins}` });
          this.coins(uuid, -amount, reason);
          if (rid.rid) this.run("INSERT INTO charged_rid(rid, uuid, amount, created) VALUES(?,?,?,?)", rid.rid, uuid, amount, Date.now());
          return json({ ok: true, coins: p.coins - amount });
        });
      }
      if (path === "/api/server/grant") { // 游戏里的道具发东西：飞行券、金币、称号
        const n = Math.floor(Number(body.amount));
        const reason = String(body.reason || "游戏道具").replace(/[^\p{L}\p{N} ×·（）()]/gu, "").slice(0, 30);
        const rid = parseRid(body.rid);
        if (rid.error) return json({ error: rid.error }, 400);
        if (body.kind === "fly_global" || body.kind === "fly_claim") {
          if (!(n > 0 && n <= 20)) return json({ error: "数量不对" }, 400);
          return this.tx(() => {
            if (rid.rid) {
              const seen = this.grantRid(rid.rid, uuid, body.kind, n, "");
              if (seen?.conflict) return json({ error: "请求编号已被占用" }, 409);
              if (seen) return json({ ok: true, rid: true, duplicate: true });
            }
            this.run(`UPDATE players SET ${body.kind} = ${body.kind} + ? WHERE uuid = ?`, n, uuid);
            this.run("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)", uuid, 0, `${reason}：${body.kind === "fly_global" ? "全图" : "领地"}飞行券 +${n}`, Date.now());
            if (rid.rid) this.saveGrantRid(rid.rid, uuid, body.kind, n, "");
            return json(rid.rid ? { ok: true, rid: true } : { ok: true });
          });
        }
        if (body.kind === "coins") {
          if (!(n > 0 && n <= 100000)) return json({ error: "数量不对" }, 400);
          return this.tx(() => {
            const p = this.one("SELECT coins FROM players WHERE uuid = ?", uuid);
            if (!p) return json({ error: "没有这个玩家" }, 404);
            if (rid.rid) {
              const seen = this.grantRid(rid.rid, uuid, "coins", n, "");
              if (seen?.conflict) return json({ error: "请求编号已被占用" }, 409);
              if (seen) return json({ ok: true, coins: p.coins, rid: true, duplicate: true });
            }
            this.coins(uuid, n, reason);
            if (rid.rid) this.saveGrantRid(rid.rid, uuid, "coins", n, "");
            const after = this.one("SELECT coins FROM players WHERE uuid = ?", uuid);
            return json({ ok: true, coins: after ? after.coins : p.coins + n, rid: !!rid.rid });
          });
        }
        if (body.kind === "title") {
          if (!rid.rid) return json(this.setTitle(uuid, body.text, true));
          const text = typeof body.text === "string" ? body.text : "";
          return this.tx(() => {
            const seen = this.grantRid(rid.rid, uuid, "title", 0, text);
            if (seen?.conflict) return json({ error: "请求编号已被占用" }, 409);
            if (seen) return json({ ok: true, rid: true, duplicate: true });
            const res = this.setTitle(uuid, body.text, true);
            if (res.error) return json(res);
            this.saveGrantRid(rid.rid, uuid, "title", 0, text);
            return json({ ...res, rid: true });
          });
        }
        return json({ error: "未知类型" }, 400);
      }
      if (path === "/api/server/fly") return json(this.useTicket(uuid, body.kind));
      if (path === "/api/server/title") return json(this.setTitle(uuid, body.text));
      if (path === "/api/server/focus") {
        if (body.action === "finish") return json(this.focusFinish(uuid));
        if (body.action === "cancel") return json(this.focusCancel(uuid));
      }
      return json({ error: "未知接口" }, 404);
    }

    if (path === "/api/board") return json(this.board());
    if (path === "/api/status") {
      const st = this.lastSyncState();
      return json({ registered: !!this.one("SELECT v FROM meta WHERE k = 'server_key'"), last_sync: st && st.t, ago_sec: st ? Math.round((Date.now() - st.t) / 1000) : null,
        online: st ? st.online.length : 0, ops: st && st.ops, plugin: st && st.v });
    }

    // 防跨站：会改数据的接口只接受本站发出的 POST + JSON
    if (path !== "/api/me" && path !== "/api/history") {
      if (req.method !== "POST") return json({ error: "请用 POST" }, 405);
      const origin = req.headers.get("origin");
      if (origin && origin !== url.origin) return json({ error: "来源不对" }, 403);
      if (!(req.headers.get("content-type") || "").includes("application/json")) return json({ error: "格式不对" }, 415);
    }
    if (path === "/api/register" || path === "/api/login") {
      if (this.authLimited(req.headers.get("cf-connecting-ip") || "")) return json({ error: "操作太频繁，过一分钟再试" }, 429);
      const name = String(body.name || "").trim();
      if (!/^[A-Za-z0-9_]{2,16}$/.test(name)) return json({ error: "游戏 ID 不对" });
      const p = this.findPlayer(name);
      if (path === "/api/register") {
        const bad = pwProblem(body.password);
        if (bad) return json({ error: bad });
        if (!p) return json({ error: "没找到这个玩家，先进一次服务器" });
        const st = this.lastSyncState();
        const online = st && Date.now() - st.t < 60000 ? st.online.map((n) => n.replace(/\*$/, "").toLowerCase()) : [];
        if (!online.includes(p.name.toLowerCase())) return json({ error: "请先进服务器，注册要在游戏里点确认" });
        const hash = await pwHash(body.password);
        const now = Date.now();
        const prev = this.one("SELECT token, expires FROM pw_pending WHERE uuid = ?", p.uuid);
        if (prev && prev.expires > now && prev.expires > now + 240000) {
          // 一分钟内重复提交：沿用已经发出去的确认消息，只把密码换成这次的，不刷屏
          this.run("UPDATE pw_pending SET pw = ? WHERE token = ?", hash, prev.token);
          return json({ ok: true, wait: true });
        }
        const t = rand(16);
        this.tx(() => {
          this.run("DELETE FROM pw_pending WHERE uuid = ?", p.uuid);
          this.run("INSERT INTO pw_pending VALUES(?,?,?,?)", t, p.uuid, hash, now + 300000);
          this.event(p.uuid, "pwconfirm", { token: t });
        });
        return json({ ok: true, wait: true });
      }
      // 登录：连错 5 次锁 10 分钟
      const key = name.toLowerCase();
      const f = this.one("SELECT * FROM login_fail WHERE name = ?", key);
      if (f && f.until > Date.now()) return json({ error: `错太多次了，${Math.ceil((f.until - Date.now()) / 60000)} 分钟后再试` });
      if (!p || !p.pw || !(await pwCheck(String(body.password || ""), p.pw))) {
        // 只给存在的账号记账：随便编的名字不写 login_fail，表不会无限增长
        if (p && p.pw) {
          const n = (f && f.until <= Date.now() && f.count >= 5 ? 0 : f?.count || 0) + 1;
          this.run("INSERT OR REPLACE INTO login_fail VALUES(?,?,?)", key, n, n >= 5 ? Date.now() + 600000 : 0);
        }
        return json({ error: p && !p.pw ? "这个账号还没设密码，先注册" : "游戏 ID 或密码不对" });
      }
      this.run("DELETE FROM login_fail WHERE name = ?", key);
      this.run("DELETE FROM sessions WHERE expires < ?", Date.now());
      const tk = rand(32);
      this.run("INSERT INTO sessions VALUES(?,?,?)", tk, p.uuid, Date.now() + SESSION_DAYS * 86400000);
      return json({ ok: true }, 200, { "set-cookie": `jh=${tk}; Path=/; Max-Age=${SESSION_DAYS * 86400}; HttpOnly; Secure; SameSite=Lax` });
    }
    const token = (req.headers.get("cookie") || "").match(/(?:^|;\s*)jh=([^;]+)/)?.[1] || "";
    const s = token && this.one("SELECT * FROM sessions WHERE token = ? AND expires > ?", token, Date.now());
    if (!s) return json({ error: "未登录" }, 401);
    const uuid = s.uuid;

    if (path === "/api/me") return json(this.profile(uuid));
    if (path === "/api/logout") { this.run("DELETE FROM sessions WHERE token = ?", token); return json({ ok: true }); }
    if (path === "/api/focus/start") return json(this.focusStart(uuid, body.minutes, body.label));
    if (path === "/api/focus/finish") return json(this.focusFinish(uuid));
    if (path === "/api/focus/cancel") return json(this.focusCancel(uuid));
    if (path === "/api/shop/buy") return json(this.buy(uuid, body.item, body.count));
    if (path === "/api/fly") return json(this.useTicket(uuid, body.kind));
    if (path === "/api/title") return json(this.setTitle(uuid, body.text));
    if (path.startsWith("/api/admin")) {
      const me = this.one("SELECT name, admin FROM players WHERE uuid = ?", uuid);
      if (!me || !(me.admin || this.isWebAdmin(me.name))) return json({ error: "不是管理员（要在 admins.txt 名单里，或开着管理模式/是 OP）" }, 403);
      if (body.action === "resetkey") { // 服务器重装后密钥变了：清掉旧的，5 分钟内允许插件自动重新注册
        this.run("DELETE FROM meta WHERE k = 'server_key'");
        this.run("INSERT OR REPLACE INTO meta VALUES('reg_open_until', ?)", String(Date.now() + REG_OPEN_MS));
        this.regBad.clear();
        return json({ ok: true });
      }
      return json(this.admin(me.name, body));
    }
    if (path === "/api/history") {
      const focus = this.all(`SELECT start, COALESCE(finished, start) AS finished, COALESCE(minutes, 0) AS minutes, label, COALESCE(coins, 0) AS coins
        FROM focus WHERE uuid = ? AND status = 'done' ORDER BY COALESCE(finished, start) DESC, id DESC LIMIT 30`, uuid)
        .map((r) => ({
          start: r.start, finished: r.finished, minutes: Number((Number(r.minutes) || 0).toFixed(2)),
          label: historyLabel(r.label), coins: Number(r.coins) || 0,
        }));
      const since = day(Date.now() - 6 * 86400000);
      const cutoff = Date.parse(since + "T00:00:00+08:00");
      const tagsMap = new Map();
      for (const r of this.all(`SELECT label, COALESCE(minutes, 0) AS minutes, COALESCE(coins, 0) AS coins
        FROM focus WHERE uuid = ? AND status = 'done' AND COALESCE(finished, start) >= ?`, uuid, cutoff)) {
        const label = historyLabel(r.label);
        const cur = tagsMap.get(label) || { label, sessions: 0, minutes: 0, coins: 0 };
        cur.sessions += 1;
        cur.minutes = Number((cur.minutes + (Number(r.minutes) || 0)).toFixed(2));
        cur.coins += Number(r.coins) || 0;
        tagsMap.set(label, cur);
      }
      const tags = [...tagsMap.values()].sort((a, b) => b.minutes - a.minutes || (a.label < b.label ? -1 : a.label > b.label ? 1 : 0));
      return json({
        ledger: this.all("SELECT delta, reason, created FROM ledger WHERE uuid = ? ORDER BY id DESC LIMIT 30", uuid),
        days: this.all("SELECT day, focus_sec FROM daily WHERE uuid = ? AND day >= ? ORDER BY day", uuid, day(Date.now() - 29 * 86400000)),
        focus, tags,
      });
    }
    return json({ error: "未知接口" }, 404);
  }
}

const PACK_CHUNK = 1000000; // 资源包每块大小（Durable Object 单个值上限 2 MB）
const PACK_MAX = 20000000;
const MOB_DAILY_CAP = 20; // 每天打怪最多拿多少金币（专注 1 小时 = 24，打怪只是零花；Boss 不算在内）
const BOSS_DAILY_CAP = 100; // 每天击败 Boss 最多拿多少金币（和打怪分开算）

export default {
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    if (url.pathname === "/" || url.pathname === "/index.html") {
      return new Response(HTML, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-cache" } });
    }
    if (url.pathname === "/api/config") {
      return json({ ranks: DATA.ranks, shop: DATA.shop }, 200, { "cache-control": "public, max-age=300" });
    }
    // 以前的网页地图地址：地图已停用，回首页
    if (url.pathname === "/map" || url.pathname.startsWith("/map/")) return Response.redirect(url.origin + "/", 302);
    const icon = url.pathname.match(/^\/icons\/([a-z0-9_]+)\.png$/);
    if (icon) {
      const cache = caches.default;
      let res = await cache.match(req);
      if (!res) {
        let r = await fetch(`https://raw.githubusercontent.com/${DATA.repo}/icons/${icon[1]}.png`, { headers: { "user-agent": "mc-jianghu" } });
        if (!r.ok) r = await fetch(`https://cdn.jsdelivr.net/gh/${DATA.repo}@icons/${icon[1]}.png`);
        if (!r.ok) return new Response("not found " + r.status, { status: 404 });
        res = new Response(r.body, { headers: { "content-type": "image/png", "cache-control": "public, max-age=604800" } });
        ctx.waitUntil(cache.put(req, res.clone()));
      }
      return res;
    }
    if (url.pathname.startsWith("/api/") || url.pathname === "/pack.zip" || url.pathname === "/pack.sha1") {
      const hub = env.HUB.get(env.HUB.idFromName("main"));
      try {
        return await hub.fetch(req);
      } catch (e) {
        console.error(e);
        return json({ error: "服务器出错了：" + String(e && e.message || e).slice(0, 200) }, 500);
      }
    }
    return new Response("not found", { status: 404 });
  },
};
