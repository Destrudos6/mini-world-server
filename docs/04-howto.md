# 04 操作手册（step by step）

通用前置：

```sh
# clone（Hark 环境下用 GitHub 连接器凭据；别的环境用自己的凭据）
git clone -c http.sslCAInfo="$SSL_CERT_FILE" https://github.com/Destrudos6/mini-world-server.git mws
cd mws
# 提交
git add -A
git -c user.name=Hark -c user.email=hark@users.noreply.github.com commit -m "说明改了什么（中文）"
git -c http.sslCAInfo="$SSL_CERT_FILE" pull --rebase origin main   # Actions 经常自动推 lock，先 rebase
git -c http.sslCAInfo="$SSL_CERT_FILE" push origin HEAD:main
```

（没有 `$SSL_CERT_FILE` 的环境去掉 `-c http.sslCAInfo=...` 即可。）

推送后到 GitHub → Actions 看「更新插件版本」是否成功（改了 `custom/**`、`plugins.txt` 等时会触发）。成功后它会再推一个「自动更新插件版本」提交。**等它跑完再让用户重启**，否则服务器拉到的还是旧 jar。

---

## 1. 改配置

| 想改的 | 改哪里 | 生效 |
|---|---|---|
| 游戏版本 | `server.conf` 的 `MC_VERSION`（先确认所有插件都有这个版本，见第 2 节；道具外观也要用新版客户端重新生成，见第 5 节） | 推送 → Actions → 重启 |
| 内存预留 | `server.conf` 的 `RESERVE` | 重启 |
| 不自动升级插件 | `server.conf` 的 `AUTO_UPDATE=0` | 重启 |
| `server.properties` 的项（motd、难度、种子、白名单开关…） | `properties.txt`（**别写 `server-port`、`server-ip`**，面板管；值按字面写入，`motd` 里的 `\u00a7` 保持字面不要改成 §） | 重启（新服第一次开服时 server.properties 还不存在，第二次才生效） |
| 第三方插件生成的配置里的某一行 | `patches.txt`：`文件\|整行原文\|换成的内容`，`\n` 表示换行；**整行完全相同**才替换（原文按字面比较，含反斜杠/`\t`），所以原文要从插件生成的文件里原样复制（含前导空格）；换成的内容里只有 `\n` 会展开成换行 | 插件第一次生成文件后，下一次重启才改 |
| 想完全由仓库管的配置文件 | 放进 `server/<同样路径>`，每次开服覆盖 | 重启 |
| 只想给初始值、之后允许面板上改 | 放进 `server-init/<同样路径>` | 只在服务器上没有该文件时生效 |
| 等级表、权限、升级奖励 | `ranks.txt`（格式见文件头；`-` 开头的权限是禁止） | 推送 → Actions 生成分组 → 重启；网页需要重新部署才会用新门槛（第 8 节） |
| 商店价格 | `shop.txt` 手写区（标记行以上）；想批量重算跑 `scripts/gen_shop.py`（第 10 节） | 推送 → 重新部署网页（商品表打包在 Worker 里）；插件 30 分钟内自动拿到新表，或重启 |
| MiniWorld 插件数值（模块 jianghu） | 线上：服务器 `plugins/MiniWorld/config.yml`（让用户在面板文件管理里改，或在代码里改默认值）。仓库里的 `config.yml` **只影响新增的项**，已存在的项不会被覆盖 | 重启（插件没有 reload 命令） |
| 调整传送冷却 | 线上 `plugins/MiniWorld/config.yml` 的 `teleport-cooldown`（秒，默认 10，所有玩家传送共享，成功传送后才计时，0 = 关闭）和 `teleport-commands`（受冷却的命令主名列表）。仓库默认值在 `custom/jianghu/src/main/resources/config.yml`；正式服旧配置的 20 秒/旧命令列表由 `patches.txt` 自动迁移成 10 秒/新列表。Essentials 的 `teleport-cooldown`/`teleport-delay` 保持 0，别在 Essentials 里另设一套 | 重启 |
| 关掉屏幕右侧记分板 | 服务器 `plugins/MiniWorld` 的 `config.yml` 把 `hud.enabled` 改成 `false`（或改仓库默认值） | 重启 |
| 口渴值与理智值 | 线上 `plugins/MiniWorld` 的 `config.yml` 的 `vitals.*`（默认值和全部键见 docs/02 第 26 节；`vitals.enabled: false` 关闭口渴/理智） | 重启 |
| 查自己的口渴/理智 | 游戏内 `/jh vitals`（别名 `/jh 口渴`、`/jh 理智`） | 即时 |
| BetterModel 配置 | `server/plugins/BetterModel/config.yml` | 重启 |

### patches.txt 的坑

- 原文必须和文件里的整行一模一样，包括缩进和行尾注释。先在测试服生成一份原文件再抄。
- `from` 和 `to` 都按字面内容传：`from` 里写 `\t` 就匹配文件里的反斜杠+t（不会变成真 TAB）；`to` 里只有 `\n` 会变成换行，其他反斜杠原样写入（2026-12-21 起用 `ENVIRON` 传值，不再受 `awk -v` 转义影响）。CRLF 文件的行尾 `\r` 照旧保留。
- 一行只能换一次（换完后原文就不存在了，所以不会重复改）。要改回去得写反向补丁或手动改。
- 插件升级后默认配置的写法变了，补丁就会静默失效。升级重要插件后检查一下。

---

## 2. 加 / 删第三方插件

### plugins.txt 写法

```
luckperms                 Modrinth：写 modrinth.com/plugin/<slug> 的 slug
jenkins:EssentialsX       EssentialsX 系列（ci.ender.zone 的 lastSuccessfulBuild 里文件名前缀）
custom:jianghu            本仓库 custom/<模块名>/
# 开头是注释
```

### 加一个插件

1. **核对兼容性**（必须做，用户不希望装不上的东西）：
   - Modrinth：`curl -s 'https://api.modrinth.com/v2/project/<slug>/version?loaders=%5B%22paper%22%5D&game_versions=%5B%2226.3%22%5D'`，返回非空数组才行；优先 `version_type: release`。
   - Hangar：`curl -s 'https://hangar.papermc.io/api/v1/projects/<名>/versions?limit=25&platform=PAPER'`，看 `platformDependencies.PAPER` 里有没有 `26.3`。
   - Jenkins（只有 EssentialsX）：**`resolve.py` 不按游戏版本过滤**，直接取最新成功构建，要自己确认它支持当前版本。
   - 看插件主页/更新日志：是否停更、是否需要额外依赖（比如 mob-heads 需要 lib-5555ff）、是否要开端口（要开端口的不能用）、是否收费。
   - 许可：免费、能用于本服即可；有遥测/更新检查的尽量关掉（国内连不上会刷警告）。
2. 在 `plugins.txt` 合适的分组下加一行，写一句中文注释说明用途。
3. 推送 → Actions 跑 `resolve.py` 写 `plugins.lock`。打开 Actions 日志看有没有「以下插件查询失败」警告（`build-out/problems.txt`）。**旧 lock 里已有的插件查询失败时会沿用旧行**（不会删掉已装 jar）；全新插件找不到版本时不会出现在 lock 里。改过 `resolve.py` 可先跑 `python3 scripts/resolve.py --self-test`（不联网）。
4. 本地测试服验证能加载（第 12 节），至少看一次启动日志没有红字。
5. 用户重启服务器：第一次装插件并生成配置。
6. 需要改它的配置：写 `patches.txt` 或放 `server/`，再重启一次。
7. 和等级挂钩：
   - 插件功能需要权限才能用 → 把权限加到 `ranks.txt` 对应等级的权限列。
   - 插件默认给所有人权限（`default: true`）→ 在 Lv0 那一行写 `-权限名` 禁掉，再在解锁等级写上。
   - 未解锁时想提示「Lv.X 解锁」：在 `JiangHu.LOCKED` 里加命令 → 权限 → 中文名。
   - 想放进菜单：在 `DialogMenus.openMain()`（和 `MenuGui.open()` 箱子兜底版）加按钮；`DialogMenus` 用 `feature(p, buttons, 权限, 名字, 命令)`，会自动显示「Lv.X 解锁」。
