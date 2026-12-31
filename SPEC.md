# DeathSound 规格（用户 2026-12-31 定版）

玩家死亡时自动播放一段音乐/音效，死者及周围玩家都能听到。

## 行为（第一版）
- 监听全部玩家死亡（PlayerDeathEvent），播放默认音效。
- 听众：死者本人 + 死亡点半径内（默认 32 格，同世界）玩家；音量随距离衰减（线性，边缘接近 0 但可配置最小音量）。
- 同一玩家冷却默认 10 秒（冷却内再次死亡不播）。
- 复活停播可配置，默认不停播（播完为止）；开启后玩家复活时对该玩家 stopSound。
- 音效文件后补：第一版默认音效为自定义音效键 deathsound:death.default（资源包提供），无资源包时原版兜底音效（默认 BLOCK_BELL_USE，可配置，空=不兜底）。如何判断玩家有无资源包：用 PlayerResourcePackStatusEvent 记录状态；未接受/拒绝/失败的玩家播兜底。死者同理。
- 资源包下发：插件可配置资源包 URL + SHA1 + 是否强制（required），玩家进服（PlayerJoinEvent）时 setResourcePack 下发；URL 为空则不下发。NeoL 部署时强制开启（URL 待音效包就绪后填，第一版先不下发、只播兜底）。
- 死因规则预留：config.yml 中 rules 列表（cause 匹配 EntityDamageEvent.DamageCause 名、killer-type 可选、sound 音效键、priority），第一版实现匹配逻辑（特定规则 > 默认），默认配置只给注释示例、不启用任何规则。后续用户给规则直接填配置。
- 服务器指定：默认音效、半径、音量、衰减、冷却、复活停播、兜底、资源包、启用开关全部 config.yml 可配置，中文注释。命令 /ds reload（OP）、/ds test [玩家]（OP，给自己或指定玩家试播默认音效）。

## 工程
- Paper 26.3 API（paper-api 26.3.build.+），Java 25，Gradle，参考 ~/workspace/villager-greeting/build.gradle.kts（复制结构，改 group=dev.deathsound、version=1.0.0、测试任务名）。
- plugin.yml api-version '26.1'，中文描述，命令 ds，权限 deathsound.admin 默认 OP。
- 纯逻辑抽可测类：距离衰减音量计算、冷却判定、规则匹配（cause/killer/priority）。写单元测试 main 类挂 gradle check（参考 VillagerGreeting 的 JavaExec 测试任务，-ea 断言）。
- README 中文：玩法、配置表、资源包说明（音效键 deathsound:death.default，文件放 assets/deathsound/sounds/death/default.ogg，sounds.json 示例）、构建命令。
- resourcepack/ 目录：pack.mcmeta（26.3 对应 pack_format 查证后写，不确定注明）、assets/deathsound/sounds.json 定义 death.default（占位，ogg 文件后补，README 注明）。
- 不要提交任何密钥/令牌。构建 JAVA_HOME=~/workspace/tools/jdk-25.0.5.1+2 ./gradlew check jar 必须全绿；Gradle 守护进程若异常可用 JDK25 javac 直编 paper-api 兜底（参考 VillagerGreeting 构建说明），但先试 gradle。

## 追加（2026-12-31 概率随机）
- config 新增 chance（默认 1.0，钳制 0..1）：未命中死因规则时先掷概率，roll>=chance 不播。
- config 新增 pool 列表（sound+weight，默认单首 deathsound:death.default 权重1）：命中概率后按权重随机选歌；pool 为空/全无效回退 default-sound；weight<=0 或 sound 空条目忽略并警告。
- 死因规则命中时跳过概率与随机，直接播规则音效。
- 冷却顺序：先判冷却再掷概率？实现需明确：概率未命中不应消耗冷却（否则低概率+冷却叠加）。故先匹配规则/掷概率决定播不播，决定播才占冷却。
- 纯逻辑类可测：注入随机数（double roll / RandomGenerator），单元测试覆盖 chance 边界、权重分布选择、规则优先、pool 回退。
- 版本升 1.1.0，README/config 中文注释同步。

## 追加（1.1.1 死者非定位播放修复）
- 问题与原因：此前 `DeathSoundListener.playForListener` 对所有听众统一使用 `listener.playSound(listener, ...)` 实体绑定播放，死者实体在死亡/复活后声音被客户端中断（仅听约 1 秒），旁观者则能完整听完。
- 死者本人：改为 Adventure API 非定位播放（`Sound.sound(..., category, volume, pitch)` + `Sound.Emitter.self()`），完整播完且不受复活传送/实体重建影响；自定义音效键由 `net.kyori.adventure.key.Key` 解析，解析失败时捕获异常、记录警告并返回 `SILENT_NO_SOUND`（不向事件抛异常）；原版兜底 `Sound` 直接作为 Adventure `Sound.Type` 同方式非定位播放。
- 周围玩家：保持原有行为，按与死亡点距离通过 `AttenuationCalculator` 计算线性衰减音量并在听众自身实体播放（不改为死亡点坐标播放，避免客户端默认 16 格 `attenuation_distance` 导致 17~32 格听不到且双重衰减）。
- `/ds test` 试播：同步改为非定位 `Sound.Emitter.self()` 播放，模拟死者完整播放效果。
- `stop-on-respawn`：`activeSounds` 记录与复活时 `stopSound(key/category)` 逻辑保持不变，开启复活停播时仍可停掉死者的非定位声音。
- 纯逻辑测试与版本：抽离 `PlaybackMode` 纯逻辑判定（死者=非定位、周围=定位衰减、test=非定位）与自定义音效键解析并在 `DeathSoundLogicTest` 补充断言覆盖；版本升至 `1.1.1`，同步更新 README 与 config.yml 注释。

