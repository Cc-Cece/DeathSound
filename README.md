# DeathSound 死亡音效插件

基于 Paper 26.3 的服务端插件：当玩家死亡时自动播放一段自定义音乐或音效，死者本人与死亡点半径内的其他玩家都能听到。

## 玩法与特性

- **全员触发与概率随机**：监听全部玩家死亡（`PlayerDeathEvent`），支持配置 `chance` 触发概率（默认 `1.0`，自动钳制在 `0.0 ~ 1.0`）与 `pool` 加权随机曲池（默认单首 `deathsound:death.default` 权重 `1`；池空或全无效时回退 `default-sound`）。
- **范围与线性衰减**：听众为「死者本人 + 同世界死亡点半径内（默认 `32` 格）玩家」；死者本人采用 Adventure 非定位播放（`Sound.Emitter.self()`），周围玩家在听众自身实体播放并按距离线性衰减至边缘最小音量（默认 `0.05`，可配置关闭衰减或调为 `0`）。
- **冷却防刷（不与概率叠加误伤）**：同一玩家死亡触发默认 `10` 秒冷却，冷却内再次死亡不重复播放；顺序上先匹配规则 / 掷概率决定是否播放，仅决定播放时才占用冷却（概率未命中不消耗冷却）。
- **复活停播与复活重播**：默认 `stop-on-respawn: false` 且 `victim-replay-on-respawn: true`。由于 Minecraft 客户端点击复活会中断播放中的音效，若死者快速复活（距死亡未超过 `victim-sound-duration-seconds`，默认 `14.0` 秒），插件会在复活延迟 `victim-replay-delay-ticks`（默认 `5` tick）后对在线死者非定位重播同一音效完整版；若死者在死亡界面停留超过该时长则已听完、不再重播。开启 `stop-on-respawn: true` 时优先停播且不重播。
- **资源包状态识别与原版兜底**：
  - 默认播放自定义音效键 `deathsound:death.default`（由配套资源包提供）。
  - 通过 `PlayerResourcePackStatusEvent` 记录每位玩家是否成功加载资源包（`SUCCESSFULLY_LOADED`）。
  - 未接受、拒绝、下载失败、加载失败或服务器暂未下发资源包的玩家（含死者本人），自动播放原版兜底音效（默认 `BLOCK_BELL_USE`；留空 `""` 则不兜底）。
- **资源包自动下发**：支持在 `config.yml` 配置资源包 `url`、`sha1`、`required` 与提示文案，玩家进服时自动下发；`url` 留空时不下发（默认留空、仅播兜底）。
- **死因规则优先**：支持在 `config.yml` 的 `rules` 列表中按 `cause`（`DamageCause`）、`killer-type`（`EntityType`）与 `priority` 匹配专属音效；**命中规则时跳过 `chance` 概率与 `pool` 随机，直接播放规则音效**。默认不启用任何规则，仅提供注释示例。

## 命令与权限

| 命令 | 说明 | 权限 | 默认 |
| --- | --- | --- | --- |
| `/ds reload` | 重新加载 `config.yml` | `deathsound.admin` | OP |
| `/ds test [玩家]` | 给自己或指定在线玩家试播默认音效（无资源包时播兜底音效） | `deathsound.admin` | OP |

命令别名：`/deathsound`。

## 配置说明（`config.yml`）

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `enabled` | `true` | 插件总开关（关闭后不响应死亡事件，仍可用 `/ds test` 试播） |
| `default-sound` | `"deathsound:death.default"` | 默认自定义音效键（`pool` 为空或全无效时回退到此音效，`/ds test` 试播此音效） |
| `chance` | `1.0` | 未命中死因规则时的触发概率，自动钳制在 `0.0` ~ `1.0`（`roll >= chance` 不播，且不消耗冷却） |
| `pool` | `[{sound: "deathsound:death.default", weight: 1}]` | 加权随机曲池，命中 `chance` 后按 `weight` 随机选曲；`weight <= 0` 或 `sound` 为空的条目会被忽略并警告，为空/全无效回退 `default-sound` |
| `fallback-sound` | `"BLOCK_BELL_USE"` | 无资源包时的原版兜底音效（支持枚举名如 `BLOCK_BELL_USE` 或命名空间键如 `minecraft:block.bell.use`，留空 `""` 不兜底） |
| `sound-category` | `"MASTER"` | 声道类别（`MASTER` / `PLAYERS` / `RECORDS` / `MUSIC` 等） |
| `radius` | `32.0` | 听众半径（格，同世界；`0` 表示仅死者本人可听） |
| `volume` | `1.0` | 基础音量（0 格处音量） |
| `pitch` | `1.0` | 音调（`0.5` ~ `2.0`） |
| `attenuation.enabled` | `true` | 是否开启距离线性衰减 |
| `attenuation.min-volume` | `0.05` | 半径边缘的最小音量（线性衰减下限） |
| `cooldown-seconds` | `10.0` | 同一玩家触发冷却（秒，`0` 为关闭；仅决定播放时才占用冷却，概率未命中不消耗冷却） |
| `stop-on-respawn` | `false` | 玩家复活时是否停止播放（`false` 播完为止，`true` 复活停播且优先于复活重播） |
| `victim-replay-on-respawn` | `true` | 死者复活后是否重播完整死亡音效（仅 `stop-on-respawn: false` 时生效，避免客户端点复活切音） |
| `victim-replay-delay-ticks` | `5` | 死者复活后延迟多少 tick 再判断是否重播（默认 `5` tick） |
| `victim-sound-duration-seconds` | `14.0` | 死亡音效参考时长（秒，约匹配默认音效 `13.68` 秒；距死亡超过此时长复活则视为已听完，不再重播） |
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