8. 网页攻略页（`web/app.html` 的 `guide()`）加一句通俗说明，部署网页。
9. 汇报：插件名、版本、做什么、几级解锁、需要重启几次、哪些没实测。

### 删一个插件

1. 从 `plugins.txt` 删掉那一行（或加 `#` 注释掉并写原因，例如 `# claimfly  已停用：它会拦掉全图飞行`）。
2. 相关 `patches.txt` 行、`ranks.txt` 权限、菜单按钮、攻略文字一起删。
3. 推送 → Actions 更新 lock → 重启。`deploy.sh` 会删掉它之前装的 jar；**插件的配置文件夹和数据不会删**，要删就仿照 `deploy.sh` 里清理 BlueMap 的那段写一个一次性清理（注意别删世界存档）。

### 加一个自写插件模块

在 `custom/<名字>/` 放能 `gradle build` 的 Paper 插件（参考 `custom/jianghu/build.gradle.kts`，产物名固定），`plugins.txt` 加 `custom:<名字>`。Actions 会编译、发布到 `custom-latest`、写进 lock。一般直接往 jianghu 里加类更简单。

---

## 3. 加一个新道具（含外观）

1. **定义**：`MoonItems.java` 的 static 块加一行：

   ```java
   def("my_item", 2, Material.PAPER, "lodestone", 1, 16, "名字", "一句话说明", "第二行说明");
   //   id      池  原版物品        item_model  每次掉几个 堆叠 名字 说明...
   ```

   - 池：1 血月、2 黑月、3 死月（月相之夜随机掉）；4 死月凋零武器；5 暮色信物；6 暮色首领奖励。新开池子号要检查 `randomFrom(pool)` 的调用方和管理菜单（`MenuGui.openAdminItems` 把 ≥5 的都放「暮色道具」页）。
   - 商店道具（池 7）：不参与掉落，如 `build_wand` 建筑魔杖；在 `shop.txt` 标记行以上手写一行（如 `工具功能|build_wand|1|100|0|建筑魔杖`）；外观在 `LOOKS` 里写，如 `("draw", "build_wand")` 用 `draw()` 自绘 16×16 贴图（`handheld` 模型，CC0），写好后按第 5 节重新生成 `pack/`（不想换就写 `None` 用原版外观）；玩家在 `/shop` 或网页商店买，管理员 `/jh give <玩家> <道具id> [数量]` 需先开管理模式。
   - 第 4 个参数：`null` = 用原版物品本身的样子；写一个原版物品名（如 `"lodestone"`）= 用 `PAPER` 当载体，`item_model` 指向那个原版物品（不能放置、不会被误用）。
   - 名字朴素、中文、直接说用途（用户反感花哨和怪名）。
2. **效果**：在 `MoonPowers` 里按现有分段写（或新建类并在 `JiangHu.onEnable` 注册）。
   - 所有监听器第一步用 `mi.id(item)` / `mi.is(item, "my_item")` 判断，普通物品直接 return。
   - 改方块先 `mi.canBreak` / `mi.canPlace`；伤害用 `mi.hurt`（内部 `mayHurt` 不伤玩家、不伤别人的宠物、领地里的动物交给领地插件）。被拦时用 `MoonItems.bar(p, "原因", 颜色)` 在动作栏说明。
   - 自己的伤害/方块监听器开头加 `if (MoonItems.checking) return;`。
   - 冷却用 `mi.cooldown(p, id, 秒)`；消耗用 `MoonItems.consume(p, hand)`。
   - 需要网页发东西（金币、飞行券、称号）用 `mi.grant(...)`（接口 `/api/server/grant`）。
3. **数值**进 `config.yml`（中文注释），用 `mi.cfg("键", 默认)` 读。
4. **外观**：在 `scripts/gen_item_looks.py` 的 `LOOKS` 加一项（**必须加**，脚本会 assert 每个道具都有外观定义；不想换就写 `None`），然后按第 5 节重新生成 `pack/`。
5. 编译：`cd custom/jianghu && gradle --no-daemon build -x test`。
6. 本地测试服里 `/jh give <自己> my_item` 试效果（机器人测不了右键类交互的手感，汇报里写明）。
7. 文档：`docs/02-gameplay.md` 道具表、`web/app.html` 攻略里的月相道具说明。
8. 推送 → Actions → 用户重启。资源包哈希会变，在线玩家会收到新包。

---

## 4. 加首领 / 模型

### 新首领

1. `TwilightBoss.TYPES` 加一个 `Type(id, 名字, 原版实体, 颜色, 血条颜色, 信物id, 奖励id[], 血, 攻, 体型)`。
2. `MoonItems` 加信物（池 5，`PAPER` + 一个原版 item_model）和奖励（池 6）；奖励的属性写在 `TwilightBoss.decorate`。
3. `Twilight.onDeath` 里掉信物的数组 `{"naga_token", "lich_token", "hydra_token"}` 是写死的，**要把新信物加进去**。
4. 技能：`TwilightBoss.skills()` 的 `switch (t.id())` 加分支（`ready(le, 技能序号, 冷却秒, rage)` 管冷却，`rage` = 血量低于一半，冷却 ×0.6）。
5. `config.yml` 的 `twilight.bosses.<id>` 加 health/attack/scale（血 ≤1024，体型 ≤16）。
6. 管理菜单的召唤按钮会自动遍历 `TYPES`，不用改。
7. 外观：`gen_item_looks.py` 加信物和奖励的 LOOKS；模型见下。

### 模型（BetterModel）

- 引擎：BetterModel（MIT，Modrinth `bettermodel`）。模型文件放 `server/plugins/BetterModel/models/tw_<id>.bbmodel`（开服覆盖到服务器）。BetterModel 开服时按 `.bbmodel` 生成资源包到 `plugins/BetterModel/build.zip`（`pack-type: zip`、`build-folder-location: BetterModel/build`），`LookPack` 再把它合进总包。
- 插件按名字 `tw_<首领id>` 找模型（`TwilightModels.modelName`）。找不到模型就保持原版外观，不报错。
- 动画：生成脚本给了 `idle`、`walk`、`attack` 三个；`attack` 由 `TwilightModels.attack()` 在首领打人时播放。idle/walk 是否由 BetterModel 自动按状态播放：按目前效果是的（未在真客户端确认）。
- 模型按「首领生成时的默认体型」画；`attach(le, type, defaultScale)` 会用 `1/defaultScale` 抵消原版实体的放大，所以改了 config 里的 scale 模型会按比例跟着变。
- 只给装了资源包的玩家显示（`spawnCondition` + `LookPack.has(p)`）；玩家装好包/拒绝包时 `packLoaded`/`packGone` 刷新。
- 做模型的方法：
  - **自己用 Blockbench 画**（免费，https://www.blockbench.net/ ，新建「Generic Model」，存 `.bbmodel`，贴图嵌入文件）。这是授权最干净的方式。
  - **从暮色森林 1.21.x 转**：`git clone -b 1.21.x --depth 1 https://github.com/TeamTwilight/twilightforest.git /tmp/tf121`，`python3 scripts/gen_tw_models.py /tmp/tf121`。脚本解析模组 Java 里 `LayerDefinition` 的 `addOrReplaceChild/addBox`，换成 Blockbench 坐标（x 取反、y = 24 − y），贴图 base64 嵌进文件，加简单动画。新首领要在脚本里仿照 `naga()/lich()/hydra()` 写一个函数。
  - 用别人的免费模型前先按 docs/05 核对许可。
