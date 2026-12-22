// 正版模式白名单合并的纯逻辑检查（不连 Mojang）：不能让 Paper 档案缓存里的旧离线 UUID 写进 whitelist.json。
import fs from "node:fs";
import path from "node:path";
import { run } from "../harness/util.mjs";

function findJar(root, re) {
  const stack = [root];
  while (stack.length) {
    const d = stack.pop();
    for (const e of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, e.name);
      if (e.isDirectory()) stack.push(p);
      else if (re.test(e.name)) return p;
    }
  }
  throw new Error(`找不到 jar：${re}`);
}

function allJars(root) {
  const out = [];
  for (const e of fs.readdirSync(root, { withFileTypes: true })) {
    const p = path.join(root, e.name);
    if (e.isDirectory()) out.push(...allJars(p));
    else if (e.name.endsWith(".jar")) out.push(p);
  }
  return out;
}

export default {
  title: "正版白名单合并不写离线 UUID",
  timeout: 120000,
  async run(t) {
    t.step("调用 WhitelistFix.mergeOnline 检查离线/坏 UUID 被拒绝");
    const libs = path.join(t.server.dir, "libraries");
    const compileCp = [
      t.ctx.pluginJar,
      findJar(libs, /^paper-api-.*\.jar$/),
      findJar(libs, /^gson-.*\.jar$/),
    ].join(path.delimiter);
    const runCp = [t.ctx.pluginJar, ...allJars(libs)].join(path.delimiter);
    const dir = path.join(t.ctx.work, "wlcheck");
    const src = path.join(dir, "src", "site", "zefx", "jianghu", "WhitelistMergeCheck.java");
    const classes = path.join(dir, "classes");
    fs.mkdirSync(path.dirname(src), { recursive: true });
    fs.writeFileSync(src, `package site.zefx.jianghu;
import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
public class WhitelistMergeCheck {
  static int bad = 0;
  static void check(boolean ok, String msg) {
    if (!ok) { System.out.println("FAIL " + msg); bad++; } else System.out.println("OK " + msg);
  }
  static JsonArray arr(String json) { return JsonParser.parseString(json).getAsJsonArray(); }
  static String find(JsonArray a, String name) {
    for (JsonElement el : a) {
      JsonObject o = el.getAsJsonObject();
      if (o.has("name") && o.get("name").getAsString().equalsIgnoreCase(name)) return o.get("uuid").getAsString();
    }
    return null;
  }
  static int count(JsonArray a, String name) {
    int n = 0;
    for (JsonElement el : a) {
      JsonObject o = el.getAsJsonObject();
      if (o.has("name") && o.get("name").getAsString().equalsIgnoreCase(name)) n++;
    }
    return n;
  }
  public static void main(String[] args) throws Exception {
    UUID offH = WhitelistFix.offline("Hachimew");
    UUID offBob = WhitelistFix.offline("Bob");
    UUID offGhost = WhitelistFix.offline("Ghost");
    UUID goodNotch = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    UUID goodGhost = UUID.fromString("11111111-1111-4111-8111-111111111111");
    UUID goodAlice = UUID.fromString("22222222-2222-4222-8222-222222222222");
    JsonArray in = arr("[{\\"uuid\\":\\"" + offH + "\\",\\"name\\":\\"Hachimew\\"},"
        + "{\\"uuid\\":\\"" + goodNotch + "\\",\\"name\\":\\"Notch\\"},"
        + "{\\"uuid\\":\\"" + offGhost + "\\",\\"name\\":\\"Ghost\\"}]");
    Map<String, WhitelistFix.Resolved> resolved = new LinkedHashMap<>();
    resolved.put("hachimew", new WhitelistFix.Resolved("Hachimew", offH));
    resolved.put("notch", new WhitelistFix.Resolved("Notch", WhitelistFix.offline("Notch")));
    resolved.put("ghost", new WhitelistFix.Resolved("Ghost", goodGhost));
    resolved.put("bob", new WhitelistFix.Resolved("Bob", offBob));
    resolved.put("alice", new WhitelistFix.Resolved("Alice", goodAlice));
    JsonArray out = new JsonArray();
    List<String> changes = WhitelistFix.mergeOnline(in, out, resolved, List.of("Hachimew", "Bob", "Alice"));
    check(offH.toString().equals(find(out, "Hachimew")), "旧离线条目不会被伪离线结果改动");
    check(goodNotch.toString().equals(find(out, "Notch")), "正版 UUID 不会被离线结果覆盖");
    check(goodGhost.toString().equals(find(out, "Ghost")), "有效正版 UUID 会替换旧离线条目");
    check(find(out, "Bob") == null, "离线 UUID 结果不会新增进白名单");
    check(goodAlice.toString().equals(find(out, "Alice")), "有效正版 UUID 结果可以新增");
    check(count(out, "Hachimew") == 1, "同名条目不会重复");
    check(changes.stream().noneMatch(s -> s.contains("Bob") || s.contains("Notch")), "改动列表没有坏结果");

    // 读写文件：坏 whitelist.json 不能当成空数组覆盖，正常写用临时文件原子替换
    Path tmpDir = Files.createTempDirectory("wlcheck");
    try {
      File missing = tmpDir.resolve("missing.json").toFile();
      JsonArray empty = WhitelistFix.readArray(missing);
      check(empty != null && empty.size() == 0, "不存在的 whitelist.json 读成空数组");
      File good = tmpDir.resolve("good.json").toFile();
      WhitelistFix.writeAtomic(good, "[{\\"uuid\\":\\"" + offH + "\\",\\"name\\":\\"Hachimew\\"}]\\n");
      JsonArray goodArr = WhitelistFix.readArray(good);
      check(goodArr != null && goodArr.size() == 1, "writeAtomic 写入后可读回 1 条");
      check(!new File(good.getParentFile(), good.getName() + ".tmp").exists(), "writeAtomic 不残留 .tmp 临时文件");
      File badJson = tmpDir.resolve("bad.json").toFile();
      Files.writeString(badJson.toPath(), "{坏掉的 json");
      check(WhitelistFix.readArray(badJson) == null, "损坏的 whitelist.json 返回 null（调用方不会覆盖）");
      check(Files.readString(badJson.toPath()).equals("{坏掉的 json"), "损坏的 whitelist.json 原样保留");
      File notArr = tmpDir.resolve("notarr.json").toFile();
      Files.writeString(notArr.toPath(), "{\\"a\\":1}");
      check(WhitelistFix.readArray(notArr) == null, "不是 JSON 数组的 whitelist.json 返回 null");
      Files.writeString(good.toPath(), "[]\\n");
      WhitelistFix.writeAtomic(good, "[{\\"uuid\\":\\"" + offH + "\\",\\"name\\":\\"Hachimew\\"}]");
      check(WhitelistFix.readArray(good).size() == 1, "writeAtomic 原子替换已有文件后是新内容");
      check(new File(good.getParentFile(), good.getName() + ".tmp").exists() == false, "替换后仍不残留 .tmp");
    } finally {
      for (File f : tmpDir.toFile().listFiles()) f.delete();
      tmpDir.toFile().delete();
    }
    System.exit(bad == 0 ? 0 : 1);
  }
}
`);
    const javac = path.join(process.env.JAVA_HOME || "", "bin", "javac");
    const java = path.join(process.env.JAVA_HOME || "", "bin", "java");
    const c = await run(fs.existsSync(javac) ? javac : "javac", ["-encoding", "UTF-8", "-cp", compileCp, "-d", classes, src], { timeout: 60000 });
    t.eq(c.code, 0, `编译检查程序成功${c.code ? "：" + c.out.slice(-1000) : ""}`);
    const r = await run(fs.existsSync(java) ? java : "java", ["-cp", classes + path.delimiter + runCp, "site.zefx.jianghu.WhitelistMergeCheck"], { timeout: 60000 });
    t.eq(r.code, 0, `离线 UUID 拒绝断言全部通过${r.code ? "：" + r.out.slice(-1000) : ""}`);
    t.check(r.out.includes("OK 有效正版 UUID 会替换旧离线条目"), "走完了所有合并断言");
    t.check(r.out.includes("OK 损坏的 whitelist.json 返回 null（调用方不会覆盖）"), "走完了白名单文件读写断言");
  },
};