## 追加（1.1.2 复活重播修复）
- 实测：1.1.1 已加载（15:33 plugman reload，日志 v1.1.1），stop-on-respawn=false，死者仍只听约1秒。原因：Minecraft 客户端点复活时停掉正在播放的声音，非定位 Emitter.self 也一样；旁观者不复活故能听完。
- 修法：死亡时照常给死者非定位播放（死亡界面能听）；记录死者待重播信息（音效键、音量、死亡时间）。PlayerRespawnEvent 后延迟 victim-replay-delay-ticks（默认5 tick）判断：stop-on-respawn=true 时按原逻辑停播不重播；否则若 victim-replay-on-respawn=true（默认）且距死亡未超过 victim-sound-duration-seconds（默认14秒，约默认音效13.68秒），对死者非定位重播同一音效完整版；超过时长说明死亡界面已听完，不重播防重复。玩家退出清理待重播。重播时玩家须在线。
- 配置新增 victim-replay-on-respawn / victim-replay-delay-ticks / victim-sound-duration-seconds，中文注释，config 解析与纯逻辑判定（是否重播）可测，单元测试覆盖：快速复活重播、慢复活不重播、stop-on-respawn 优先、开关关闭不重播。
- 版本升 1.1.2，README 同步。

## 追加（1.2.0 死者固定坐标+双声道，删复活重播）
- 根因修正：Adventure Sound.Emitter.self() 在 Paper 转为 ClientboundSoundEntityPacket，仍绑死者实体；死亡动画约20 tick后尸体消失，声音被停。周围人绑自身活实体故正常。
- 死者：死亡时在固定死亡点坐标播放（Bukkit Location 重载，ClientboundSoundPacket，不绑实体），使用单独双声道音效键：选中音效键 + 配置 victim-sound-suffix（默认 ".victim"，如 deathsound:death.default.victim）；双声道立体声不做距离衰减，死亡界面与复活传送后持续。无资源包兜底同样固定坐标播放。
- 周围玩家：保持单声道原音效键、自身实体播放、插件线性距离衰减。
- /ds test：模拟死者，目标当前位置固定坐标播放 victim 键。
- 删除复活重播：移除 VictimReplayTracker、victim-replay-* 与 victim-sound-duration-seconds 配置及相关测试；stop-on-respawn 保留，停播实际播放的 victim 键。
- 资源包：sounds.json 新增 death.default.victim（stream true），文件 death/default_victim.ogg 为双声道（双单声道）；原 death.default 单声道保留。音效文件不入公开仓库（.gitignore）。
- 版本 1.2.0，README/config 同步，单元测试覆盖 victim 键派生与播放模式路由。

## 追加（1.3.0 /ds test 全员听 + dance 强制跳舞，用户 2026-12-31 批准先测试）
- /ds test 模拟完整死亡：目标=死者（当前位置固定坐标双声道 victim 键），周围 radius 内玩家=旁观者（单声道衰减），与正常死亡一致。不占冷却、不掷概率，用 default-sound。命令反馈听众人数。
- 命令形态：/ds test [玩家] [dance]，也支持 /ds test dance（自己+dance）；tab 补全含 dance 与玩家名。
- dance 参数：音乐播放同时强制跳舞，时长 dance.duration-seconds（默认 14.0，约默认音效 13.68 秒），范围 dance.radius（默认 32）。
- 跳舞对象：范围内所有玩家（含目标）+ 所有生物（含敌对、村民、动物、飞行/水生），强制暂停：生物关 AI、清目标；玩家与生物锚定原地上下弹跳+旋转+点头，玩家另蹲起切换；期间无敌（dance.invulnerable 默认 true）防冻结被打死；结束完整恢复 AI/重力/无敌/蹲起/位置朝向。
- 安全排除：已死亡/无效实体、盔甲架、末影龙（传送危险）、有乘客或在载具中的实体、NPC 元数据实体。重叠触发只延长时长不覆盖原始状态。插件停用时全部恢复。
- 配置 dance.duration-seconds / dance.radius / dance.invulnerable，中文注释。纯逻辑（弹跳高度/旋转角/命令参数解析）可测并加单元测试。
- 版本 1.3.0，README/config/plugin.yml 同步。真实死亡暂不自动跳舞，仅 test dance 触发（用户先测试）。
