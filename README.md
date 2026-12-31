# DeathSound 死亡音效插件

基于 Paper 26.3 的服务端插件：当玩家死亡时自动播放一段自定义音乐或音效，死者本人与死亡点半径内的其他玩家都能听到。

## 玩法与特性

- **全员触发与概率随机**：监听全部玩家死亡（`PlayerDeathEvent`），支持配置 `chance` 触发概率（默认 `1.0`，自动钳制在 `0.0 ~ 1.0`）与 `pool` 加权随机曲池（默认单首 `deathsound:death.default` 权重 `1`；池空或全无效时回退 `default-sound`）。
- **死者固定坐标双声道 + 周围实体衰减**：
  - **死者本人**：死亡时在固定死亡点坐标播放（Bukkit `Location` 重载，发送 `ClientboundSoundPacket`，不绑定死者实体），使用派生的双声道音效键（`选中音效键 + victim-sound-suffix`，默认 `".victim"`，如 `deathsound:death.default.victim`）。双声道立体声在客户端不做距离衰减，不随死亡实体消失而中断，死亡界面与复活传送后均可持续播完；无资源包兜底音效同样在固定坐标播放。
  - **周围玩家**：同世界死亡点半径内（默认 `32` 格）的其他玩家保持在听众自身活实体播放单声道原音效键，并按距离线性衰减至边缘最小音量（默认 `0.05`，可配置关闭衰减或调为 `0`）。
- **冷却防刷（不与概率叠加误伤）**：同一玩家死亡触发默认 `10` 秒冷却，冷却内再次死亡不重复播放；顺序上先匹配规则 / 掷概率决定是否播放，仅决定播放时才占用冷却（概率未命中不消耗冷却）。
- **复活停播可配置**：默认 `stop-on-respawn: false`（播完为止）；设为 `true` 后玩家复活时会停止实际播放的音效键（含死者的 `.victim` 键或原版兜底音效）。
- **资源包状态识别与原版兜底**：
  - 默认播放自定义音效键 `deathsound:death.default`（周围玩家单声道）与 `deathsound:death.default.victim`（死者与 `/ds test` 双声道），均由配套资源包提供。
  - 通过 `PlayerResourcePackStatusEvent` 记录每位玩家是否成功加载资源包（`SUCCESSFULLY_LOADED`）。
  - 未接受、拒绝、下载失败、加载失败或服务器暂未下发资源包的玩家（含死者本人），自动播放原版兜底音效（默认 `BLOCK_BELL_USE`；留空 `""` 则不兜底）。
- **资源包自动下发**：支持在 `config.yml` 配置资源包 `url`、`sha1`、`required` 与提示文案，玩家进服时自动下发；`url` 留空时不下发（默认留空、仅播兜底）。
- **死因规则优先**：支持在 `config.yml` 的 `rules` 列表中按 `cause`（`DamageCause`）、`killer-type`（`EntityType`）与 `priority` 匹配专属音效；**命中规则时跳过 `chance` 概率与 `pool` 随机，直接播放规则音效**（死者自动追加 `victim-sound-suffix`）。默认不启用任何规则，仅提供注释示例。
- **完整死亡模拟与强制跳舞测试（`/ds test`）**：
  - `/ds test [玩家]` 模拟一次完整死亡播音：目标玩家以死者方式在当前位置固定坐标播放 `default-sound` 的双声道 `victim` 键，周围 `radius` 格内同世界玩家以旁观者方式在自身实体播放单声道原键并按距离线性衰减；不占冷却、不掷概率，并向执行者反馈实际听众人数。
  - 附加 `dance` 参数（`/ds test [玩家] dance` 或 `/ds test dance`）在播音同时强制 `dance.radius`（默认 `32` 格）内所有玩家（含目标）及所有活体生物（含敌对、村民、动物、飞行/水生）暂停跳舞 `dance.duration-seconds`（默认 `14.0` 秒）：生物关闭 AI 并清空目标，玩家与生物锚定原地上下弹跳 + 旋转 + 点头，玩家额外蹲起切换，期间开启无敌保护（`dance.invulnerable: true`）。
  - **安全保障**：自动排除已死亡/无效实体、盔甲架、末影龙、有乘客或在载具中的实体、带 `NPC` 元数据的实体；重叠触发仅延长时长而不覆盖原始状态；结束、玩家离线、区块实体卸载、实体死亡或插件停用时均完整恢复 AI / 重力 / 无敌 / 蹲起 / 原始位置朝向。真实死亡暂不自动跳舞，仅通过 `test dance` 触发测试。

