package dev.deathsound;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Paper 26.3 plugin that plays a configurable death sound/music for the dying player
 * and nearby players within range.
 */
public final class DeathSoundPlugin extends JavaPlugin {

    private final CooldownTracker cooldownTracker = new CooldownTracker();
    private final ResourcePackTracker resourcePackTracker = new ResourcePackTracker();
    private final VictimReplayTracker victimReplayTracker = new VictimReplayTracker();
    private volatile DeathSoundConfig pluginConfig;
    private DeathSoundListener listener;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadPluginConfig();

        this.listener = new DeathSoundListener(this, cooldownTracker, resourcePackTracker, victimReplayTracker);
        getServer().getPluginManager().registerEvents(listener, this);

        PluginCommand dsCommand = getCommand("ds");
        if (dsCommand != null) {
            DeathSoundCommand executor = new DeathSoundCommand(this, listener);
            dsCommand.setExecutor(executor);
            dsCommand.setTabCompleter(executor);
        } else {
            getLogger().warning("未在 plugin.yml 中找到命令 ds，命令注册失败。");
        }

        String replaySummary = pluginConfig.stopOnRespawn()
                ? "关闭(stop-on-respawn)"
                : (pluginConfig.victimReplayOnRespawn()
                        ? "开启(延迟" + pluginConfig.victimReplayDelayTicks() + "t/时长" + pluginConfig.victimSoundDurationSeconds() + "s)"
                        : "关闭");

        getLogger().info("DeathSound 已启用（默认音效=" + pluginConfig.defaultSound()
                + "，触发概率=" + pluginConfig.chance()
                + "，随机池=" + pluginConfig.pool().size() + "首"
                + "，半径=" + pluginConfig.radius()
                + "，冷却=" + pluginConfig.cooldownSeconds() + "s"
                + "，复活重播=" + replaySummary
                + "，规则数=" + pluginConfig.rules().size() + "）。");
    }

    @Override
    public void onDisable() {
        if (listener != null) {
            listener.clearRuntimeState();
        }
    }

    public void reloadPluginConfig() {
        reloadConfig();
        this.pluginConfig = DeathSoundConfig.load(getConfig(), getLogger());
    }

    public DeathSoundConfig pluginConfig() {
        return pluginConfig;
    }
}