- 生成后可以用 `/workspace/work/mc/preview_bb.py` 这类脚本或直接在 Blockbench 里打开检查（预览脚本不在仓库里，未核实还在不在）。

---

## 5. 换材质（道具外观）

### 原理（为什么这样做）

- 道具仍是原版物品，只多一个物品组件 `custom_model_data.strings = ["jianghu:<id>"]`（`MoonItems.look`）。
- 资源包里**覆盖相关原版物品的「物品定义」** `assets/minecraft/items/<原版物品>.json`：改成 `minecraft:select`，`property: minecraft:custom_model_data`，`when: "jianghu:<id>"` 用我们的模型（`jianghu:item/<id>`），`fallback` 是原版定义原样。目前覆盖了 41 个原版物品定义（arrow、bow、potion、paper 载体用的 lodestone/recovery_compass/goat_horn… 等）。
- 好处：**没装资源包的人看到原版样子，不会是紫黑方块**；原版物品（没有这个字符串）不受影响；拒绝资源包也能玩（用户要求资源包可选）。
- **为什么不用 `item_model` 直接指向 `jianghu:xxx`**：没装包的玩家会看到紫黑缺失模型；而且 `item_model` 我们已经用来给 `PAPER` 载体指定原版样子。
- 弓类道具带拉弓三帧（`using_item` + `use_duration` 范围选择）；三叉戟只换背包/地上/展示框的图标，拿在手里还是原版立体三叉戟。
- 盔甲类（娜迦鳞甲、巫妖王冠、反伤胸甲、羽落靴、水息头盔、浮空护腿、幽灵外套）**只换了背包图标**，穿在身上还是原版盔甲样子。换穿戴外观需要 equippable 组件指向自定义 asset，没装包的人会看到隐形盔甲，所以没做。
- 以前发出去的旧道具：进服、开箱子、捡起时自动补标记（`MoonItems.refreshLook(s)`）。
- **记分板 HUD 字体图标**：口渴/理智两行用独立字体 `assets/jianghu/font/hud.json`（4 个 bitmap provider，PUA `\uE100`–`\uE103`）和 `assets/jianghu/textures/font/hud_*.png`，由 `gen_item_looks.py` 的 `HUD_ICONS`/`draw_hud` 生成（16×16，CC0）。**不要覆盖 `assets/minecraft/font/default.json`**；中文标签用默认字体，只有图标字符所在组件指定 `font = Key.key("jianghu", "hud")`。没装/拒绝资源包或包还没加载时自动回退纯文字 `口渴 60/100`、`理智 72/100`，包加载后下一次刷新改用图标。

### 步骤

1. 准备暮色森林 1.21.x 分支（只用这个分支，见 docs/05）：
   ```sh
   git clone -b 1.21.x --depth 1 https://github.com/TeamTwilight/twilightforest.git /tmp/tf121
   ```
   `gen_item_looks.py` 里写死了来源 commit `2479136accd8d7e486ca9849123b9ab32c1a26ac`（只用于署名）。如果分支更新了，署名要和实际用的 commit 一致：`git -C /tmp/tf121 rev-parse HEAD`，不一致就改脚本里的 `TF_COMMIT` 或 checkout 那个 commit。
2. 准备对应版本的原版客户端 jar（只读原版物品定义 JSON，不打包 Mojang 贴图）：
   ```sh
   python3 - <<'PY'
   import json, urllib.request
   m = json.load(urllib.request.urlopen("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"))
   v = next(x for x in m["versions"] if x["id"] == "26.3")
   vj = json.load(urllib.request.urlopen(v["url"]))
   urllib.request.urlretrieve(vj["downloads"]["client"]["url"], "/tmp/client-26.3.jar")
   PY
   ```
3. 改 `LOOKS` 表：
   - `("tf", "文件名")`：暮色森林 `textures/item/<文件名>.png` 原样。
   - `("tf_layers", [a, b])`：多层叠成一张。
   - `("tf_tint", [层...], 色相, 饱和度倍数, 亮度倍数)`：换色（改编作品）。
   - `("tf_flask", (R, G, B))`：暮色森林药瓶 + 染色液体。
   - `("tf_bow", "前缀")`：弓 + `_pulling_0/1/2` 三帧。
   - `("tf_block", "文件名")`：暮色森林 `textures/block/`。
   - `("draw", "函数名")`：本仓库自绘 16×16 像素图，在脚本的 `draw()` 里用代码画（CC0）。
   - `None`：保持原版。
   - 要用别的来源的贴图：仿照 `tf` 分支加一种 kind，**并在 credits 里写清来源和许可**。
4. 运行（需要 `pip install pillow`）：
   ```sh
   python3 scripts/gen_item_looks.py /tmp/tf121 /tmp/client-26.3.jar
   ```
   它会**整个删掉重建** `custom/jianghu/src/main/resources/pack/`（贴图、模型、41 个原版物品定义、`credits.txt`、`files.txt`，以及 HUD 独立字体 `assets/jianghu/font/hud.json` 和 4 张 HUD 图标 `assets/jianghu/textures/font/hud_*.png`）。**不要手改 pack/ 里的文件**，改了下次生成就没了。
5. 检查：`git diff --stat`；打开几张 png 看看；`credits.txt` 每个道具一行来源和许可。
6. 编译、推送、重启。

> 升级 Minecraft 版本时：被覆盖的 41 个原版物品定义是 26.3 的副本，新版本原版定义如果变了，没重新生成会让这些原版物品在装了包的客户端上显示异常。**换版本必须用新版客户端 jar 重新跑一遍**，并检查 `LookPack` 写的 `pack.mcmeta`（`min_format` 46、`max_format` 104）是否覆盖新版本。

---

## 6. 资源包合成与下发

- 合成（`LookPack.check`，开服 8 秒后，之后每 30 秒检查）：
  1. BetterModel 包 `plugins/BetterModel/build.zip`（或 `build/` 目录）；开服 3 分钟内等它生成；
  2. 插件 jar 里 `pack/`（按 `files.txt` 清单）。
  - 只合成这两份；菜单已经改成 Paper 原生 Dialog，不再找 MCGUI 插件，也不再并入 MCGUI 菜单界面包。
  - 同名文件：`atlases/*.json` 合并 `sources`，其他后来的覆盖前面的（会打日志）。
  - zip 里文件时间固定为 2000-01-01，内容不变哈希就不变（玩家不重复下载）。
  - 输出 `plugins/MiniWorld/pack.zip`，`pack.mcmeta` 描述里带「含暮色森林素材 CC BY-NC-SA 4.0，详见 credits.txt」。