## 命令与权限

| 命令 | 说明 | 权限 | 默认 |
| --- | --- | --- | --- |
| `/ds reload` | 重新加载 `config.yml` | `deathsound.admin` | OP |
| `/ds test [玩家] [dance]` | 模拟目标玩家完整死亡播音（目标固定坐标双声道 `victim` 键 + 周围 `radius` 玩家单声道衰减，反馈听众数；不占冷却、不掷概率）；附带 `dance` 同时触发范围内强制跳舞 | `deathsound.admin` | OP |
| `/ds test dance` | 以命令执行者本人为目标模拟完整死亡播音并触发范围内强制跳舞（仅玩家可用，控制台需指定玩家名） | `deathsound.admin` | OP |

命令别名：`/deathsound`。Tab 补全支持 `reload`、`test`、`dance` 与在线玩家名。

## 配置说明（`config.yml`）

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `enabled` | `true` | 插件总开关（关闭后不响应死亡事件，仍可用 `/ds test` 试播） |
| `default-sound` | `"deathsound:death.default"` | 默认自定义音效键（`pool` 为空或全无效时回退到此音效，`/ds test` 试播其派生 `victim` 键） |
| `victim-sound-suffix` | `".victim"` | 死者与 `/ds test` 播放的双声道音效键后缀（追加在选中音效键之后，如 `deathsound:death.default.victim`；留空 `""` 不追加） |
| `chance` | `1.0` | 未命中死因规则时的触发概率，自动钳制在 `0.0` ~ `1.0`（`roll >= chance` 不播，且不消耗冷却） |
| `pool` | `[{sound: "deathsound:death.default", weight: 1}]` | 加权随机曲池，命中 `chance` 后按 `weight` 随机选曲；`weight <= 0` 或 `sound` 为空的条目会被忽略并警告，为空/全无效回退 `default-sound` |
| `fallback-sound` | `"BLOCK_BELL_USE"` | 无资源包时的原版兜底音效（支持枚举名如 `BLOCK_BELL_USE` 或命名空间键如 `minecraft:block.bell.use`，留空 `""` 不兜底） |
| `sound-category` | `"MASTER"` | 声道类别（`MASTER` / `PLAYERS` / `RECORDS` / `MUSIC` 等） |
| `radius` | `32.0` | 听众半径（格，同世界；`0` 表示仅死者本人可听） |
| `volume` | `1.0` | 基础音量（0 格处音量） |
| `pitch` | `1.0` | 音调（`0.5` ~ `2.0`） |
| `attenuation.enabled` | `true` | 是否开启周围玩家的距离线性衰减 |
| `attenuation.min-volume` | `0.05` | 半径边缘的最小音量（线性衰减下限） |
| `cooldown-seconds` | `10.0` | 同一玩家触发冷却（秒，`0` 为关闭；仅决定播放时才占用冷却，概率未命中不消耗冷却） |
| `stop-on-respawn` | `false` | 玩家复活时是否停止播放（`false` 播完为止，`true` 复活即停播实际播放的音效键，如死者 `.victim` 键） |
| `dance.duration-seconds` | `14.0` | `/ds test ... dance` 强制跳舞持续时长（秒，约匹配默认音效 `13.68` 秒；`0` 表示不触发） |
| `dance.radius` | `32` | `/ds test ... dance` 强制跳舞生效半径（格，同世界球形距离；`0` 仅目标本人） |
| `dance.invulnerable` | `true` | 跳舞期间是否赋予无敌保护（防冻结被打死；结束或停用时恢复原无敌状态） |
| `resource-pack.url` | `""` | 配套资源包直链 URL（为空不下发） |
| `resource-pack.sha1` | `""` | 资源包 zip 的 40 位十六进制 SHA-1（可选，推荐填写） |
| `resource-pack.required` | `false` | 是否强制要求接受资源包（NeoL 正式下发时设为 `true`） |
| `resource-pack.prompt` | 中文提示语 | 客户端资源包确认弹窗提示文字 |
| `rules` | `[]` | 死因规则列表，每项支持 `cause`、`killer-type`、`sound`、`priority`；命中规则时跳过 `chance` 与 `pool` |

### 随机曲池与概率配置示例

```yaml
chance: 0.5
pool:
  - sound: "deathsound:death.default"
    weight: 5
  - sound: "deathsound:death.rare"
    weight: 1
```

