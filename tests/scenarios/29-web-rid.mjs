// 网页管理员名单动态同步与 Worker 名单清洗：
// /api/server/sync 把 admins.txt 名单清洗后存进 meta：直接调 sync 验证 trim/lowercase/去重/非法名字/空数组覆盖；
// 插件每轮 sync 上报 admins.txt：加入名字 → 几秒内成为网页管理员，清空名单 → 撤掉（有记录时以同步名单为准），结束后原样还原 admins.txt。
import fs from "node:fs";
import path from "node:path";
import { offlineUuid, sleep } from "../harness/util.mjs";

const PW = "adminweb123";

async function postWeb(t, p, body, cookie) {
  const r = await fetch(t.worker.url + p, {
    method: "POST",
    headers: { "content-type": "application/json", ...(cookie ? { cookie } : {}) },
    body: JSON.stringify(body || {}),
  });
  const text = await r.text();
  let data = {};
  try { data = JSON.parse(text); } catch {}
  return { status: r.status, data, setCookie: r.headers.get("set-cookie") || "" };
}

async function waitFreshSync(t, timeout = 20000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const st = await t.worker.get("/api/status");
    if (st.ago_sec === 0) return;
    await sleep(150);
  }
  throw new Error("/api/status 的 ago_sec 一直不是 0（插件没在同步？）");
}

async function waitFor(pred, what, timeout = 25000) {
  const t0 = Date.now();
  let last;
  while (Date.now() - t0 < timeout) {
    last = await pred();
    if (last) return last;
    await sleep(250);
  }
  throw new Error(`等「${what}」超时（${timeout / 1000} 秒）`);
}

export default {
  title: "网页管理员名单同步（sync 清洗与 admins.txt 动态增删）",
  timeout: 180000,
  async run(t) {
    const name = "AdminWeb";
    const uuid = offlineUuid(name);
    t.step("准备网页玩家 AdminWeb");
    const sp = await t.worker.server("/api/server/setpw", { uuid, name, password: PW });
    t.check(sp.ok, "AdminWeb 设置网页密码");
    const login = await postWeb(t, "/api/login", { name, password: PW });
    const cookie = (login.setCookie.match(/jh=[^;]+/) || [])[0];
    t.check(login.data.ok && !!cookie, "AdminWeb 登录拿到 cookie");
    const me = async () => (await fetch(t.worker.url + "/api/me", { headers: { cookie } })).json();
    const adm = async () => postWeb(t, "/api/admin", { action: "list" }, cookie);

    t.step("直接调 /api/server/sync：admins 清洗（trim/lowercase/去重/非法丢弃），空数组覆盖（允许清空）");
    await waitFreshSync(t);
    const sync = (body) => t.worker.server("/api/server/sync", { online: [], ...body });
    let r = await sync({ admins: ["  AdminWeb  ", "ADMINWEB", "bad name", "x", "AdminWeb", 123, "中文名"] });
    t.check(r.events && Array.isArray(r.events), "带 admins 的 sync 正常返回");
    t.check((await me()).admin === true, "清洗后的 AdminWeb（大写/空格）成为网页管理员");
    t.check((await adm()).status === 200, "AdminWeb 能打开 /api/admin");
    r = await sync({ admins: [] });
    t.check(r.events && Array.isArray(r.events), "空数组 admins 同步正常返回");
    t.check((await me()).admin === false, "同步空名单后（允许清空）不再有管理员标记");
    const denied = await adm();
    t.check(denied.status === 403 && !!denied.data.error, "同步空名单后 /api/admin 返回 403");

    t.step("admins.txt 动态加入 AdminWeb → 插件同步后网页管理员生效");
    const file = path.join(t.server.dir, ".deploy", "src", "admins.txt");
    const orig = fs.readFileSync(file, "utf8");
    try {
      t.check(!/\bAdminWeb\b/.test(orig), "测试服 admins.txt 原本没有 AdminWeb");
      fs.writeFileSync(file, orig.endsWith("\n") ? orig + "AdminWeb\n" : orig + "\nAdminWeb\n");
      await waitFor(async () => (await me()).admin === true, "插件同步后 AdminWeb 成为网页管理员");
      t.check((await adm()).status === 200, "插件同步后 AdminWeb 能打开 /api/admin");

      t.step("admins.txt 清空 → 插件同步后网页管理员撤掉");
      fs.writeFileSync(file, "# 空名单（测试）\n");
      await waitFor(async () => (await me()).admin === false, "插件同步清空名单后 AdminWeb 不再有管理员权限");
      const denied2 = await adm();
      t.check(denied2.status === 403 && !!denied2.data.error, "插件同步空名单后 /api/admin 返回 403");
    } finally {
      fs.writeFileSync(file, orig); // 还原测试服 admins.txt，别影响后面的场景
    }
    t.eq(fs.readFileSync(file, "utf8"), orig, "测试服 admins.txt 已原样还原");
    await sleep(6500); // 等插件把原名册（Hachimew）再同步回网页
    await waitFreshSync(t);
  },
};