- 上传：先 `GET /pack.sha1` 看网页上是不是同一个包，不是才 `POST /api/server/pack`（带服务器密钥）。网页分块存，**上限 20 MB**（目前约一百多 KB）。
- 下发：玩家进服 1 秒后，`sendResourcePacks`，地址 `https://mc.zefx.site/pack.zip?v=<sha1>`，带 sha1 校验，`required` 取 config（默认 false，可拒绝），提示文字取 `resource-pack.prompt` + 大小。包变了在线玩家会收到新包。记分板 HUD 只在 `LookPack.has(player)` 为真时发图标私有区字符，否则显示纯文字（不会出现方框）。
- Cloudflare 人机验证：mc.zefx.site 对部分 IP 会出 Cloudflare 质询（Managed Challenge）。插件的 UA `JiangHu-Bridge/1.0` 在测试时没被拦；如果日志出现同步 403 / 资源包上传失败、或玩家一直下不来包，可能是被质询拦了。解决：在 Cloudflare 控制台 zefx.site → 安全 → WAF → 自定义规则，加一条「跳过（Skip）」规则，表达式如
  `(http.host eq "mc.zefx.site" and (starts_with(http.request.uri.path, "/api/server/") or http.request.uri.path in {"/pack.zip" "/pack.sha1"}))`，跳过托管质询/机器人防护。**这条规则目前没有建**（之前的令牌没有改 WAF 的权限），需要用户自己点或给有权限的令牌；具体菜单名以 Cloudflare 当时界面为准（未核实）。

---

## 7. 改游戏内菜单

- 现代客户端主菜单是 `DialogMenus.openMain()` 构建的 Paper 原生 Dialog；按钮回调直接执行既有命令或打开 `MenuGui`/`ShopGui` 的密集列表页。
- `DialogMenus.supported(player)` 为 false（当前配置关闭，或玩家经 ViaVersion 旧协议进入）时，`/menu` 和 Shift+F 打开 `MenuGui` 箱子菜单。自动化机器人走这条路径。
- 文本、密码、搜索、数量等输入继续用 `ShopDialogs`。商品、精灵、管理员玩家/道具等大量条目仍使用原版箱子界面，不要硬塞进 Dialog 按钮列表。
- 新增主菜单入口时同时考虑箱子兜底：在 `DialogMenus.openMain()` 和 `MenuGui.open()` 加同一操作；需要二次确认时调用 `MenuGui.confirm()`，它会按客户端能力选择 Dialog 或箱子确认页。

## 8. 改网页并部署 Worker

1. 改 `web/worker.js`（后端）或 `web/app.html`（前端）。数据库加字段用 `try { ALTER TABLE ... ADD COLUMN ... } catch {}`，不要删表、不要改类名 `Hub`、不要改绑定名 `HUB`。
2. 构建：
   ```sh
   python3 scripts/build_worker.py          # 没有本地 names.json 时会从 icons 分支下载
   node --check build-out/worker.js         # 有 node 的话做个语法检查
   ```
3. 部署（需要 Cloudflare API 令牌，有 Workers 脚本编辑权限；**令牌只放环境变量，绝不写进仓库或文档**）：
   ```sh
   CF_API_TOKEN=*** python3 scripts/deploy_worker.py
   ```
   Worker 名默认 `mc-jianghu`；账户 ID 有默认值（在脚本里），也可用 `CF_ACCOUNT_ID` 覆盖。也可以用 wrangler，但仓库里没有 `wrangler.toml`，要自己按「模块 Worker + Durable Object 绑定 HUB→Hub」配置（未试过）。
4. 验证原有接口没坏：
   ```sh
   curl -s https://mc.zefx.site/api/status        # registered:true，ago_sec 应该是几秒（服务器开着时）
   curl -s https://mc.zefx.site/api/config | head -c 300
   curl -sI https://mc.zefx.site/pack.sha1
   curl -s -o /dev/null -w '%{http_code}\n' https://mc.zefx.site/
   ```
   有条件的话用 playwright 打开页面截图看一眼（之前用过：装 chromium，伪造 `/api/me` 看登录后页面）。
5. 想先在测试 Worker 上试：`JH_TEST=1 python3 scripts/build_worker.py && CF_WORKER_NAME=mc-jianghu-test CF_NEW=1 CF_API_TOKEN=*** python3 scripts/deploy_worker.py`（`JH_TEST=1` 时专注时长放大 2000 倍、番茄最短 0.05 分钟，方便测升级）。测完在 Cloudflare 删掉测试 Worker。
6. 想让 Actions 自动部署：仓库 Secrets 加 `CF_API_TOKEN`（用户决定）。
7. 网页改动不需要重启游戏服务器；但改了商品表/等级表，插件要 30 分钟内或重启后才拿到新表。

---

## 9. 白名单和管理员

### 加白名单玩家

线上是正版验证（`online-mode=true`），**只能加正版账号的游戏 ID**。

1. `whitelist.txt` 末尾加一行游戏 ID（和正版账号的名字一致，大小写不敏感），提交推送，让用户重启。开服后 `WhitelistFix` 会异步查 Mojang 正版 UUID 写入 `whitelist.json` 并重载白名单；查不到（名字写错或连不上 Mojang）时日志有警告，每分钟自动重试。
2. 急用：用户在面板控制台 `whitelist add 名字`，正版模式下原版命令直接按正版 UUID 记录、马上生效。之后仍建议把名字写进 `whitelist.txt`，否则以后重建服务器会丢。
3. 离线模式（本地测试服）：`deploy.sh` 按名字算离线 UUID 合并进 `whitelist.json`；先写 `.deploy/` 临时文件再 `mv -f` 原子替换，旧 `whitelist.json` 截断/损坏时按空名单重建合法 JSON（控制台加的人保留）；控制台 `whitelist add` 后插件几秒内改成离线 UUID。

删人：从 `whitelist.txt` 删掉**不会**从服务器的 `whitelist.json` 里删（deploy 只合并不删除；正版模式插件只补名单里缺的人），还要让用户在控制台 `whitelist remove 名字`。正版模式下控制台 remove 后不会立刻被加回，但 `whitelist.txt` 没删的话下次重启会再加回来。