未命中 `rules` 时，有 `50%` 概率触发播放；命中概率后按 `5:1` 权重在曲池中随机选取一首播放。若某次死亡未命中概率，则不播放且**不消耗**冷却。

### 死因规则配置示例

```yaml
rules:
  - cause: FALL
    sound: "deathsound:death.fall"
    priority: 10
  - cause: ENTITY_ATTACK
    killer-type: PLAYER
    sound: "deathsound:death.pvp"
    priority: 20
  - killer-type: CREEPER
    sound: "deathsound:death.creeper"
    priority: 15
```

匹配顺序：`priority` 越大越优先 → 条件更具体（同时限定 `cause` 与 `killer-type` > 单条件 > 通配） → 列表靠前；命中规则时直接播放规则音效（跳过 `chance` 与 `pool`），均不命中则进入 `chance` 概率与 `pool` 随机流程（`pool` 无有效项时回退 `default-sound`）。

## 资源包说明（`resourcepack/`）

`resourcepack/` 目录为配套资源包结构（**`.ogg` 音频文件已加入 `.gitignore`，不入公开仓库，部署打包前请本地补齐**）：

```text
resourcepack/
├── pack.mcmeta
└── assets/
    └── deathsound/
        ├── sounds.json
        └── sounds/
            └── death/
                ├── default.ogg         <-- 单声道 OGG Vorbis（周围玩家，受距离衰减）
                └── default_victim.ogg  <-- 双声道/双单声道 OGG Vorbis（死者与 /ds test，固定坐标播放不衰减）
```

- **单声道音效键（周围玩家）**：`deathsound:death.default` → `resourcepack/assets/deathsound/sounds/death/default.ogg`（单声道 44.1kHz）。
- **双声道音效键（死者与 `/ds test`）**：`deathsound:death.default.victim` → `resourcepack/assets/deathsound/sounds/death/default_victim.ogg`（双声道/双单声道 44.1kHz，客户端对立体声不做距离衰减）。
- **`sounds.json` 示例**（已内置于 `resourcepack/assets/deathsound/sounds.json`）：

```json
{
  "death.default": {
    "subtitle": "subtitle.deathsound.death.default",
    "sounds": [
      {
        "name": "deathsound:death/default",
        "stream": true
      }
    ]
  },
  "death.default.victim": {
    "subtitle": "subtitle.deathsound.death.default",
    "sounds": [
      {
        "name": "deathsound:death/default_victim",
        "stream": true
      }
    ]
  }
}
```

> 注：`pack.mcmeta` 当前按 Minecraft Java 26.3 资源包格式填写为 `pack_format: 97`、`min_format: [97, 0]`、`max_format: [97, 1]`；若实际客户端小版本格式号有变动，请按目标客户端提示调整 `max_format`。

### 打包与下发步骤（补齐 `.ogg` 后）

1. 将单声道音频放入 `resourcepack/assets/deathsound/sounds/death/default.ogg`，将双声道（双单声道）音频放入 `resourcepack/assets/deathsound/sounds/death/default_victim.ogg`。
2. 在 `resourcepack/` 目录内打包（确保 `pack.mcmeta` 在 zip 根目录）：
   ```bash
   cd resourcepack && zip -r ../DeathSound-ResourcePack.zip pack.mcmeta assets
   ```
3. 计算 SHA-1：
   ```bash
   sha1sum DeathSound-ResourcePack.zip
   ```
4. 将直链 URL 与 40 位 SHA-1 填入服务器 `plugins/DeathSound/config.yml` 的 `resource-pack` 项（需要强制时将 `required` 设为 `true`），执行 `/ds reload`。

## 构建与测试

需要 Java 25（Paper 26.3 要求）与仓库自带的 Gradle Wrapper：

```bash
JAVA_HOME=~/workspace/tools/jdk-25.0.5.1+2 ./gradlew check jar
```

- `check` 会运行 `runDeathSoundLogicTests`（使用 `-ea` 执行距离衰减、冷却、死因规则匹配、概率与加权曲池选择、播放模式路由与死者音效键派生、跳舞弹跳/旋转/点头/重叠延长/安全排除、`/ds test` 命令参数与 Tab 补全、配置解析及资源包状态追踪单元测试）。
- 构建产物位于 `build/libs/DeathSound-1.3.0.jar`，复制到 Paper 26.3 服务器的 `plugins/` 目录即可。
- 若容器或双栈网络环境下 Gradle 守护进程回环连接失败，可附带 `GRADLE_OPTS="-Djava.net.preferIPv4Stack=true"` 或 `--no-daemon` 重试；若守护进程仍异常，也可直接使用 JDK 25 `javac` 挂载本地缓存的 `paper-api-26.3*.jar` 编译源码兜底。