`resourcepack/` 目录为配套资源包占位结构（**第一版暂不含 `.ogg` 音频文件，后续补齐音频后打包分发**）：

```text
resourcepack/
├── pack.mcmeta
└── assets/
    └── deathsound/
        ├── sounds.json
        └── sounds/
            └── death/
                └── default.ogg   <-- 待后补的 OGG Vorbis 音频文件
```

- **音效键**：`deathsound:death.default`
- **音频路径**：将转换好的 `.ogg`（Ogg Vorbis，推荐单声道/立体声 44.1kHz）放置为 `resourcepack/assets/deathsound/sounds/death/default.ogg`。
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
  }
}
```

> 注：`pack.mcmeta` 当前按 Minecraft Java 26.3 资源包格式填写为 `pack_format: 97`、`min_format: [97, 0]`、`max_format: [97, 1]`；若实际客户端小版本格式号有变动，请按目标客户端提示调整 `max_format`。

### 打包与下发步骤（补齐 `.ogg` 后）

1. 将音频文件放入 `resourcepack/assets/deathsound/sounds/death/default.ogg`。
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

- `check` 会运行 `runDeathSoundLogicTests`（使用 `-ea` 执行距离衰减、冷却、死因规则匹配、概率与加权曲池选择、播放模式判定与音效键解析、复活重播判定、配置解析及资源包状态追踪单元测试）。
- 构建产物位于 `build/libs/DeathSound-1.1.2.jar`，复制到 Paper 26.3 服务器的 `plugins/` 目录即可。
- 若容器或双栈网络环境下 Gradle 守护进程回环连接失败，可附带 `GRADLE_OPTS="-Djava.net.preferIPv4Stack=true"` 或 `--no-daemon` 重试；若守护进程仍异常，也可直接使用 JDK 25 `javac` 挂载本地缓存的 `paper-api-26.3*.jar` 编译源码兜底。

## 更新说明

### 1.1.2
- **问题原因**：1.1.1 实测在 `stop-on-respawn: false` 时死者仍只听到约 1 秒即中断；原因是 Minecraft 客户端在玩家点击复活时会主动停掉正在播放的声音（即使采用 Adventure 非定位 `Sound.Emitter.self()` 亦然），而旁观者未经历复活过程故能听完。
- **复活延迟重播修复**：
  - 死亡时照常给死者非定位播放（死亡界面即可听到），并记录待重播信息（音效键、音量、死亡时间戳）。
  - `PlayerRespawnEvent` 触发后：若 `stop-on-respawn: true`，沿用原逻辑立即停播并清除待重播；否则若 `victim-replay-on-respawn: true`（默认），延迟 `victim-replay-delay-ticks`（默认 `5` tick）检查玩家仍在线且未再次死亡，且距死亡时间未超过 `victim-sound-duration-seconds`（默认 `14.0` 秒，约匹配默认音效 `13.68` 秒）时，对死者非定位重播同一音效完整版；若已超过时长则说明在死亡界面已听完，不重播防重复。
  - 玩家退出服务器时自动清理待重播记录。
- **新增配置与测试**：新增 `victim-replay-on-respawn`、`victim-replay-delay-ticks`、`victim-sound-duration-seconds` 三个配置项；抽离 `VictimReplayTracker` 纯逻辑并在单元测试覆盖快速复活重播、慢复活不重播、`stop-on-respawn` 优先、开关关闭不重播与配置解析。

### 1.1.1
- **问题原因**：此前对所有听众统一使用 `listener.playSound(listener, ...)` 实体绑定播放，死者实体在死亡/复活后被客户端移除或重建，导致死者本人仅听到约 1 秒即被停掉，而死亡点旁的旁观者可以听完。
- **死者与 `/ds test` 改为非定位播放**：死者本人与 `/ds test` 试播改为 Adventure API 非定位播放（`Sound.Emitter.self()`），自定义音效键经 `Key` 解析（格式异常时记警告并安全跳过，不抛出事件异常），原版兜底音效同步走非定位播放，确保完整播完且不受复活传送或实体重建影响。
- **周围玩家保持定位衰减**：死亡点半径内的其他玩家保持原有实体绑定播放与 `AttenuationCalculator` 线性距离衰减，不改为死亡点坐标播放（避免客户端默认 16 格衰减距离导致 17~32 格听不到以及双重衰减）。
- **复活停播兼容**：`activeSounds` 记录与 `stop-on-respawn: true` 触发的 `stopSound(key/category)` 逻辑保持不变，开启后仍可正常停止死者的非定位音效。