> 切换正版/离线模式：合并后先等 Actions 自动编译并更新 `plugins.lock`（新 `plugins/jianghu.jar` 才带 `UuidSync`），首次切换前建议停服确认备份；之后关服后改 `properties.txt` 的 `online-mode`（`true` 正版 / `false` 离线），推送并重启一次。`deploy.sh` 开服前会自动按「切换前生效侧 → 切换后生效侧」同步玩家数据（两个方向都支持，可反复切）；同模式重启不覆盖。状态 `.deploy/uuid-sync.state` 以按玩家名前向记录 `pending_records=` 为准（每名字带来源侧、普通 pending/已决定补救/首次补救待映射、`pending_since`、started 检查点、目标基线时间与目标内容指纹（整文件/本人/共享三段）），同时兼容读取和派生写回旧的 `pending_*`/`pending_alt_*`/`rescue_names` 字段。完整切换在解析前写旧侧 `last_mode` 标记；有要同步的玩家时复制前先写检查点，每个目标文件原子替换前先写 `pending_write=` 预期指纹（多条写检查点用 `;` 拼一行，读取逐条校验）、写入后更新检查点，`Migrator` 每模块尝试后也更新目标内容指纹/时间；普通 pending 重试（含继续名单）、已决定补救和完整切换中来自源侧的旧名单都会比对目标指纹，目标在自己写入后又变化则保留目标并日志（`pending 重试保留…` / `完整切换保留…`）；共享文件指纹会掩码其他玩家 UUID（36 位带连字符或 32 位无连字符；别人迁移同一领地等文件不会误判本玩家变化），但整份共享文件被其他玩家/日常保存改动时只保留目标并保留 pending 冲突记录（不误删待重试，也不落回普通全量切换；需人工核对或按提示 `--force-rescue`），只有本人段变化才移出名单；旧 state 兼容：旧 `pending_continue_names` 按旧语义续完一次后记新指纹，`pending_target_stamps=-1`（目标当时不存在）目标仍空时继续，`0` 在普通重试与完整切换都退回时间兜底，旧 `rescue_names` 保留 `pending_since` 并参与保护；旧字段（桶级 rescue/continue、stamps 丢 -1、started、alt 合并 since 取 max）只用于旧/损坏 state，分不出改动来源的旧整文件指纹按冲突保留 pending；legacyContinue（无指纹 started）会按旧语义跳过本次目标指纹保护一次；DB-only（GSit/CoreProtect）指纹不读数据库，DB 变化不触发内容保护。首次无 state 的正版模式只在离线逐玩家数据更新/正版无数据时安全补救（逐玩家时间按可靠文件取最新聚合，共享文件 mtime 不参与；决定后记录目标指纹，部分失败/中断与玩家又玩过的边界都会核对内容）；共享文件-only 玩家也保存内容指纹，不再用 0 哨兵。反向切换遇到名单来源侧=目标侧时跳过这些玩家并按原方向保留，来源侧=本次源侧（含 `rescue_names`）同样检查目标变化；本次新失败按切换方向单独记录，不混方向；同模式启动只重试另一方向可重试名单并保留同侧名单。Mojang 查询结果缓存在 `.deploy/uuid-sync-mojang-cache`（成功/404 24 小时、暂时失败 5 分钟、最多 500 条），每次总请求上限 12。deploy.sh 拼接 JDBC jar 时用 `sort -V` 按版本号选最新。覆盖前备份到 `.deploy/uuid-sync-backup/<时间>/`（只含原本存在且被覆盖/修改的目标文件，含回滚状态快照 `uuid-sync.state.bak`；数据库伴随 `-wal`/`-shm`/`-journal`/`.wal` 若存在也会备份）；同步新建、原本不存在的目标文件不在备份里。恢复：停服 → 把备份目录里除 `uuid-sync.state.bak` 外的文件按原相对路径拷回服务器根目录 → 手动清理同步新建的目标侧文件 → `cp .deploy/uuid-sync-backup/<时间>/uuid-sync.state.bak .deploy/uuid-sync.state` → 重启。确实需要强制离线→正版时，先确认没有服务器进程，再在服务器根目录用面板 JDK 绝对路径执行（`JAVA_HOME` 可能没设，PATH 不保证有 `java`；deploy.sh 依次找 `/usr/bin/jdk/jdk-25*/bin/java`、`/usr/bin/jdk/jdk-2[1-9]*/bin/java`，最后才用 `java`）：`JAVA_BIN=$(ls -d /usr/bin/jdk/jdk-25*/bin/java 2>/dev/null | head -n 1); [ -n "$JAVA_BIN" ] || JAVA_BIN=$(ls -d /usr/bin/jdk/jdk-2[1-9]*/bin/java 2>/dev/null | head -n 1); [ -n "$JAVA_BIN" ] || JAVA_BIN=java; "$JAVA_BIN" -cp plugins/jianghu.jar site.zefx.jianghu.UuidSync --root . --src .deploy/src --prev online --mode online --force-rescue`。不要直接改 `server.properties`，也不要在同模式重启时手工复制覆盖。详见 docs/02 §12 和 docs/06 #15。

### 加管理员

1. `admins.txt` 加一行游戏 ID（会自动加进白名单）。
2. 推送 → 用户重启（插件从 `.deploy/src/admins.txt` 读名单，只有开服时才更新）。
3. 重启后插件每轮同步（约 5 秒）把名单上报给 Worker，网页管理员名单自动更新，**不用重新部署网页**（旧版 Worker 才需要手动部署一次；删掉名单里的人同理，清空名单也生效）。在那之前，新管理员开着管理模式（是 OP）时也能用网页管理（OP 会被同步成网页管理员）。
4. 告诉新管理员：平时是普通玩家，菜单「专注」栏最后一格开「管理模式」。

---

## 10. 商店自动定价（gen_shop.py）

需要一个数据目录：
- `items.json`：客户端 `assets/minecraft/items/` 下所有物品 ID 的 JSON 数组；
- `zh_cn.json`：中文语言文件（客户端 assets 索引里的 `minecraft/lang/zh_cn.json`，`build_assets.py` 里有下载方法）；
- `data/minecraft/recipe/*.json`、`data/minecraft/tags/item/**/*.json`、`data/minecraft/enchantment/*.json`：从服务端 jar 里解出（Paper 的 `paper.jar` 首次运行后会在 `versions/`/`cache/` 下有原版服务端 jar，或直接从 Mojang 下载 server.jar；具体解包路径未核实）。

然后 `python3 scripts/gen_shop.py <数据目录>`：标记行以上不动，以下重写。基准：原材料单价在脚本 `BASE` 表（专注 25 分钟 = 10 金币 ≈ 一组原木）。不卖的东西在脚本里排除。想单独调某件商品：把它挪到标记行以上手写，脚本会跳过手写区里已有的物品 ID（`have` 集合去重）。

上架新商品（例如附魔金苹果、不死图腾）：直接在 `shop.txt` 标记行以上手写一行 `分类|物品ID|每份数量|价格|最低等级|显示名`（标记行以下不要手改）；如果该物品原来在 `gen_shop.py` 的 `EXCLUDE` 里（不卖清单），要同时从排除正则里删掉。手写区已有的 ID 生成时会跳过（`have`）。改完图标：`python3 scripts/build_assets.py <输出目录>` 重新生成并更新 `icons` 分支（Mojang 贴图版权原因只放 `icons` 分支，不提交进 main；Actions 的 `update.yml` 也会在推 main 后自动重建 `icons` 分支）。`build_assets.py` 目前支持普通/手持模型、方块模型、箱子、盾牌（`minecraft:special`）模型；床、旗帜、头颅、饰纹罐等其它 `special`/`composite` 模型会出现在脚本输出的「缺 N 个」里，需要在 `render()` 补渲染逻辑（见 docs/06 第 89 条）。网页商店图标走 Worker `/icons/<id>.png` 代理，改了网页或商店数据要按第 8 节重新部署 Worker。

---

## 10.5 新增世界时的性能设置

- 插件里的 `WorldTune` 会自动给**主世界以外的世界**套用 `config.yml` 的 `performance.*` 限制：默认视距上限 8、模拟距离上限 6、怪物/动物/水生/环境上限 30/8/3/5、每 2 tick 才尝试刷一次怪，并且只往更省性能的方向调（已经更低的设置不会被抬高）。暮色世界开服即生效，以后新加的世界最多 5 秒内自动套用；下界和末地由 `excluded-worlds` 默认排除。
- 新世界创建前如果希望限制边界：把 `performance.extra-border-radius` 设成半径（例如 3000，即直径 6000 格），插件会在边界比目标大时缩小到该值；不想限制就保持 0。
- 视距/模拟距离上限只能填 2~32；边界半径换算成的直径要在 1~边界最大尺寸之间；填了范围外的值会跳过该项并在控制台打一条「世界性能：… 跳过」警告，不会影响开服和其他世界。
- 建议新世界先定好边界，再用 Chunky 等工具在低峰期预生成，避免玩家跑图时现场生成区块；`BetterModel` 的 `max-sight: 64` 已限制模型动画发包距离，新模型别放得到处都是。
- 上线后看控制台日志里的 `世界性能：已优化 <世界名>（视距 …）` 确认已套用；不需要手动执行命令。

---

## 10.6 世界事件（战争 / 饥荒 / 瘟疫 / 死亡）