## 更新说明

### 1.3.0
- **`/ds test` 模拟完整死亡**：改为与真实死亡一致的全员广播逻辑——目标玩家作为死者在其当前位置固定坐标播放 `default-sound` 的双声道 `victim` 键，周围 `radius` 格内同世界玩家作为旁观者在自身实体播放单声道原键并按距离线性衰减；不消耗冷却、不掷概率，并向执行者反馈总听众数与周围听众数。
- **新增 `dance` 强制跳舞测试**：
  - 命令扩展为 `/ds test [玩家] [dance]` 与 `/ds test dance`，Tab 补全支持 `dance` 与在线玩家名。
  - 触发后在 `dance.radius`（默认 `32` 格）内捕获所有玩家（含目标）与所有活体生物（含敌对、村民、动物、飞行/水生），持续 `dance.duration-seconds`（默认 `14.0` 秒）：生物关 AI 并清目标，玩家与生物锚定原地上下弹跳 + 旋转 + 点头，玩家额外蹲起切换，期间开启无敌（`dance.invulnerable: true`）。
  - 安全排除已死亡/无效实体、盔甲架、末影龙、载具/乘客实体与带 `NPC` 元数据的实体；重叠触发仅延长时长而不覆盖原始状态；结束、玩家离线、区块实体卸载、实体死亡及插件停用时完整恢复 AI / 重力 / 无敌 / 蹲起 / 原始位置朝向。
  - 真实死亡暂不自动跳舞，仅通过 `test dance` 触发测试。
- **配置与单元测试同步**：`config.yml` 新增 `dance.duration-seconds`、`dance.radius`、`dance.invulnerable` 及中文注释；新增纯逻辑类 `DanceMotion`、`DanceEligibility`、`TestCommandArgs` 并在 `DeathSoundLogicTest` 补充完整单元测试。

### 1.2.0
- **根因修正**：`Adventure Sound.Emitter.self()` 在 Paper 底层会转换为 `ClientboundSoundEntityPacket`，声音仍绑定在死者实体上；死亡动画约 20 tick 后尸体实体移除，导致客户端立即中断死者声音，而周围玩家绑定在各自存活实体上故可正常播完。
- **死者固定坐标 + 双声道播放**：
  - 死者死亡时改为在固定死亡点坐标播放（Bukkit `Location` 重载，发送 `ClientboundSoundPacket`，不绑定实体），使用派生的双声道音效键：`选中音效键 + victim-sound-suffix`（默认 `".victim"`，如 `deathsound:death.default.victim`）。双声道立体声在客户端不做距离衰减，死亡界面与复活传送后可持续播放完整音轨；无资源包时的原版兜底音效同样在固定死亡点坐标播放。
  - 周围玩家保持原有行为：单声道原音效键、自身实体播放、插件线性距离衰减。
  - `/ds test [玩家]` 同步改为模拟死者：在目标玩家当前位置固定坐标播放 `victim` 键（无资源包时固定坐标播兜底音效）。
- **移除复活重播逻辑**：删除 `VictimReplayTracker` 及 `victim-replay-on-respawn`、`victim-replay-delay-ticks`、`victim-sound-duration-seconds` 配置与对应测试；保留 `stop-on-respawn`，开启时停播实际播放的 `victim` 键（或原版兜底）。
- **资源包更新**：`resourcepack/assets/deathsound/sounds.json` 新增 `death.default.victim`（`stream: true`，对应双声道 `death/default_victim.ogg`），保留原单声道 `death.default`；`.ogg` 音频文件通过 `.gitignore` 排除出公开仓库。
- **配置与测试同步**：新增 `victim-sound-suffix` 配置项，单元测试覆盖 `victim` 键派生、`PlaybackMode` 路由及配置解析。

### 1.1.2
- 临时通过复活延迟重播绕过死者停音问题（已于 1.2.0 根治并移除）。

### 1.1.1
- 曾将死者与 `/ds test` 改为 `Sound.Emitter.self()`，后查明其底层仍走实体声音包（已于 1.2.0 改为固定坐标 + 双声道根治）。