- 默认自动运行（`world-events.enabled: true`）：每场持续 10–30 天（游戏内 20 分钟 = 1 天），结束后 5–50 天无事件日（单次最多 50 天，`normal-max-days` 写大了也按 50 算）；红月/黑月/死月不重置计时。状态存 `plugins/MiniWorld/world-events.yml`，删掉它会在下次开服重新开始计时。
- 改数值/天气：线上改 `plugins/MiniWorld/config.yml` 的 `world-events.*`（含义和默认值见 docs/03 第 4 节），重启一次生效。战争里 `retaliate-damage` 和 `retaliate-interval-seconds` 只在被动生物贴近到原版近战距离（约 3 格内）时才生效，`anger-radius` 只决定追多远就放弃，没有新增配置键，旧 `config.yml` 缺项时用默认值。
- 管理员（开管理模式）或面板控制台：`/jh event` 看状态和倒计时；`/jh event war|famine|plague|death [天数]` 开启（不填天数随机 10–30 天）；`/jh event end` 立刻结束当前事件（死亡事件期间管理员被锁在外面时用控制台结束）。菜单「世界事件」和管理员「事件」标签也能点（两次确认）。
- 玩家提醒：事件开始/结束全服提示，期间有 Boss 血条显示还剩几天；死亡事件阵亡后被踢出，事件结束前登录会被挡在门外，结束后自动放行。

## 10.7 每日复活

- 每天默认 5 次复活，网页每个番茄 +1 次（25/45/60/90 分钟 = 1/2/3/4 个），北京时间 0 点刷新、没用完的番茄作废；次数用完后再死会被踢出，没有番茄进不了服，完成番茄后重登自动扣 1 个进服。规则全文见 docs/02 第 20 节。
- 改基础次数：`plugins/MiniWorld/config.yml` 的 `revive.daily-lives`（默认 5，旧配置没有这一项时按 5 算），重启一次生效。
- 管理员（开管理模式）或面板控制台：`/jh revive [status] [玩家]` 看状态；`/jh revive reset <玩家|all>` 重置今日复活状态（比如误踢后放人进来）；`/jh revive day <yyyy-MM-dd|auto>` 模拟北京时间日期（测跨天刷新用，重启恢复真实日期）。
- 上线顺序：先部署网页 Worker（番茄档位和 `/api/server/revive` 都在网页），再重启游戏服加载新插件。只重启游戏服也能跑（基础 5 次复活照常，旧网页每个番茄都按 1 个算、且登录核对接口 404 会退回等 5 秒同步）。

---

## 10.8 跑酷世界

- **怎么进**：主菜单「跑酷世界」（原生 Dialog 主菜单按钮 / 旧客户端箱子主菜单槽 44），或 `/parkour`（别名 `/pk`）。现代客户端是原生 Dialog（列表页每页 6 张图，点进去是单图页）；旧客户端/测试机器人回退聊天栏可点菜单。规则、地图表、命令见 docs/02 第 23 节。
- **改地图 / 重新生成**：改 `scripts/gen_parkour_maps.py` 里对应的 `map_*` 函数，运行 `python3 scripts/gen_parkour_maps.py` 重写全部地图并重新校验（**不要手改** `custom/jianghu/src/main/resources/parkour/maps/*.json`）。推送后 Actions 编译 `jianghu.jar` 并更新 `plugins.lock`，重启 1 次。
- **改完要重摆**：插件启动时把 `plugins/MiniWorld/parkour-placed.yml` 里已有的记录当成「这张图已经摆好了」，不会按新 JSON 重摆；摆放也只写非空气方块，不会清掉旧图多出来的方块。导入的草稿每次摆放前会先清空自己的包围盒；已导入的完成地图要改起终点/检查点/朝向用管理员菜单的「重新设置起终点」（只改标记，方块不动；要换方块就删掉地图重新导入）。让改过的某张图生效：**停服** → 删掉 `parkour-placed.yml` 里那一行（`地图id: "x,y,z"`）→ 重启；下次用到这张图（`/parkour play` / `race` / `coords`）会重新摆放并写回记录（已有图的原有原点不会挪动；新分配的原点会跳过所有已被占用的网格位置）。旧位置残留的方块需要的话手动清掉（比如在 `parkour` 世界用 `/fill`）。
- **重置某张图 / 全部图**：停服删 `parkour-placed.yml` 里对应行，或删掉服务器根目录的 `parkour/` 世界目录。删掉 `parkour/` 后重启会重建虚空世界和大厅（y=64 的 7×7 石头平台、出生点 (0,65,0)）；`parkour-placed.yml` 里的旧原点记录还在，只是内存里的「已摆放」集合清空，每张图下次被用到时按记录的原点重放。如果连 `parkour-placed.yml` 也删了，重启后第一次用到时按地图 id 排序找空网格位置重新分配原点（跳过已被占用的，已删地图留下的原点记录也算占用）。不要运行中改 `parkour-placed.yml`（内存里的旧原点会在下次写盘时写回去）。
- **加新图**：
  1. 在 `scripts/gen_parkour_maps.py` 里仿照现有地图写一个 `map_<id>()` 函数（创建 `Course`：id、名称、难度、标签、简介，再用 `pad`/`start`/`checkpoints`/`finish`/`spawn_yaw`/`time_limit` 摆方块），并加进 `MAP_BUILDERS`。
  2. 运行 `python3 scripts/gen_parkour_maps.py`，看到「全部 N 张地图校验通过」；脚本写出 `parkour/maps/<id>.json` 并删掉目录里不在 `MAP_BUILDERS` 的旧 JSON。格式约束和校验规则见 [docs/parkour-maps.md](parkour-maps.md)。
  3. 推送 → Actions 编译插件并更新 `plugins.lock` → 重启 1 次。
  4. 不用手动摆：新图第一次被用到时按 128 格网格自动分配原点并摆放（从地图 id 排序序号开始，列号 `1 + 序号 % 5`、行号 `序号 / 5`、原点 `(128 + 列号×128, 64, 行号×128)`，找第一个没被已有原点占用的位置）；已有图仍按 `parkour-placed.yml` 里的原点，永不挪动（已删地图留下的原点也算占用，新图会跳过）。
- **链接导入外部地图（不改仓库、不用重启）**：
  1. 首次启用本版本插件后，服务器上会自动生成 `plugins/MiniWorld/parkour/links.txt`（UTF-8，带中文注释模板）。在面板「文件管理」里打开它，每行填一个地图文件的**直接下载链接**（不要填网盘网页/预览页）；可写 `链接 | 地图名字 | 难度`（难度 `入门`/`进阶`/`高手`，不写名字用文件名、不写难度默认`进阶`），`#` 开头是注释。只能填 `http://` 或 `https://`。
  2. 保存后等约 10 秒（插件每 10 秒看一次文件内容指纹；启动后第一次约 2 秒扫），或让管理员在游戏里打开 `菜单 → 管理员 → 世界 → 跑酷地图…` 点底部「重新检查链接文件」，或发 `/parkour linkscan`（控制台带 `jianghu.admin` 也能用 `linkscan`/`mapretry`/`mapdelete`）。下载和解析在后台做，不卡服：连接超时 15 秒、等响应头 30 秒、**读取响应体另有 30 秒硬截止**（发了响应头后卡住也会报「下载超时（30 秒）」，测试用系统属性 `miniworld.parkour.downloadTimeoutMs` 缩短），流式读取上限 8 MiB，最多 5 次重定向。
  3. **JSON 跑酷地图链接**（格式见 `docs/parkour-maps.md`）必须带合法的 `palette`、`layers`、`start` 和 `finish`（缺了或起终点越界直接报格式错误，**不会**变成草稿），校验通过后直接导入成可玩地图，立刻出现在 `/parkour list`；id 和已有地图重名会自动加 `_2`、`_3`。链接里写的名字/难度覆盖 JSON 里的。外部 JSON 只校验起终点/检查点坐标在地图范围内，不校验站立姿势（脚下空气、下面实心、头顶空气），站错了用管理员菜单「重新设置起终点」修正。成功/失败会给在线管理员发中文聊天提示。
  4. **方块文件链接**（Sponge v3/v2 `.schem`、原版结构 `.nbt`、Litematica `.litematic`）会先变成草稿（`imp_xxxxxxxx`）：方块放好但玩家看不到，需要管理员设起点和终点。转换时裁掉空边界后会在**顶部自动补一整层空气**（转换后高度 +1，所以单层 1 格高平图也能在顶层设起点/终点；原始高度已到 200 层会报「地图太高…最高只能 199 层」）。打开 `菜单 → 管理员 → 世界 → 跑酷地图…`，点草稿（如「草稿：名字」）→「开始设置起终点」：管理员会被传到地图上方、快捷栏换成 6 个工具（0 设起点 / 1 加检查点 / 2 设终点 / 3 撤销上一个 / 4 保存地图 / 5 取消导入），站在要走的地图方块上**右键脚下**依次设好，点快捷栏 4（或 `/parkour mapsave`）保存；也可以全程用命令：`/parkour mapedit <草稿id>` → 站好位置 `/parkour mapset start|cp|finish` → `/parkour mapsave`。已有导入地图也可在管理员菜单点「重新设置起终点」改标记，保存后保留原来的 `tags`/`description`/`time_limit` 并立刻生效。管理员若正在玩跑酷，直接开始编辑会先退出跑酷回到玩之前的位置再记编辑前状态，保存/取消/关闭管理模式后会回到**玩跑酷之前**的位置和模式，快捷栏物品和选中的槽位也会恢复；下线退出不传送（只恢复模式/飞行/物品栏，下次进服走原有规则送回主世界出生点）。保存后地图立刻可玩、不用重启。不想要就点「取消导入」/ `/parkour mapcancel`（要确认），会清掉已放的方块和原点，并把对应链接状态改成「草稿已取消（id），可点一下重新导入」；之后在管理员菜单点这条链接或在链接改动/`linkscan` 时能重新导入。
  5. **看导入状态 / 错误**：`plugins/MiniWorld/parkour/links-state.yml` 或管理员菜单的「跑酷地图管理」页列出每行链接状态（完成 / 草稿待设置起终点 / 失败+原因 / 地图已删除或草稿已取消+「可点一下重新导入」）；可重试条目点一下可重试（或 `/parkour linkscan`、`/parkour mapretry <行号或链接>`）。已完成且地图还在、或草稿还在的链接，手动 `mapretry` 会被挡回（「已经导入成功，不需要重试」/「已经有草稿在等待设置起终点，不需要重试」），不会重复下载；links.txt 没变时正常 10 秒轮询也不会自动重下失败/失效行，改了 links.txt 或 `linkscan` 才会重试（包括已删除/已取消的失效行）。常见错误：`下载失败：HTTP 404`（链接不是直接下载地址或文件被删）、`下载超时（30 秒）`、`下载失败：Content-Length 响应头格式不对`、`文件太大（超过 8 MiB）`、`地图太大：a×b×c，最大只能 120×200×120`、`地图太高：…最高只能 199 层`、`方块太多：超过 200000 个`、`不支持的方块：…`（文件里有本服版本不认识的方块，需要换方块重存；一次最多列 5 个）、`方块数据损坏（数字太长）`、`JSON 字段格式不对`、`这是网页的内容…`（填成了网盘/预览页）、`不支持旧版 MCEdit .schematic…`（用 WorldEdit/FAWE 另存为 Sponge .schem）、`这是压缩包（zip）…`（先解压，单独上传地图文件）。
  6. **注意**：links.txt 里删掉一行**不会**删除已经导入的地图或草稿；删除已导入地图用管理员菜单（「导入地图：名字」→「删除地图」，二次确认）或 `/parkour mapdelete <地图id>`（先删地图文件，成功后再清方块、原点、内存地图、成绩和标记；删文件失败则什么都不动；有人正在玩时不让删），对应链接状态会变成「地图已删除（id），可点一下重新导入」，可点链接或 `mapretry` 重新导入。内置 20 张地图不能编辑/删除。危险方块（命令方块、TNT、刷怪笼等）和液体/含水方块会被清成空气并在状态/草稿里给出数量警告；箱子等只保留方块状态，里面的东西丢弃。改 links.txt 和导入都不用重启；重启后草稿、原点、链接状态和导入地图都还在（草稿方块和进度不丢）。**黑石方块修复后要重摆**：2026-12-23 之前若已在服务器上摆过 `amethyst_corners`/`blackstone_gauntlet`/`night_fortress` 这 3 张图，旧图里误写的 `blackstone_bricks` 当时被跳过没放出来；重启新版后 `parkour-placed.yml` 仍认为它们摆好了，需要停服删掉 `parkour/` 世界，或删掉 `parkour-placed.yml` 里这 3 张图对应的行，再重启让它们重新摆放（只删 `parkour/` 世界会保留原记录和原点；删行后原点可能按空网格重新分配）。**只导入自己做的或已获授权的跑酷地图**，导入的文件只存在服务器数据目录，不要提交到公开仓库。
- **清个人成绩**：PB 和通关次数在 `plugins/MiniWorld/parkour.yml`（`players.<uuid>.maps.<地图id>.best`/`finishes`）；停服删掉对应记录或整个文件即可（文件不存在按空数据）。`parkour-placed.yml` 只记摆放原点，跟成绩无关。`players.<uuid>.return.loc/mode` 是在跑酷里下线时记的原位置，成功离开或被重新送回后会自动清掉。


## 10.9 匠造台（工具锻造）

- 规则、材料表、公式和界面见 docs/02 第 27 节。**改材料数值/部件消耗/工具倍率/特性**：改 `custom/jianghu/src/main/java/site/zefx/jianghu/ToolForge.java` 顶部的静态定义（`mat(...)` 七种材料：耐久/挖掘/攻击/采集等级/三倍率/特性；`part(...)` 六种部件和消耗；`tool(...)` 四种工具的倍率与攻击速度），改完推送、等 Actions 编译，重启 1 次。现有工具物品把数值写进数据组件，改数值只影响之后新做的工具。
- **改图标/加材料或部件外观**：图标全部在 `scripts/tinkers_looks.py` 里自绘（7 材料色板、部件图案和工具三层贴图），改完重跑 `python3 scripts/gen_item_looks.py <暮色森林 1.21.x 仓库> <26.3 client.jar>` 重新生成 `custom/jianghu/src/main/resources/pack/`（脚本会顺带生成 `files.txt` 与 `credits.txt` 的匠造台署名），不要手改 `pack/` 里的 JSON/PNG。新增材料/部件/工具 id 时还要同步改 `scripts/tinkers_looks.py` 和 `ToolForge.java` 的 id 与 `MoonItems.look` 名称（`tinkers_part_<part>_<mat>`、`tinkers_tool_<tool>_<head>_<handle>`）。
- **测试**：`tests/scenarios/39-tinkers.mjs` 覆盖材料和部件制作、缺材料提示、组装流程（取消/重新选/缺部件）、四类工具数值与 lore、主菜单入口和 `/zao`；`10-resource-pack.mjs` 检查 42 个部件图标、7 把示例镐、7 把斧、原有剑和新剑、三层贴图、`files.txt`/`credits.txt`；full 的 `12-client-screens.mjs` 新增 `c049-tinkers-items` 背包截图和 `c05b/c05c/c05d` 三个匠造台界面截图。

## 10.10 村公所

- 规则、数值表、界面和数据格式见 docs/02 第 28 节。
- **改收购表 / 收集包 / 每日池 / 每日上限 / 好感回礼**：改 `custom/jianghu/src/main/java/site/zefx/jianghu/VillageHall.java` 顶部常量（`SELL_DAILY_CAP`、`HEART_MAX`、`HEART10_COINS`）和 `BUNDLES`、`SELL_TABLE`、`HELP_POOL`；新增材料要在 `VillageGui.label(Material)` 补中文名，保证界面不出现英文物品名。改完本地编译、跑测试、推送、重启服务器 1 次。
- **玩家数据**：`plugins/MiniWorld/villagehall.yml`（原子写）。要清某个人的进度就停服删掉对应 UUID 段，或在测试服用 `/uitest stardew reset <玩家>`。
- **测试**：`tests/scenarios/40-stardew.mjs` 覆盖入口、收集包、出货箱（含 Shift 和每日上限）、每日求助与 10 心回礼；改动菜单或主菜单时一起跑 `18-dialog-menus.mjs`。命令：`sh scripts/test/run.sh quick 40-stardew 18-dialog-menus`。

---

## 11. 重启、换种子、删世界

- **重启**：用户在面板点「重启」。改了插件/配置后提醒用户；新插件第一次装上后，`patches.txt` 的修补要第二次重启才生效；新世界第一次开服时 `properties.txt` 也要第二次才生效。
- **改了 `start.sh`**：面板里保存的是启动脚本的一份拷贝，不会自动更新；要让用户重新打开 `start.sh` 复制全部内容粘贴到面板的「启动脚本」里保存，再重启/启动才生效（2026-12-21 的下载总超时改动就属于这类）。`deploy.sh` 和仓库其他文件每次开服会自动拉最新，不用重贴。
- **换种子**：改 `properties.txt` 的 `level-seed`（只对新生成的世界有效）→ 推送 → 用户删世界 → 重启。
- **删世界（删档）**：让用户在面板文件管理里删：
  - `world/`（主世界；**暮色世界也在里面**：`world/dimensions/minecraft/world_twilight`，删 `world/` 就一起删了；只想重置暮色世界就只删这个子目录）
  - `world_nether/`、`world_the_end/`
  - `parkour/`（跑酷世界；只重置跑酷就删它，见第 10.8 节；`parkour-placed.yml` 里的原点记录不删会保留）
  - `plugins/MiniWorld/twilight-portals.yml`（门的坐标，旧世界的门没了必须删）
  - 建议一起删（旧世界的数据，未实测）：`plugins/GriefPreventionData/ClaimData/`（领地）、`plugins/CoreProtect/database.db`（方块记录）、`plugins/AxGraves/` 里的墓碑数据、Essentials `userdata/` 里的家坐标。
  - `plugins/MiniWorld/twilight-state.yml`（全服解锁记录）：想重新锁上暮色世界就删，不删则保持已解锁。
  - **不要删** `plugins/MiniWorld/config.yml`（里面有服务器密钥）。如果连它也删了：开服后插件生成新密钥会被网页拒绝 → 网页管理页点「重置服务器密钥」→ 插件一分钟内自动重新注册。
  - 网页上的等级、金币不受影响；进服后插件自动补回 LuckPerms 等级分组和升级送的领地格（`claim_synced` 标记在玩家数据里，删了 `world/playerdata` 才会重新补）。
  - 数据包 `zhuanzhu-menu` 每次开服由 `server/world/datapacks/` 复制进去，删世界后会自动回来。

---

## 12. 本地测试服（Paper 26.3）+ 离线机器人

> **现在有一键自动测试了**：`sh scripts/test/run.sh`（quick）/ `sh scripts/test/run.sh full`（加真客户端截图），`sh scripts/test/run.sh serve` 只搭环境。原理、写剧本、读报告见 [docs/10](10-testing.md)。下面是手动搭测试服的老办法，留作参考。

沙箱（Hark 环境）是 **aarch64**，要下 aarch64 的 JDK；`/tmp` 可能被清空，放到工作区目录更稳。

```sh
uname -m                                  # aarch64 或 x86_64
mkdir -p ~/mc-test && cd ~/mc-test
# JDK 25（Temurin，按架构选 aarch64 / x64）
curl -L -o jdk.tgz "https://api.adoptium.net/v3/binary/latest/25/ga/linux/aarch64/jdk/hotspot/normal/eclipse"
mkdir jdk && tar -xzf jdk.tgz -C jdk --strip-components=1
export JAVA_HOME=$PWD/jdk PATH=$PWD/jdk/bin:$PATH
# Gradle 9.2.1（和 Actions 一致）
curl -L -o gradle.zip https://services.gradle.org/distributions/gradle-9.2.1-bin.zip
unzip -q gradle.zip && export PATH=$PWD/gradle-9.2.1/bin:$PATH
# 编译插件（第一次要联网下 paper-api，可能超过 2 分钟）
cd /path/to/mws/custom/jianghu && gradle --no-daemon build -x test   # 产物 build/libs/jianghu.jar
# 只想快速查编译错误：gradle -q compileJava
```

起测试服，最省事是直接用 `deploy.sh`（会按 lock 下 Paper 和全部插件）：

```sh
mkdir -p ~/mc-test/srv && cd ~/mc-test/srv
SERVER_MEMORY=4096 JAVA=$JAVA_HOME/bin/java sh /path/to/mws/deploy.sh /path/to/mws
```

- 它最后会 `exec java ... paper.jar`。要用自己刚编的插件：先跑一遍让它装好，停服，把 `build/libs/jianghu.jar` 覆盖到 `plugins/jianghu.jar` 再直接 `java -jar paper.jar --nogui`（不要再跑 deploy.sh，否则 sha 不同会被换回 lock 里的版本）；或者在 `server.conf` 设 `AUTO_UPDATE=0`。
- 测试服**不要连生产网页**：先把 `plugins/MiniWorld/config.yml` 的 `api` 改成测试 Worker 地址（第 8 节），否则会用一个新密钥去注册生产网页（会被拒，也可能污染数据）。
- 测试时可以把 `server.properties` 的 `white-list` 改成 false，或把机器人名字加进白名单。
- **测试服必须离线模式**（机器人是离线账号）：自动测试的 `tests/harness/server.mjs` 会把测试部署副本的 `properties.txt` 改成 `online-mode=false`，仓库里的 `properties.txt` 保持正式服的 `online-mode=true`；手动搭测试服时记得把 `server.properties` 的 `online-mode` 设为 `false`，否则离线机器人进不来。
- 机器人：之前用 Node 的 mineflayer 一类离线机器人进服测试（协议跟不上 26.3 时，测试服额外装 ViaVersion + ViaBackwards 让旧协议机器人能进；**只装在测试服，别写进 plugins.txt**；具体版本未核实）。机器人能测：进服、命令、权限、事件、掉落、首领生成、OP/模式切换；测不了：原生 Dialog 画面和物理点击（画面由 full 12 号剧本真客户端截图测）、资源包显示、模型朝向、手感。
- 测完把要汇报的「已测 / 未测」分清楚。

> 用户的面板和本地测试服不一样：面板是 x86（未核实）、国内网络（GitHub/Modrinth 可能连不上，靠加速和 plugins-mirror）、root 用户。

---

## 13. 给用户的汇报模板

```
改了什么（一两句，通俗）
怎么用（菜单哪里点 / 几级解锁）
要不要重启：要，重启 1 次（新插件要 2 次）
已测：编译通过；本地测试服 xxx
没测（需要你进游戏试）：xxx
```
